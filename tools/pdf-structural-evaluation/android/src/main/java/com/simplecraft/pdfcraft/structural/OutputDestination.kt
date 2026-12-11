package com.simplecraft.pdfcraft.structural

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal interface OutputDestination {
    suspend fun publish(id: UUID, names: List<String>, artifacts: List<Artifact>, inputUris: List<Uri>,
        sources: List<ParcelFileDescriptor>, phase: (Phase) -> Unit): List<Uri>
}

internal fun validateNames(names: List<String>, format: PublicationFormat = PublicationFormat.PDF) {
    if (names.size !in 1..MAX_OUTPUTS ||
        names.any { name ->
            val stem = name.dropLast(format.extension.length).trimEnd()
            !name.endsWith(format.extension, ignoreCase = true) || name.length > 84 || stem.isBlank() ||
                stem.startsWith(".") || stem.endsWith(".") || stem.first().isWhitespace() ||
                name.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() || it in "\\/:*?\"<>|" } ||
                stem.substringBefore('.').uppercase(java.util.Locale.ROOT) in reservedNames
        } ||
        names.map { it.lowercase(java.util.Locale.ROOT) }.toSet().size != names.size) fail(StructuralError.CONFLICT)
}

private val reservedNames = setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }

@SuppressLint("UsableSpace")
internal fun reserve(directory: File, next: Long = 0) {
    if (next < 0 || directory.usableSpace - 64L * 1024 * 1024 < next) fail(StructuralError.STORAGE)
}

internal class PrivateDestination(
    private val context: Context,
    private val root: File = File(context.filesDir, "pdf-structural-results"),
    private val operation: String? = null,
    private val format: PublicationFormat = PublicationFormat.PDF,
) : OutputDestination {
    override suspend fun publish(id: UUID, names: List<String>, artifacts: List<Artifact>, inputUris: List<Uri>,
        sources: List<ParcelFileDescriptor>, phase: (Phase) -> Unit): List<Uri> {
        val final = File(root, id.toString())
        var moved = false
        try {
            return withContext(Dispatchers.IO) {
                publishPrivate(root, final, names, artifacts, phase) { moved = true }
            }
        } catch (e: CancellationException) {
            if (moved) withContext(NonCancellable + Dispatchers.IO) { final.deleteRecursively() }
            throw e
        }
    }

    private suspend fun publishPrivate(root: File, final: File, names: List<String>, artifacts: List<Artifact>,
        phase: (Phase) -> Unit, committed: () -> Unit): List<Uri> {
        validateNames(names, format)
        if (artifacts.size != names.size) fail(StructuralError.INVALID_REQUEST)
        if (!root.isDirectory && !root.mkdirs()) fail(StructuralError.STORAGE)
        root.listFiles()?.filter { it.isDirectory && it.name.startsWith(".pending-") &&
            runCatching { UUID.fromString(it.name.removePrefix(".pending-")) }.isSuccess }?.forEach { it.deleteRecursively() }
        val pending = File(root, ".pending-${final.name}")
        if (final.exists() || !pending.mkdir()) fail(StructuralError.CONFLICT)
        var published = false
        try {
            phase(Phase.PUBLISHING)
            names.zip(artifacts).forEach { (name, artifact) ->
                val file = File(pending, name)
                reserve(pending, artifact.fingerprint.bytes)
                if (!file.createNewFile()) fail(StructuralError.CONFLICT)
                FileOutputStream(file).use { stream ->
                    copy(artifact, stream) { reserve(pending) }
                    stream.fd.sync()
                }
            }
            if (operation != null) {
                val manifest = org.json.JSONObject().put("operation", operation)
                    .put("outputs", org.json.JSONArray().apply {
                        names.zip(artifacts).forEach { (name, artifact) ->
                            put(org.json.JSONObject().put("name", name).put("bytes", artifact.fingerprint.bytes)
                                .put("sha256", artifact.fingerprint.sha256))
                        }
                    })
                FileOutputStream(File(pending, "result.json")).use {
                    it.write(manifest.toString().toByteArray(Charsets.UTF_8))
                    it.fd.sync()
                }
            }
            phase(Phase.VERIFYING)
            names.zip(artifacts).forEach { (name, artifact) ->
                privateRead(File(pending, name)) {
                    if (fingerprint(it, artifact.fingerprint.bytes) != artifact.fingerprint) fail(StructuralError.PUBLICATION)
                }
            }
            currentCoroutineContext().ensureActive()
            Files.move(pending.toPath(), final.toPath(), StandardCopyOption.ATOMIC_MOVE)
            // Names and inodes are unchanged across the app-private atomic move.
            published = true
            committed()
            return names.map { Uri.fromFile(File(final, it)) }
        } finally {
            if (!published) pending.deleteRecursively()
        }
    }
}

internal enum class PublicationFormat(val mime: String, val extension: String) {
    PDF("application/pdf", ".pdf"), JPEG("image/jpeg", ".jpg"), PNG("image/png", ".png"),
    WEBP("image/webp", ".webp"), TEXT("text/plain", ".txt"), MARKDOWN("text/markdown", ".md"), HTML("text/html", ".html"),
    CSV("text/csv", ".csv"), DOCX("application/vnd.openxmlformats-officedocument.wordprocessingml.document", ".docx"),
    XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", ".xlsx"),
    PPTX("application/vnd.openxmlformats-officedocument.presentationml.presentation", ".pptx");

    val officePackage get() = this == DOCX || this == XLSX || this == PPTX
}

internal class TreeDestination(
    private val context: Context,
    private val tree: Uri,
    private val recordPending: (Uri, Fingerprint) -> Unit = { _, _ -> },
    private val clearPending: (Uri) -> Unit = {},
    private val format: PublicationFormat = PublicationFormat.PDF,
) : OutputDestination {
    override suspend fun publish(id: UUID, names: List<String>, artifacts: List<Artifact>, inputUris: List<Uri>,
        sources: List<ParcelFileDescriptor>, phase: (Phase) -> Unit): List<Uri> {
        var completed: Uri? = null
        try {
            return withContext(Dispatchers.IO) {
                listOf(publishDocument(id, names, artifacts, inputUris, sources, phase).also { completed = it })
            }
        } catch (e: CancellationException) {
            completed?.let { output ->
                withContext(NonCancellable + Dispatchers.IO) { if (delete(output)) clearPending(output) }
            }
            throw e
        }
    }

    private suspend fun publishDocument(id: UUID, names: List<String>, artifacts: List<Artifact>, inputUris: List<Uri>,
        sources: List<ParcelFileDescriptor>, phase: (Phase) -> Unit): Uri {
        validateNames(names, format)
        if (artifacts.size != 1 || names.size != 1 || !DocumentsContract.isTreeUri(tree))
            fail(StructuralError.VALIDATION_UNAVAILABLE)
        val resolver = context.contentResolver
        val document = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val ids = LinkedHashSet<String>()
        val existingNames = HashSet<String>()
        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                currentCoroutineContext().ensureActive()
                if (ids.size >= 10_000) fail(StructuralError.PUBLICATION)
                val key = cursor.getString(0) ?: fail(StructuralError.PUBLICATION)
                if (!ids.add(key)) fail(StructuralError.PUBLICATION)
                cursor.getString(1)?.let { existingNames.add(it.lowercase(java.util.Locale.ROOT)) }
            }
        } ?: fail(StructuralError.PUBLICATION)
        val name = names.single()
        val requested = if (name.lowercase(java.util.Locale.ROOT) in existingNames)
            name.dropLast(format.extension.length).take(65) + " - " + id.toString().take(8) + format.extension else name
        phase(Phase.PUBLISHING)
        val output = DocumentsContract.createDocument(resolver, document, format.mime, requested)
            ?: fail(StructuralError.PUBLICATION)
        if (output.authority != tree.authority || !DocumentsContract.isDocumentUri(context, output) ||
            DocumentsContract.getDocumentId(output) in ids ||
            inputUris.any { input -> input == output || (input.authority == output.authority &&
                runCatching { DocumentsContract.getDocumentId(input) == DocumentsContract.getDocumentId(output) }.getOrDefault(false)) })
            fail(StructuralError.PUBLICATION)
        var safeToClean = false
        var verified = false
        val artifact = artifacts.single()
        try {
            // Open without truncation, then compare inodes before writing any bytes.
            val sink = resolver.openFileDescriptor(output, "rw") ?: fail(StructuralError.PUBLICATION)
            sink.use {
                val stat = Os.fstat(it.fileDescriptor)
                if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_size != 0L || sources.any { source ->
                        val metadata = Os.fstat(source.fileDescriptor)
                        metadata.st_dev == stat.st_dev && metadata.st_ino == stat.st_ino
                    }) fail(StructuralError.PUBLICATION)
                safeToClean = true
                recordPending(output, artifact.fingerprint)
                ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(it.fileDescriptor)).use { stream ->
                    copy(artifact, stream) {}
                    stream.fd.sync()
                }
            }
            phase(Phase.VERIFYING)
            (resolver.openFileDescriptor(output, "r") ?: fail(StructuralError.PUBLICATION)).use {
                if (fingerprint(it, artifact.fingerprint.bytes) != artifact.fingerprint) fail(StructuralError.PUBLICATION)
            }
            currentCoroutineContext().ensureActive()
            verified = true
            return output
        } finally {
            if (!verified && safeToClean) withContext(NonCancellable) {
                if (delete(output)) clearPending(output)
            }
        }
    }

    private fun delete(output: Uri): Boolean =
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, output) }.getOrDefault(false)
}

private suspend fun copy(artifact: Artifact, output: OutputStream, checkSpace: () -> Unit) {
    artifact.file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        var remaining = artifact.fingerprint.bytes
        var budget = 0
        while (remaining > 0) {
            currentCoroutineContext().ensureActive()
            if (budget <= 0) { checkSpace(); budget = 1024 * 1024 }
            val length = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (length <= 0) fail(StructuralError.PUBLICATION)
            output.write(buffer, 0, length)
            remaining -= length
            budget -= length
        }
        if (input.read() != -1) fail(StructuralError.PUBLICATION)
    }
}
