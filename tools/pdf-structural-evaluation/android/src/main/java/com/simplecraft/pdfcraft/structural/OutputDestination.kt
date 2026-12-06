package com.simplecraft.pdfcraft.structural

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.system.Os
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

internal fun validateNames(names: List<String>) {
    if (names.size !in 1..MAX_OUTPUTS ||
        names.any { !it.matches(Regex("[A-Za-z0-9][A-Za-z0-9 _.-]{0,79}\\.pdf")) } ||
        names.map { it.lowercase(java.util.Locale.ROOT) }.toSet().size != names.size) fail(StructuralError.CONFLICT)
}

@SuppressLint("UsableSpace")
internal fun reserve(directory: File, next: Long = 0) {
    if (next < 0 || directory.usableSpace - 64L * 1024 * 1024 < next) fail(StructuralError.STORAGE)
}

internal class PrivateDestination(private val context: Context) : OutputDestination {
    override suspend fun publish(id: UUID, names: List<String>, artifacts: List<Artifact>, inputUris: List<Uri>,
        sources: List<ParcelFileDescriptor>, phase: (Phase) -> Unit): List<Uri> {
        val root = File(context.filesDir, "pdf-structural-results")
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
        validateNames(names)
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

internal class TreeDestination(private val context: Context, private val tree: Uri) : OutputDestination {
    override suspend fun publish(id: UUID, names: List<String>, artifacts: List<Artifact>, inputUris: List<Uri>,
        sources: List<ParcelFileDescriptor>, phase: (Phase) -> Unit): List<Uri> {
        var completed: Uri? = null
        try {
            return withContext(Dispatchers.IO) {
                listOf(publishDocument(id, names, artifacts, inputUris, sources, phase).also { completed = it })
            }
        } catch (e: CancellationException) {
            completed?.let { output ->
                withContext(NonCancellable + Dispatchers.IO) { delete(output) }
            }
            throw e
        }
    }

    private suspend fun publishDocument(id: UUID, names: List<String>, artifacts: List<Artifact>, inputUris: List<Uri>,
        sources: List<ParcelFileDescriptor>, phase: (Phase) -> Unit): Uri {
        validateNames(names)
        if (artifacts.size != 1 || names.size != 1 || !DocumentsContract.isTreeUri(tree))
            fail(StructuralError.VALIDATION_UNAVAILABLE)
        val resolver = context.contentResolver
        val document = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val requested = names.single().removeSuffix(".pdf") + " - " + id.toString() + ".pdf"
        phase(Phase.PUBLISHING)
        val output = DocumentsContract.createDocument(resolver, document, "application/pdf", requested)
            ?: fail(StructuralError.PUBLICATION)
        if (output.authority != tree.authority || !DocumentsContract.isDocumentUri(context, output) ||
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
                if (stat.st_size != 0L || sources.any { source ->
                        val metadata = Os.fstat(source.fileDescriptor)
                        metadata.st_dev == stat.st_dev && metadata.st_ino == stat.st_ino
                    }) fail(StructuralError.PUBLICATION)
                safeToClean = true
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
                delete(output)
            }
        }
    }

    private fun delete(output: Uri) { runCatching { DocumentsContract.deleteDocument(context.contentResolver, output) } }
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
