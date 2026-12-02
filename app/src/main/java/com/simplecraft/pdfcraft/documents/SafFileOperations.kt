package com.simplecraft.pdfcraft.documents

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.CancellationSignal
import android.os.Process
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class FileOperationError(message: String) : Exception(message)
internal data class DocumentStat(val uri: Uri, val name: String, val flags: Int, val size: Long?, val modified: Long?, val mime: String?)
internal data class FileFingerprint(val bytes: Long, val sha256: String)

internal class SafFileOperations(private val context: Context) {
    private val resolver = context.contentResolver
    private val io = Dispatchers.IO.limitedParallelism(2)

    fun persistWrite(raw: String): Boolean = try {
        resolver.takePersistableUriPermission(content(raw), Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        true
    } catch (_: SecurityException) { false }

    fun hasWrite(raw: String): Boolean = hasWrite(content(raw))

    fun releaseFolder(raw: String) {
        val uri = content(raw)
        for (grant in resolver.persistedUriPermissions.filter { it.uri == uri }) {
            var flags = 0
            if (grant.isReadPermission) flags = flags or Intent.FLAG_GRANT_READ_URI_PERMISSION
            if (grant.isWritePermission) flags = flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            if (flags != 0) resolver.releasePersistableUriPermission(uri, flags)
        }
    }

    suspend fun stat(raw: String): DocumentStat = call { signal -> stat(content(raw), signal) }

    suspend fun rename(raw: String, parent: FolderRecord, requested: String, keepBoth: Boolean): String = call { signal ->
        val uri = content(raw)
        val dir = folderUri(parent)
        val old = requireDocument(uri, Document.FLAG_SUPPORTS_RENAME, signal)
        val siblings = entries(dir, signal)
        requireMember(uri, dir, siblings)
        if (old.name == requested) return@call raw
        val name = unusedPdfName(requested, siblings.filterKeys { it != documentId(uri) }.values.toSet(), keepBoth)
            ?: throw FileOperationError("Invalid filename or name already in use.")
        val result = DocumentsContract.renameDocument(resolver, uri, name)
            ?: throw FileOperationError("The provider declined the rename.")
        changedUri(result, dir, siblings.keys - documentId(uri)).toString()
    }

    suspend fun move(raw: String, from: FolderRecord, to: FolderRecord): String = call { signal ->
        val uri = content(raw)
        val source = folderUri(from)
        val target = folderUri(to)
        if (source.authority != target.authority || !DocumentsContract.isTreeUri(target)) {
            throw FileOperationError("Move requires a compatible destination on the same provider. Use Copy for other providers.")
        }
        if (documentId(source) == documentId(target)) throw FileOperationError("The PDF is already in this folder.")
        val document = requireDocument(uri, Document.FLAG_SUPPORTS_MOVE, signal)
        requireMember(uri, source, entries(source, signal))
        requireFolderWrite(source, signal, mustCreate = false)
        requireFolderWrite(target, signal)
        val siblings = entries(target, signal)
        if (indexText(document.name) in siblings.values) throw FileOperationError("A PDF with this name already exists in the destination.")
        val result = DocumentsContract.moveDocument(resolver, uri, source, target)
            ?: throw FileOperationError("The provider declined the move.")
        changedUri(result, target, siblings.keys).toString()
    }

    suspend fun delete(raw: String) = call { signal ->
        val uri = content(raw)
        requireDocument(uri, Document.FLAG_SUPPORTS_DELETE, signal)
        if (!DocumentsContract.deleteDocument(resolver, uri)) throw FileOperationError("The provider declined permanent deletion.")
    }

    suspend fun createFolder(parent: FolderRecord, name: String): String = call { signal ->
        if (!validFileName(name)) throw FileOperationError("Enter a valid folder name.")
        val dir = folderUri(parent)
        requireFolderWrite(dir, signal)
        val siblings = entries(dir, signal)
        if (indexText(name) in siblings.values) throw FileOperationError("The folder already contains this name.")
        val uri = DocumentsContract.createDocument(resolver, dir, DIRECTORY_MIME, name)
            ?: throw FileOperationError("The provider could not create a folder.")
        changedUri(uri, dir, siblings.keys).toString()
    }

    suspend fun copy(raw: String, name: String, destination: FolderRecord, keepBoth: Boolean): String {
        var created: Uri? = null
        try {
            return call { signal ->
                val input = content(raw)
                val target = folderUri(destination)
                requireFolderWrite(target, signal)
                val siblings = entries(target, signal)
                val selected = unusedPdfName(name, siblings.values.toSet(), keepBoth)
                    ?: throw FileOperationError("Invalid filename or name already in use.")
                val output = DocumentsContract.createDocument(resolver, target, PDF_MIME, selected)
                    ?: throw FileOperationError("The provider could not create a copy.")
                val verifiedOutput = changedUri(output, target, siblings.keys)
                if (sameDocument(input, verifiedOutput)) throw FileOperationError("The provider returned the original file.")
                if (documentId(verifiedOutput) !in entries(target, signal) || stat(verifiedOutput, signal).size != 0L) {
                    throw FileOperationError("The provider did not confirm a new empty file in the selected folder.")
                }
                created = verifiedOutput
                transfer(input, verifiedOutput, signal)
                verifiedOutput.toString()
            }
        } catch (e: Exception) {
            val removed = created?.let { discardNewFile(it) } ?: true
            if (e is CancellationException) {
                if (!removed) throw FileOperationError("Copy cancelled. The provider could not remove the incomplete destination.")
                throw e
            }
            if (!removed) throw FileOperationError("Copy failed. An incomplete destination may remain.")
            throw e
        }
    }

    suspend fun export(raw: String, output: String) {
        var created: Uri? = null
        try {
            call { signal ->
                val source = content(raw)
                val destination = content(output)
                if (!DocumentsContract.isDocumentUri(context, destination) || sameDocument(source, destination)) {
                    throw FileOperationError("Choose a new destination for the export.")
                }
                requireWrite(destination)
                // ACTION_CREATE_DOCUMENT creates a new item. Reject non-empty returns as a second overwrite guard.
                if (stat(destination, signal).size != 0L) {
                    throw FileOperationError("The provider did not return a verifiably empty destination.")
                }
                created = destination
                transfer(source, destination, signal)
            }
        } catch (e: Exception) {
            val removed = created?.let { discardNewFile(it) } ?: true
            if (!removed) throw FileOperationError("Export did not finish. The provider could not remove the incomplete file.")
            throw e
        }
    }

    suspend fun fingerprint(raw: String): FileFingerprint = call { signal -> digest(content(raw), signal) }

    suspend fun equalBytes(left: String, right: String): Boolean = call { signal ->
        read(content(left), signal) { first ->
            read(content(right), signal) { second ->
                identicalStreams(first, second) { signal.throwIfCanceled() }
            }
        }
    }

    private suspend fun discardNewFile(uri: Uri): Boolean = withContext(NonCancellable + io) {
        try { DocumentsContract.deleteDocument(resolver, uri) } catch (_: Exception) { false }
    }

    private fun transfer(input: Uri, output: Uri, signal: CancellationSignal) {
        val sourceBefore = runCatching { stat(input, signal) }.getOrNull()
        val written = read(input, signal) { stream ->
            val descriptor = resolver.openFileDescriptor(output, "w", signal) ?: throw FileNotFoundException()
            android.os.ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { sink ->
                streamFingerprint(stream, sink) { signal.throwIfCanceled() }
            }
        }
        val resulting = digest(output, signal)
        val sourceAfter = runCatching { stat(input, signal) }.getOrNull()
        if (written != resulting || written.bytes == 0L ||
            sourceBefore?.size?.let { it != written.bytes } == true ||
            sourceBefore?.modified?.let { sourceAfter?.modified != it } == true
        ) throw FileOperationError("The copy could not be verified. The original is intact.")
    }

    private fun digest(uri: Uri, signal: CancellationSignal) = read(uri, signal) {
        streamFingerprint(it, null) { signal.throwIfCanceled() }
    }

    private fun <T> read(uri: Uri, signal: CancellationSignal, block: (InputStream) -> T): T {
        val descriptor = resolver.openAssetFileDescriptor(uri, "r", signal) ?: throw FileNotFoundException()
        return descriptor.use { it.createInputStream().use(block) }
    }

    private fun stat(uri: Uri, signal: CancellationSignal): DocumentStat {
        val cursor = resolver.query(uri, STAT_COLUMNS, null, null, null, signal) ?: throw FileNotFoundException()
        return cursor.use {
            if (!it.moveToFirst()) throw FileNotFoundException()
            fun text(column: String) = it.getColumnIndex(column).takeIf { index -> index >= 0 && !it.isNull(index) }
                ?.let(it::getString)
            fun number(column: String) = it.getColumnIndex(column).takeIf { index -> index >= 0 && !it.isNull(index) }
                ?.let(it::getLong)?.takeIf { value -> value >= 0 }
            DocumentStat(uri, safeName(text(Document.COLUMN_DISPLAY_NAME), "PDF document"),
                number(Document.COLUMN_FLAGS)?.toInt() ?: 0, number(Document.COLUMN_SIZE),
                number(Document.COLUMN_LAST_MODIFIED)?.takeIf { it > 0 }, normalizedMime(text(Document.COLUMN_MIME_TYPE)))
        }
    }

    private fun requireDocument(uri: Uri, capability: Int, signal: CancellationSignal): DocumentStat {
        if (!DocumentsContract.isDocumentUri(context, uri)) throw FileOperationError("This location is read-only in PDFcraft.")
        requireWrite(uri)
        val stat = stat(uri, signal)
        if (stat.mime == DIRECTORY_MIME || !pdfMetadata(Metadata(stat.name, stat.mime, stat.size, stat.modified))) {
            throw FileOperationError("The provider did not confirm this is a PDF document.")
        }
        if (stat.flags and capability == 0) throw FileOperationError("The provider does not support this operation.")
        return stat
    }

    private fun requireFolderWrite(uri: Uri, signal: CancellationSignal, mustCreate: Boolean = true) {
        requireWrite(uri)
        val stat = stat(uri, signal)
        if (stat.mime != DIRECTORY_MIME || (mustCreate && stat.flags and Document.FLAG_DIR_SUPPORTS_CREATE == 0)) {
            throw FileOperationError("This folder does not support adding files.")
        }
    }

    private fun requireWrite(uri: Uri) {
        if (!hasWrite(uri)) {
            throw FileOperationError("Write access is required. Reauthorise this folder with edits allowed.")
        }
    }

    private fun hasWrite(uri: Uri): Boolean = context.checkUriPermission(
        uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
    ) == PackageManager.PERMISSION_GRANTED

    private fun entries(directory: Uri, signal: CancellationSignal): Map<String, String> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(directory, documentId(directory))
        val cursor = resolver.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME),
            null, null, null, signal) ?: throw FileOperationError("Could not check destination filenames.")
        return cursor.use {
            val idColumn = it.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
            val nameColumn = it.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
            buildMap {
                var rows = 0
                while (it.moveToNext()) {
                    signal.throwIfCanceled()
                    if (++rows > 100_000) throw FileOperationError("This folder is too large to check safely.")
                    val id = it.getString(idColumn)?.takeIf { key -> key.length in 1..2048 }
                        ?: throw FileOperationError("The provider returned an invalid document identifier.")
                    val name = it.getString(nameColumn)?.takeIf { value -> value.length <= 512 }
                        ?: throw FileOperationError("The provider did not expose a usable filename.")
                    put(id, indexText(name))
                }
                if (it.extras.getBoolean(DocumentsContract.EXTRA_LOADING) || it.extras.getString(DocumentsContract.EXTRA_ERROR) != null) {
                    throw FileOperationError("The folder listing is incomplete. Refresh and try again.")
                }
            }
        }
    }

    private fun requireMember(uri: Uri, parent: Uri, known: Map<String, String>) {
        if (uri.authority != parent.authority || documentId(uri) !in known) {
            throw FileOperationError("The file is no longer in its indexed folder. Refresh and try again.")
        }
    }

    private fun changedUri(result: Uri, folder: Uri, previousIds: Set<String>): Uri {
        val validated = content(result.toString())
        if (validated.authority != folder.authority || !DocumentsContract.isDocumentUri(context, validated) ||
            documentId(validated) in previousIds) {
            throw FileOperationError("The provider returned an unexpected destination. Refresh before retrying.")
        }
        return DocumentsContract.buildDocumentUriUsingTree(folder, documentId(validated))
    }

    private fun folderUri(folder: FolderRecord): Uri {
        if (folder.availability != Availability.AVAILABLE) throw FileOperationError("The folder is unavailable.")
        val uri = content(folder.uri)
        return if (folder.parent.isEmpty()) DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri)) else uri
    }

    private fun sameDocument(a: Uri, b: Uri): Boolean = a == b ||
        (a.authority == b.authority && runCatching { documentId(a) == documentId(b) }.getOrDefault(false))

    private fun documentId(uri: Uri) = DocumentsContract.getDocumentId(uri)
    private fun content(raw: String): Uri {
        val uri = raw.toUri()
        if (validatedUri(uri) == null) throw FileOperationError("Invalid document reference.")
        return uri
    }

    private suspend fun <T> call(block: (CancellationSignal) -> T): T = withContext(io) {
        currentCoroutineContext().ensureActive()
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            try {
                if (continuation.isActive) continuation.resume(block(signal))
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
        }
    }

    private companion object {
        val STAT_COLUMNS = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_FLAGS, Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED, Document.COLUMN_MIME_TYPE)
    }
}

internal fun streamFingerprint(input: InputStream, output: OutputStream?, checkCancelled: () -> Unit): FileFingerprint {
    val buffer = ByteArray(64 * 1024)
    val digest = MessageDigest.getInstance("SHA-256")
    var bytes = 0L
    while (true) {
        checkCancelled()
        val count = input.read(buffer)
        if (count < 0) break
        if (count == 0) throw java.io.IOException("Empty stream read")
        digest.update(buffer, 0, count)
        output?.write(buffer, 0, count)
        bytes += count
    }
    output?.flush()
    return FileFingerprint(bytes, digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) })
}

internal fun identicalStreams(first: InputStream, second: InputStream, checkCancelled: () -> Unit): Boolean {
    val left = ByteArray(64 * 1024)
    val right = ByteArray(64 * 1024)
    fun fill(stream: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            checkCancelled()
            val read = stream.read(buffer, total, buffer.size - total)
            if (read < 0) break
            if (read == 0) throw java.io.IOException("Empty stream read")
            total += read
        }
        return total
    }
    while (true) {
        val count = fill(first, left)
        if (count != fill(second, right)) return false
        if (count == 0) return true
        for (i in 0 until count) if (left[i] != right[i]) return false
    }
}
