package com.simplecraft.pdfcraft.reader

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private const val MAX_EXPORT_BYTES = 32L * 1024 * 1024

internal fun copyReaderText(context: Context, text: String) {
    val clip = ClipData.newPlainText("PDF text", text)
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

internal fun shareReaderText(context: Context, text: String): Boolean {
    if (text.length > 32_000 || text.isBlank()) return false
    return try {
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }, "Share PDF text"))
        true
    } catch (_: android.content.ActivityNotFoundException) { false }
}

@Composable
internal fun rememberTextExport(session: ReaderSession): (IntRange) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val input = file
        file = null
        if (input == null || uri == null || uri.scheme != "content") {
            input?.delete()
            return@rememberLauncherForActivityResult
        }
        busy = "Writing text file…"
        job = scope.launch {
            var written = false
            try {
                withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
                    stream.use { output ->
                        input.inputStream().use { source ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val length = source.read(buffer)
                                if (length < 0) break
                                output.write(buffer, 0, length)
                            }
                        }
                    }
                    written = true
                }
                status = "Text file saved."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status = "The text file could not be written."
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    input.delete()
                    if (!written && DocumentsContract.isDocumentUri(context, uri)) {
                        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                    }
                }
                busy = null
            }
        }
    }
    DisposableEffect(session) {
        onDispose { job?.cancel(); file?.delete() }
    }
    if (busy != null) HerbDialog(onDismissRequest = { job?.cancel() }, title = { Text("Export PDF text") },
        text = { Text(busy.orEmpty()) }, confirmButton = { TextButton(onClick = { job?.cancel() }) { Text("Cancel") } })
    status?.let { TextNotice(it) { status = null } }
    return start@{ range ->
        if (job?.isActive == true || file != null || range.isEmpty()) return@start
        val pages = range.last - range.first + 1
        busy = "Preparing plain text…"
        job = scope.launch {
            var staged: File? = null
            var delivered = false
            try {
                withContext(Dispatchers.IO) {
                    val directory = File(context.cacheDir, "pdf-text-export")
                    if (!directory.isDirectory && !directory.mkdirs()) throw IOException()
                    val oldest = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
                    directory.listFiles()?.filter { it.name.startsWith("pdf-text-") && it.lastModified() < oldest }
                        ?.forEach { it.delete() }
                    staged = File.createTempFile("pdf-text-", ".txt", directory)
                }
                val output = checkNotNull(staged)
                var bytes = 0L
                var meaningful = false
                for ((index, page) in range.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    if (index % 8 == 0 || index + 1 == pages) busy = "Preparing page ${index + 1} of $pages…"
                    val pageText = session.extractPage(page, background = true)
                    if (pageText.partial) throw PdfException(PdfFailure.TEXT_LIMIT)
                    meaningful = meaningful || pageText.text.isNotBlank()
                    val separator = if (index == 0) "" else "\n\u000c\n"
                    val encoded = (separator + pageText.text).toByteArray(Charsets.UTF_8)
                    if (encoded.size > MAX_EXPORT_BYTES - bytes) throw PdfException(PdfFailure.TEXT_LIMIT)
                    withContext(Dispatchers.IO) { output.appendBytes(encoded) }
                    bytes += encoded.size
                }
                if (!meaningful) throw PdfException(PdfFailure.TEXT_UNAVAILABLE)
                file = output
                launcher.launch(if (pages == 1) "page-${range.first + 1}.txt" else "document-text.txt")
                delivered = true
            } catch (e: CancellationException) { throw e }
            catch (e: PdfException) {
                status = if (e.failure == PdfFailure.TEXT_LIMIT) "A text limit was reached. Try exporting individual pages."
                    else "No complete text export was available. Scanned pages may contain no selectable text."
            } catch (_: Exception) { status = "The text export could not be prepared." }
            finally {
                busy = null
                if (!delivered) { file = null; withContext(NonCancellable + Dispatchers.IO) { staged?.delete() } }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderTextView(session: ReaderSession, page: Int, dismiss: () -> Unit, export: (IntRange) -> Unit) {
    val context = LocalContext.current
    var result by remember(page) { mutableStateOf<PdfPageText?>(null) }
    var failed by remember(page) { mutableStateOf(false) }
    var shareError by remember(page) { mutableStateOf(false) }
    var font by remember { mutableFloatStateOf(17f) }
    LaunchedEffect(page) {
        try { result = session.extractPage(page) }
        catch (e: CancellationException) { throw e }
        catch (_: PdfException) { failed = true }
    }
    val text = result
    ModalBottomSheet(onDismissRequest = dismiss) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 15.dp)) {
            Text("Plain text · Page ${page + 1}", style = MaterialTheme.typography.titleMedium)
            Text("Reading order and visual layout may differ from the PDF.", style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 8.dp))
            if (failed || text?.text?.isBlank() == true) Text("No usable text. Scanned pages may require OCR.")
            else if (text == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else {
                if (text.partial) Text("This page is incomplete.", color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { copyReaderText(context, text.text) }, enabled = !text.partial) { Text("Copy") }
                    TextButton(onClick = { shareError = !shareReaderText(context, text.text) }, enabled = !text.partial) { Text("Share") }
                    TextButton(onClick = { export(page..page); dismiss() }, enabled = !text.partial) { Text("Save text") }
                }
                if (shareError) Text("This passage cannot be shared. Save it as a text file instead.")
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { font = (font - 2).coerceAtLeast(13f) }) { Text("Smaller text") }
                    TextButton(onClick = { font = (font + 2).coerceAtMost(35f) }) { Text("Larger text") }
                }
                val paragraphs = remember(text.text) {
                    text.text.lineSequence().flatMap { line ->
                        if (line.isEmpty()) sequenceOf("") else sequence {
                            var start = 0
                            while (start < line.length) {
                                val end = unicodeEnd(line, start + 1500)
                                yield(line.substring(start, end))
                                start = end
                            }
                        }
                    }.toList()
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    items(paragraphs.size) { Text(paragraphs[it], fontSize = font.sp, lineHeight = (font * 1.4f).sp) }
                }
            }
        }
    }
}
