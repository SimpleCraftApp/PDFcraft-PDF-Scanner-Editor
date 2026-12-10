package com.simplecraft.pdfcraft.scanner

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.AtomicFile
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import com.simplecraft.pdfcraft.documents.DocumentRepository
import com.simplecraft.pdfcraft.documents.validatedUri
import com.simplecraft.pdfcraft.structural.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

internal data class ScanState(val draft: ScanDraft = ScanDraft(), val work: String? = "Recovering scans",
    val message: String? = null, val result: VerifiedScan? = null, val shares: List<Uri> = emptyList(),
    val mime: String = "", val recoveryDamaged: Boolean = false, val exportInterrupted: Boolean = false)

internal class ScanJobs(private val context: Context, repository: DocumentRepository, private val scope: CoroutineScope) {
    private val store = ScanDraftStore(context)
    private val pdf = ScanPdf(context, repository, store)
    private val lowMemory = context.getSystemService(ActivityManager::class.java).isLowRamDevice
    private val state = MutableStateFlow(ScanState())
    val ui = state.asStateFlow()
    private val journal = AtomicFile(File(context.noBackupFilesDir, "scan-export-pending"))
    private val ready = CompletableDeferred<Unit>()
    private var active: Job? = null

    init {
        scope.launch {
            try {
                val recovered = withContext(Dispatchers.IO) {
                    pdf.reap()
                    val stale = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
                    File(context.cacheDir, "scan-camera").listFiles()?.filter {
                        it.isFile && it.name.startsWith("capture-") && it.extension == "part" && it.lastModified() < stale
                    }?.forEach { it.delete() }
                    store.load()
                }
                val result = if (recovered != null) withContext(Dispatchers.IO) { runCatching { pdf.recover(recovered) }.getOrNull() } else null
                val interrupted = withContext(Dispatchers.IO) { journal.baseFile.isFile }
                state.value = ScanState(recovered ?: ScanDraft(), work = null, result = result, exportInterrupted = interrupted,
                    message = if (recovered?.output != null && result == null) "The previous save was interrupted. The scan pages are available." else null)
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) {
                state.value = ScanState(work = null, recoveryDamaged = true,
                    message = "The saved scan could not be opened. Its private data has been kept.")
            } finally { ready.complete(Unit) }
        }
    }

    fun notice(message: String?) { state.update { it.copy(message = message) } }
    fun cancel() { active?.cancel() }
    fun source(page: ScanPage): File = store.original(page)

    fun importShared(uris: List<Uri>) {
        scope.launch { ready.await(); import(uris, ScanMode.DOCUMENT) }
    }

    fun import(uris: List<Uri>, mode: ScanMode, replace: UUID? = null) = task("Importing images") {
        var draft = state.value.draft
        var rejected = 0
        var accepted = 0
        for (uri in uris.distinct().take(if (replace == null) MAX_SCAN_PAGES else 1)) {
            currentCoroutineContext().ensureActive()
            try {
                draft = store.import(draft, uri, mode, replace)
                publish(draft)
                accepted++
            } catch (error: CancellationException) { throw error } catch (_: Exception) { rejected++ }
        }
        if (rejected > 0) notice("Imported $accepted. Could not import $rejected because access, image format, or scan limits prevented it.")
    }

    fun capture(file: File, mode: ScanMode, replace: UUID?) {
        if (!task("Checking the captured image", cleanup = { file.delete() }) {
            publish(store.capture(state.value.draft, file, mode, replace))
        }) scope.launch(Dispatchers.IO) { file.delete() }
    }

    fun edit(change: (ScanDraft) -> ScanDraft) = task("Updating scan") {
        val draft = state.value.draft
        val updated = change(draft)
        if (updated != draft) { store.save(updated); store.clean(updated); publish(updated) }
    }

    fun discard() = task("Discarding scan", allowDamaged = true) {
        store.discard()
        state.update { it.copy(draft = ScanDraft(), result = null, recoveryDamaged = false) }
    }

    fun save(name: String, quality: ScanQuality, pairCards: Boolean) {
        val names = try { outputNames(name, 1) } catch (error: RangeError) { notice(error.message); return }
        task("Preparing PDF") {
            val draft = state.value.draft.copy(output = UUID.randomUUID(), outputName = names.single(),
                quality = quality, pairCards = pairCards)
            require(draft.pages.isNotEmpty())
            store.save(draft)
            publish(draft)
            val result = pdf.generate(draft) { phase -> state.update { it.copy(work = phase) } }
            state.update { it.copy(result = result, message = "Verified PDF saved in Files.") }
        }
    }

    fun exportPdf(folder: Uri) {
        val result = state.value.result?.output ?: return
        task("Exporting PDF") {
            if (journal.baseFile.isFile) fail(StructuralError.PUBLICATION)
            publishToFolder(result.file, result.name, folder, PublicationFormat.PDF)
            notice("Verified PDF copy saved.")
        }
    }

    fun exportImages(ids: Set<UUID>, format: PublicationFormat, folder: Uri? = null) =
        task(if (folder == null) "Preparing shared images" else "Exporting images") {
            require(format == PublicationFormat.JPEG || format == PublicationFormat.PNG)
            if (folder != null && journal.baseFile.isFile) fail(StructuralError.PUBLICATION)
            val draft = state.value.draft
            val pages = draft.pages.filter { ids.isEmpty() || it.id in ids }
            require(pages.isNotEmpty())
            val root = File(context.cacheDir, "scan-shares")
            if (!root.isDirectory && !root.mkdirs()) fail(StructuralError.STORAGE)
            val expiry = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            root.listFiles()?.filter { it.isDirectory && it.lastModified() < expiry &&
                runCatching { UUID.fromString(it.name) }.isSuccess }?.forEach { it.deleteRecursively() }
            val directory = File(root, UUID.randomUUID().toString()).apply { if (!mkdir()) fail(StructuralError.STORAGE) }
            val files = ArrayList<Uri>()
            var finished = 0
            var keep = false
            try {
                for ((index, page) in pages.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    state.update { it.copy(work = "Exporting image ${index + 1} of ${pages.size}") }
                    reserve(directory, 16L * 1024 * 1024)
                    val name = "Scan-${index + 1}${format.extension}"
                    val output = File(directory, name)
                    val bitmap = processScan(source(page), page, draft.quality.edge, lowMemory)
                    try {
                        FileOutputStream(output).use {
                            if (!bitmap.compress(if (format == PublicationFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
                                    draft.quality.jpeg, it)) fail(StructuralError.IMAGE)
                            it.fd.sync()
                        }
                        val verified = decodePageImage(output, 128)
                        try {
                            if (verified.dimensions != Paper(bitmap.width, bitmap.height)) fail(StructuralError.INVALID_OUTPUT)
                        } finally { verified.bitmap.recycle() }
                    } finally { bitmap.recycle() }
                    if (folder == null) files.add(FileProvider.getUriForFile(context, "${context.packageName}.documents", output))
                    else publishToFolder(output, name, folder, format)
                    finished++
                }
                if (folder == null) {
                    keep = true
                    state.update { it.copy(shares = files.toList(), mime = format.mime) }
                } else notice("$finished verified images saved.")
            } catch (error: CancellationException) {
                notice(if (folder == null) "Image sharing cancelled." else "$finished verified images saved before cancellation.")
                throw error
            } catch (error: Exception) {
                if (folder != null) notice("$finished verified images saved. The remaining images could not be exported.")
                else throw error
            } finally { if (!keep) directory.deleteRecursively() }
        }

    private suspend fun publishToFolder(file: File, name: String, folder: Uri, format: PublicationFormat) {
        val input = FileProvider.getUriForFile(context, "${context.packageName}.documents", file)
        privateRead(file) { descriptor ->
            val signature = fingerprint(descriptor, MAX_BYTES)
            val destination = TreeDestination(context, folder,
                { _, _ -> recordExport() }, { journal.delete() }, format)
            destination.publish(UUID.randomUUID(), listOf(name), listOf(Artifact(file, signature)), listOf(input),
                listOf(descriptor)) { phase -> if (phase == Phase.VERIFYING) state.update { it.copy(work = "Checking exported bytes") } }
            journal.delete()
        }
    }

    private fun recordExport() {
        val stream = journal.startWrite()
        try { stream.write(1); journal.finishWrite(stream) }
        catch (error: Throwable) { journal.failWrite(stream); throw error }
    }

    fun acknowledgeExport() = task("Clearing export notice") {
        journal.delete()
        state.update { it.copy(exportInterrupted = false, message = null) }
    }
    fun clearShares() { state.update { it.copy(shares = emptyList()) } }

    private fun publish(draft: ScanDraft) { state.update { it.copy(draft = draft, result = null) } }
    private fun task(label: String, cleanup: () -> Unit = {}, allowDamaged: Boolean = false,
        run: suspend () -> Unit): Boolean {
        if (!ready.isCompleted || active?.isActive == true || (state.value.recoveryDamaged && !allowDamaged)) return false
        state.update { it.copy(work = label, message = null) }
        active = scope.launch {
            try { withContext(Dispatchers.IO) { run() } }
            catch (error: CancellationException) {
                if (state.value.message == null) notice("Operation cancelled. Scan pages are available.")
                throw error
            } catch (error: StructuralException) { notice(problem(error.error)) }
            catch (_: Exception) { notice("The scan operation could not finish. Check the input, page settings and free storage.") }
            finally {
                val pending = withContext(NonCancellable + Dispatchers.IO) { cleanup(); journal.baseFile.isFile }
                state.update { it.copy(work = null, exportInterrupted = pending) }
            }
        }
        return true
    }
}

internal fun incomingImages(intent: Intent): List<Uri>? {
    if (intent.action !in setOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE) ||
        intent.type?.startsWith("image/") != true) return null
    if (intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) return emptyList()
    return try {
        val clip = intent.clipData
        val paths = if (clip != null) (0 until minOf(clip.itemCount, MAX_SCAN_PAGES)).mapNotNull { clip.getItemAt(it).uri }
            else if (intent.action == Intent.ACTION_SEND_MULTIPLE)
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        paths.asSequence().take(MAX_SCAN_PAGES).filter { validatedUri(it) != null }.distinct().toList()
    } catch (_: RuntimeException) { emptyList() }
}
