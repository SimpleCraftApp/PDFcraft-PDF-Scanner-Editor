package com.simplecraft.pdfcraft.ocr

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import android.net.Uri
import android.graphics.Bitmap
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.conversion.SelectionMode
import com.simplecraft.pdfcraft.reader.ReaderSession
import com.simplecraft.pdfcraft.reader.ReaderSpeechPanel
import com.simplecraft.pdfcraft.structural.StructuralException
import com.simplecraft.pdfcraft.structural.TreeDestination
import com.simplecraft.pdfcraft.structural.problem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun OcrScreen(initial: OcrSource?, firstPage: Int?, reader: ReaderSession, onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val jobs = remember(context) { OcrJobs(context) }
    val models = remember(context) { OcrModels(context) }
    val scope = rememberCoroutineScope()
    var sources by remember { mutableStateOf(listOfNotNull(initial)) }
    var installed by remember { mutableStateOf(emptySet<String>()) }
    var languages by remember { mutableStateOf(setOf("eng")) }
    var pendingModel by remember { mutableStateOf<OcrModel?>(null) }
    var showModels by remember { mutableStateOf(false) }
    var pageMode by remember { mutableStateOf(if (firstPage == null) SelectionMode.ALL else SelectionMode.RANGE) }
    var ranges by remember { mutableStateOf(firstPage?.let { (it + 1).toString() }.orEmpty()) }
    var orientation by remember { mutableIntStateOf(0) }
    var contrast by remember { mutableStateOf(false) }
    var skip by remember { mutableStateOf(true) }
    var job by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf(emptyList<OcrResult>()) }
    var selectedResult by remember { mutableIntStateOf(0) }
    var selectedPage by remember { mutableIntStateOf(0) }
    val corrections = remember { mutableStateMapOf<Pair<Int, Int>, String>() }
    var query by remember { mutableStateOf("") }
    var speech by remember { mutableStateOf<String?>(null) }
    var showBoxPreview by remember { mutableStateOf(false) }
    var boxPreview by remember(selectedResult, selectedPage) { mutableStateOf<Bitmap?>(null) }
    var previewError by remember(selectedResult, selectedPage) { mutableStateOf<String?>(null) }
    var export by remember { mutableStateOf(OcrExport.SEARCHABLE) }
    var exportMenu by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    val busy = job != null
    val result = results.getOrNull(selectedResult)
    val page = result?.pages?.getOrNull(selectedPage)
    val reviewed = page?.let { corrections[selectedResult to it.index] ?: it.recognized.text }.orEmpty()

    suspend fun refreshModels() {
        installed = withContext(Dispatchers.IO) { ocrModels.filter(models::installed).map(OcrModel::id).toSet() }
        languages = (languages intersect installed).ifEmpty { setOf("eng") }
    }
    LaunchedEffect(models) {
        try {
            withContext(Dispatchers.IO) { models.bundled() }
            refreshModels()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { status = "The verified starter model could not be installed." }
    }
    LaunchedEffect(result, page, showBoxPreview, busy) {
        if (!showBoxPreview || busy || result == null || page == null || boxPreview != null) return@LaunchedEffect
        try { boxPreview = jobs.preview(result, page.index) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { previewError = "Word-box preview unavailable." }
    }
    fun close() { if (busy || corrections.isNotEmpty()) confirmExit = true else onClose() }
    BackHandler { close() }

    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        if (uris.size > 4) { status = "Choose up to four documents per OCR batch."; return@rememberLauncherForActivityResult }
        scope.launch {
            try {
                sources = withContext(Dispatchers.IO) {
                    uris.map { uri ->
                        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { if (it.moveToFirst()) it.getString(0) else null }?.take(120).orEmpty()
                        val display = name.ifBlank { "Document" }
                        val pdf = context.contentResolver.getType(uri) == "application/pdf" || display.endsWith(".pdf", true)
                        OcrSource(uri, display, pdf)
                    }
                }
                results = emptyList()
                corrections.clear()
                pageMode = SelectionMode.ALL
                ranges = ""
                status = null
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "The chosen documents could not be opened." }
        }
    }
    val importModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val model = pendingModel
        pendingModel = null
        if (uri == null || model == null || busy) return@rememberLauncherForActivityResult
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) { models.import(model, uri) }
                refreshModels()
                status = model.language + " model installed and verified."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { status = failure.message ?: "Model import failed." }
            finally { job = null }
        }
    }
    val target = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        val selected = result ?: return@rememberLauncherForActivityResult
        if (folder == null || busy) return@rememberLauncherForActivityResult
        val format = export
        val review = corrections.filterKeys { it.first == selectedResult }.mapKeys { it.key.second }
        val name = selected.source.name.substringBeforeLast('.').map { if (it.isLetterOrDigit() || it in " -_") it else '_' }
            .joinToString("").trim().take(52).ifBlank { "Document" } + "_OCR"
        job = scope.launch {
            try {
                status = "Verifying " + format.label + "…"
                jobs.export(selected, review, format, name, TreeDestination(context, folder, format = format.format))
                status = "Verified " + format.label + " saved in the chosen folder."
            } catch (cancelled: CancellationException) { status = "Export cancelled."; throw cancelled }
            catch (error: StructuralException) { status = problem(error.error) }
            catch (error: Exception) { status = error.message ?: "Export failed." }
            finally { job = null }
        }
    }
    fun runRecognition() {
        val chosen = sources
        val config = OcrOptions(languages.sorted().joinToString("+"), orientation, contrast, pageMode, ranges, skip)
        job = scope.launch {
            try {
                status = "Preparing OCR…"
                results = jobs.recognize(chosen, config) { status = it }
                corrections.clear()
                selectedResult = 0
                selectedPage = 0
                status = if (results.any { it.pages.any { p -> p.recognized.words.isNotEmpty() } }) "Recognition complete."
                    else "No text recognised on the selected pages."
            } catch (cancelled: CancellationException) { status = "Recognition cancelled."; throw cancelled }
            catch (error: StructuralException) { status = problem(error.error) }
            catch (error: Exception) { status = error.message ?: "Recognition failed." }
            finally { job = null }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = ::close) { Text("Back") }
            TextButton(enabled = !busy, onClick = { choose.launch(arrayOf("application/pdf", "image/*")) }) { Text("Choose PDFs or images") }
            TextButton(onClick = { showModels = true }, enabled = !busy) { Text("Language models") }
        }
        if (busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton(onClick = { job?.cancel() }) { Text("Cancel") }
        }
        status?.let { com.simplecraft.pdfcraft.ui.components.WorkflowNote(it) }
        sources.forEach { Text(it.name, style = MaterialTheme.typography.bodySmall) }
        if (sources.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ocrModels.filter { it.id in installed }.forEach { model ->
                    FilterChip(model.id in languages, {
                        if (model.id in languages && languages.size > 1) languages = languages - model.id
                        else languages = languages + model.id
                    }, label = { Text(model.language) }, enabled = !busy)
                }
            }
            if (sources.any(OcrSource::pdf)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SelectionMode.entries.forEach { mode ->
                        FilterChip(pageMode == mode, { pageMode = mode }, label = { Text(mode.label) }, enabled = !busy)
                    }
                }
                if (pageMode == SelectionMode.RANGE) OutlinedTextField(ranges, { if (it.length <= 120) ranges = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Page ranges") }, singleLine = true, enabled = !busy)
                FilterChip(skip, { skip = !skip }, label = { Text("Skip pages with detected text") }, enabled = !busy)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val shown = if (orientation == -1) "Auto orientation" else "Rotation " + orientation + "°"
                AssistChip(onClick = { orientation = OCR_ORIENTATIONS[(OCR_ORIENTATIONS.indexOf(orientation) + 1) % OCR_ORIENTATIONS.size] },
                    label = { Text(shown) }, enabled = !busy)
                FilterChip(contrast, { contrast = !contrast }, label = { Text("Grayscale contrast") }, enabled = !busy)
            }
            Button(onClick = ::runRecognition, enabled = !busy) { Text("Recognise offline") }
        }
        if (result != null && page != null) {
            HorizontalDivider()
            Text("Review recognised text", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                results.forEachIndexed { index, doc -> FilterChip(index == selectedResult,
                    { selectedResult = index; selectedPage = 0 }, label = { Text(doc.source.name.take(35)) }) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                result.pages.forEachIndexed { index, item -> FilterChip(index == selectedPage,
                    { selectedPage = index }, label = { Text("Page " + (item.index + 1)) }) }
            }
            val words = page.recognized.words
            if (words.isNotEmpty()) Text(words.size.toString() + " words · rotation " + page.recognized.rotation +
                "° · mean confidence " + words.map(OcrWord::confidence).average().toInt() + "%")
            if (words.isNotEmpty()) {
                TextButton(onClick = { showBoxPreview = !showBoxPreview }, enabled = !busy) {
                    Text(if (showBoxPreview) "Hide word boxes" else "Show word boxes")
                }
                if (showBoxPreview) {
                    previewError?.let { Text(it) }
                    boxPreview?.let { bitmap ->
                        Box(Modifier.fillMaxWidth().aspectRatio(bitmap.width.toFloat() / bitmap.height)) {
                            Image(remember(bitmap) { bitmap.asImageBitmap() }, "Original page with recognised word boxes",
                                Modifier.fillMaxSize())
                            Canvas(Modifier.fillMaxSize()) {
                                for (word in words) {
                                    drawRect(Color(0xff1766b5),
                                        Offset(word.left * size.width / OCR_GRID, word.top * size.height / OCR_GRID),
                                        Size((word.right - word.left) * size.width / OCR_GRID, (word.bottom - word.top) * size.height / OCR_GRID),
                                        style = Stroke(1.dp.toPx()))
                                }
                            }
                        }
                    }
                }
            }
            if (page.existingText) Text("Existing text detected. This page is excluded from searchable PDF overlay.")
            OutlinedTextField(reviewed, { if (it.length <= 40_000) corrections[selectedResult to page.index] = it },
                modifier = Modifier.fillMaxWidth(), label = { Text("Recognised text") }, maxLines = 8, enabled = !busy)
            OutlinedTextField(query, { if (it.length <= 120) query = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text("Search this OCR session") }, singleLine = true)
            if (query.isNotBlank()) {
                val hits = results.flatMapIndexed { doc, item -> item.pages.mapIndexedNotNull { index, candidate ->
                    val value = corrections[doc to candidate.index] ?: candidate.recognized.text
                    val offset = value.indexOf(query, ignoreCase = true)
                    if (offset < 0) null else Triple(doc, index, value.substring(maxOf(0, offset - 35),
                        minOf(value.length, offset + query.length + 35)))
                } }
                Text(hits.size.toString() + " matching pages")
                hits.take(16).forEach { (doc, index, match) ->
                    TextButton(onClick = { selectedResult = doc; selectedPage = index }) { Text(match) }
                }
            }
            TextButton(onClick = { speech = reviewed }, enabled = reviewed.isNotBlank()) { Text("Read aloud offline") }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box {
                    TextButton(onClick = { exportMenu = true }, enabled = !busy) { Text(export.label) }
                    DropdownMenu(exportMenu, { exportMenu = false }) {
                        OcrExport.entries.forEach { candidate ->
                            DropdownMenuItem(text = { Text(candidate.label) }, onClick = { export = candidate; exportMenu = false })
                        }
                    }
                }
                Button(enabled = !busy && result.pages.any { it.recognized.words.isNotEmpty() },
                    onClick = { target.launch(null) }) { Text("Export copy") }
            }
        }
    }
    speech?.let { ReaderSpeechPanel(reader, page?.index ?: 0, 1, it) { speech = null } }
    if (showModels) HerbDialog(onDismissRequest = { showModels = false }, title = { Text("Offline language models") },
        text = {
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                ocrModels.forEach { model ->
                    Text(model.language + " · " + model.script)
                    Text(model.bytes.toString() + " bytes · tessdata_fast")
                    if (model.id == "eng") Text(if (model.id in installed) "Bundled · checksum verified" else "Bundled · verification pending")
                    else if (model.id in installed) TextButton(enabled = !busy, onClick = {
                        job = scope.launch {
                            try {
                                withContext(Dispatchers.IO) { models.remove(model) }
                                refreshModels()
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { status = "The model could not be removed." }
                            finally { job = null }
                        }
                    }) { Text("Remove " + model.language) }
                    else TextButton(enabled = !busy, onClick = {
                        pendingModel = model
                        importModel.launch(arrayOf("*/*"))
                    }) { Text("Import " + model.language + " model") }
                }
            }
        }, confirmButton = { TextButton(onClick = { showModels = false }) { Text("Done") } })
    if (confirmExit) HerbDialog(onDismissRequest = { confirmExit = false }, title = { Text("Close OCR session?") },
        text = { Text("Pending processing and unsaved corrections will be discarded.") },
        confirmButton = { TextButton(onClick = { job?.cancel(); confirmExit = false; onClose() }) { Text("Close") } },
        dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Keep working") } })
}
