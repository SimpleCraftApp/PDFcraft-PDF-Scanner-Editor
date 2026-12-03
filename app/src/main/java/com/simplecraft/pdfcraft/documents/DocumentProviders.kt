package com.simplecraft.pdfcraft.documents

import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.AssetFileDescriptor
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.Process
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal interface DocumentProviders {
    fun persistedReads(): Set<String>
    fun persistRead(uri: String): Boolean
    fun hasRead(uri: String): Boolean
    suspend fun inspect(uri: String, origin: Origin, verifyHeader: Boolean): DocumentRecord
    suspend fun root(uri: String): FolderRecord
    suspend fun walk(root: FolderRecord, emit: (List<FolderRecord>, List<DocumentRecord>) -> Unit)
    suspend fun privateDocuments(emit: (List<DocumentRecord>) -> Unit)
    fun observe(roots: List<FolderRecord>, changed: (String) -> Unit): AutoCloseable
}

internal class NotPdf : Exception()
internal class IncompleteListing : Exception()
internal const val PRIVATE_SOURCE = "app-private"

class PrivateDocumentsProvider : FileProvider()

internal class AndroidDocumentProviders(private val context: Context) : DocumentProviders {
    private val resolver = context.contentResolver
    private val privateAuthority = "${context.packageName}.documents"
    private val providerIo = Dispatchers.IO.limitedParallelism(2)

    override fun persistedReads(): Set<String> = resolver.persistedUriPermissions
        .filter { it.isReadPermission }.mapTo(HashSet()) { it.uri.toString() }

    override fun persistRead(uri: String): Boolean = try {
        resolver.takePersistableUriPermission(contentUri(uri), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (_: SecurityException) {
        false
    }

    override fun hasRead(uri: String): Boolean =
        context.checkUriPermission(contentUri(uri), Process.myPid(), Process.myUid(),
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED

    suspend fun readPdfAsset(
        location: Location,
        read: (AssetFileDescriptor, CancellationSignal) -> Unit,
    ) = providerCall { signal ->
        val uri = contentUri(location.uri)
        if ((uri.authority == privateAuthority && location.origin != Origin.PRIVATE) ||
            identity(uri, DocumentsContract.isDocumentUri(context, uri)) != location.id
        ) throw SecurityException()
        val asset = resolver.openAssetFileDescriptor(uri, "r", signal) ?: throw FileNotFoundException()
        signal.setOnCancelListener { runCatching { asset.close() } }
        try {
            asset.use { read(it, signal) }
        } finally {
            signal.setOnCancelListener(null)
        }
    }

    override suspend fun inspect(uri: String, origin: Origin, verifyHeader: Boolean): DocumentRecord =
        providerCall { signal ->
            val parsed = contentUri(uri)
            if (parsed.authority == privateAuthority && origin != Origin.PRIVATE) throw SecurityException()
            val isDocument = DocumentsContract.isDocumentUri(context, parsed)
            val projection = if (isDocument) documentColumns else arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            val queried = optionalMetadata {
                resolver.query(parsed, projection, null, null, null, signal)?.use {
                    if (it.moveToFirst()) it.metadata() else null
                }
            }
            val actualMime = queried?.mime ?: optionalMetadata { normalizedMime(resolver.getType(parsed)) }
            if (actualMime == DIRECTORY_MIME) throw NotPdf()
            if (verifyHeader) {
                val descriptor = resolver.openAssetFileDescriptor(parsed, "r", signal) ?: throw FileNotFoundException()
                signal.setOnCancelListener { runCatching { descriptor.close() } }
                try {
                    descriptor.use { asset ->
                        asset.createInputStream().use { stream ->
                            val buffer = ByteArray(1024)
                            var count = 0
                            while (count < buffer.size) {
                                signal.throwIfCanceled()
                                val read = stream.read(buffer, count, minOf(64, buffer.size - count))
                                if (read <= 0) break
                                count += read
                                if (pdfSignature(buffer, count)) break
                            }
                            if (!pdfSignature(buffer, count)) throw NotPdf()
                        }
                    }
                } finally {
                    signal.setOnCancelListener(null)
                }
            } else if (queried == null) {
                // Some providers support streaming but omit openable metadata entirely.
                (resolver.openAssetFileDescriptor(parsed, "r", signal) ?: throw FileNotFoundException()).close()
            }
            val info = Metadata(
                queried?.name ?: "PDF document",
                if (verifyHeader) PDF_MIME else actualMime,
                queried?.bytes,
                queried?.modified,
            )
            DocumentRecord(
                Location(
                    id = identity(parsed, isDocument), uri = uri, provider = providerLabel(parsed),
                    origin = origin, grant = Grant.TEMPORARY,
                ),
                info,
            )
        }

    override suspend fun root(uri: String): FolderRecord = providerCall { signal ->
        val tree = contentUri(uri)
        if (!DocumentsContract.isTreeUri(tree) || tree.pathSegments.size != 2 || tree.authority == privateAuthority) {
            throw SecurityException()
        }
        val treeId = DocumentsContract.getTreeDocumentId(tree)
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, treeId)
        val name = resolver.query(root, documentColumns, null, null, null, signal)?.use {
            if (!it.moveToFirst()) throw FileNotFoundException()
            val metadata = it.metadata("Selected folder")
            if (metadata.mime != null && metadata.mime != DIRECTORY_MIME) throw NotPdf()
            metadata.name
        } ?: throw FileNotFoundException()
        val source = stableKey("tree", uri)
        FolderRecord(id = source, uri = uri, name = name, source = source, parent = "")
    }

    override suspend fun walk(root: FolderRecord, emit: (List<FolderRecord>, List<DocumentRecord>) -> Unit) {
        val tree = contentUri(root.uri)
        val authority = requireNotNull(tree.authority)
        val provider = withContext(Dispatchers.IO) { providerLabel(tree) }
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val pending = ArrayDeque<Directory>()
        val visited = HashSet<String>()
        pending.add(Directory(rootId, root.id, 0))
        visited.add(rootId)
        var scanned = 0
        var incomplete = false
        while (pending.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val directory = pending.removeLast()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, directory.documentId)
            try {
                providerCall { signal ->
                    val folders = ArrayList<FolderRecord>(BATCH)
                    val documents = ArrayList<DocumentRecord>(BATCH)
                    fun flush() {
                        signal.throwIfCanceled()
                        if (folders.isNotEmpty() || documents.isNotEmpty()) {
                            emit(folders, documents)
                            folders.clear()
                            documents.clear()
                        }
                    }
                    val cursor = resolver.query(children, documentColumns, null, null, null, signal)
                        ?: throw IncompleteListing()
                    cursor.use {
                        val idColumn = it.getColumnIndex(Document.COLUMN_DOCUMENT_ID)
                        if (idColumn < 0) throw IncompleteListing()
                        while (it.moveToNext()) {
                            signal.throwIfCanceled()
                            if (++scanned > MAX_ENTRIES) throw ScanLimitReached()
                            val id = it.boundedText(idColumn, MAX_DOCUMENT_ID) ?: continue
                            val metadata = it.metadata()
                            val child = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString()
                            if (child.length > MAX_URI) continue
                            if (metadata.mime == DIRECTORY_MIME) {
                                if (visited.add(id)) {
                                    if (visited.size > MAX_DIRECTORIES) throw ScanLimitReached()
                                    if (directory.depth >= MAX_DEPTH) {
                                        incomplete = true
                                        continue
                                    }
                                    val key = stableKey(root.source, id)
                                    folders.add(FolderRecord(key, child, metadata.name, root.source, directory.key))
                                    pending.add(Directory(id, key, directory.depth + 1))
                                }
                            } else if (pdfMetadata(metadata)) {
                                documents.add(DocumentRecord(
                                    Location(stableKey(authority, id), child, provider, Origin.FOLDER, Grant.PERSISTED,
                                        source = root.source, parent = directory.key),
                                    metadata,
                                ))
                            }
                            if (folders.size + documents.size >= BATCH) flush()
                        }
                        flush()
                        if (it.extras.getBoolean(DocumentsContract.EXTRA_LOADING)) throw IncompleteListing()
                        if (it.extras.getString(DocumentsContract.EXTRA_ERROR) != null) throw IncompleteListing()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ScanLimitReached) {
                throw IncompleteListing()
            } catch (e: Exception) {
                if (directory.depth == 0) throw e
                incomplete = true
            }
        }
        if (incomplete) throw IncompleteListing()
    }

    override suspend fun privateDocuments(emit: (List<DocumentRecord>) -> Unit) = withContext(Dispatchers.IO) {
        val directory = File(context.filesDir, "documents")
        if (!directory.exists()) return@withContext
        val batch = ArrayList<DocumentRecord>(BATCH)
        Files.newDirectoryStream(directory.toPath()).use { stream ->
            var scanned = 0
            for (entry in stream) {
                currentCoroutineContext().ensureActive()
                if (++scanned > MAX_ENTRIES) throw IncompleteListing()
                if (!Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS) ||
                    !entry.fileName.toString().endsWith(".pdf", ignoreCase = true)
                ) continue
                val uri = FileProvider.getUriForFile(context, privateAuthority, entry.toFile())
                val metadata = Metadata(safeName(entry.fileName.toString(), "PDF document"), PDF_MIME,
                    Files.size(entry), Files.getLastModifiedTime(entry, LinkOption.NOFOLLOW_LINKS).toMillis())
                batch.add(DocumentRecord(Location(stableKey("private", uri.toString()), uri.toString(), "PDFcraft storage",
                    Origin.PRIVATE, Grant.PRIVATE, source = PRIVATE_SOURCE), metadata))
                if (batch.size >= BATCH) {
                    emit(batch)
                    batch.clear()
                }
            }
        }
        if (batch.isNotEmpty()) emit(batch)
    }

    override fun observe(roots: List<FolderRecord>, changed: (String) -> Unit): AutoCloseable {
        val observers = roots.filter { it.availability != Availability.REVOKED }.mapNotNull { root ->
            val observer = object : ContentObserver(null) {
                override fun onChange(selfChange: Boolean) { changed(root.source) }
            }
            val uri = contentUri(root.uri)
            try {
                resolver.registerContentObserver(uri, true, observer)
                resolver.registerContentObserver(
                    DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri)),
                    true, observer,
                )
                observer
            } catch (_: RuntimeException) {
                resolver.unregisterContentObserver(observer)
                null
            }
        }
        return AutoCloseable { observers.forEach(resolver::unregisterContentObserver) }
    }

    private fun contentUri(raw: String): Uri {
        if (raw.length > MAX_URI) throw IllegalArgumentException()
        val uri = raw.toUri()
        if (!safeContentReference(uri.scheme, uri.authority, raw.length, uri.encodedFragment != null)) {
            throw IllegalArgumentException()
        }
        return uri
    }

    private fun identity(uri: Uri, document: Boolean): String {
        val authority = requireNotNull(uri.authority)
        if (authority == privateAuthority) return stableKey("private", uri.toString())
        if (document) {
            val documentId = DocumentsContract.getDocumentId(uri)
            if (documentId.length <= MAX_DOCUMENT_ID) return stableKey(authority, documentId)
        }
        return stableKey("uri", uri.toString())
    }

    private fun providerLabel(uri: Uri): String {
        val authority = uri.authority?.substringAfter('@') ?: return "Android document provider"
        return try {
            val provider = context.packageManager.resolveContentProvider(authority, 0)
            safeName(provider?.loadLabel(context.packageManager)?.toString(), "Android document provider")
        } catch (_: RuntimeException) {
            "Android document provider"
        }
    }

    private fun Cursor.metadata(fallback: String = "PDF document"): Metadata = Metadata(
        safeName(boundedText(getColumnIndex(Document.COLUMN_DISPLAY_NAME), 256, truncate = true), fallback),
        normalizedMime(boundedText(getColumnIndex(Document.COLUMN_MIME_TYPE), 128)),
        validLong(getColumnIndex(Document.COLUMN_SIZE)),
        validLong(getColumnIndex(Document.COLUMN_LAST_MODIFIED))?.takeIf { it > 0 },
    )

    private fun Cursor.boundedText(index: Int, limit: Int, truncate: Boolean = false): String? {
        if (index < 0 || getType(index) != Cursor.FIELD_TYPE_STRING) return null
        val value = getString(index) ?: return null
        return if (truncate) value.take(limit) else value.takeIf { it.isNotEmpty() && it.length <= limit }
    }

    private fun Cursor.validLong(index: Int): Long? {
        if (index < 0 || isNull(index)) return null
        return when (getType(index)) {
            Cursor.FIELD_TYPE_INTEGER -> getLong(index)
            Cursor.FIELD_TYPE_STRING -> getString(index)?.takeIf { it.length <= 19 }?.toLongOrNull()
            else -> null
        }?.takeIf { it >= 0 }
    }

    private inline fun <T> optionalMetadata(block: () -> T?): T? = try {
        block()
    } catch (_: UnsupportedOperationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private suspend fun <T> providerCall(block: (CancellationSignal) -> T): T = withContext(providerIo) {
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            try {
                if (continuation.isActive) continuation.resume(block(signal))
            } catch (e: OperationCanceledException) {
                if (continuation.isActive) continuation.resumeWithException(CancellationException("Document query cancelled", e))
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
        }
    }

    private data class Directory(val documentId: String, val key: String, val depth: Int)
    private class ScanLimitReached : Exception()

    private companion object {
        val documentColumns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
        const val BATCH = 128
        const val MAX_ENTRIES = 200_000
        const val MAX_DOCUMENT_ID = 2048
        const val MAX_DEPTH = 64
        const val MAX_DIRECTORIES = 20_000
    }
}
