package com.simplecraft.pdfcraft.structural

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.documents.DocumentPage
import com.simplecraft.pdfcraft.documents.DocumentQuery
import com.simplecraft.pdfcraft.documents.DocumentRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import java.text.NumberFormat

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CompressionScreen(jobs: ManipulationJobs, state: ToolState, repository: DocumentRepository,
    open: (String) -> Unit, files: () -> Unit) {
    val context = LocalContext.current
    var preset by rememberSaveable { mutableStateOf(CompressionPreset.LOSSLESS) }
    var dpi by rememberSaveable { mutableStateOf("200") }
    var quality by rememberSaveable { mutableStateOf("82") }
    var customLossless by rememberSaveable { mutableStateOf(false) }
    var tone by rememberSaveable { mutableStateOf(ImageTone.PRESERVE) }
    var streams by rememberSaveable { mutableStateOf(true) }
    var objects by rememberSaveable { mutableStateOf(true) }
    var duplicates by rememberSaveable { mutableStateOf(true) }
    var recompress by rememberSaveable { mutableStateOf(false) }
    var target by rememberSaveable { mutableStateOf("2") }
    var mb by rememberSaveable { mutableStateOf(true) }
    var minDpi by rememberSaveable { mutableStateOf("120") }
    var minQuality by rememberSaveable { mutableStateOf("60") }
    var stronger by rememberSaveable { mutableStateOf(true) }
    var gray by rememberSaveable { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var library by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var comparing by remember { mutableStateOf<CompressionRow?>(null) }
    var overrides by remember { mutableStateOf(emptyMap<Uri, CompressionPreset>()) }
    var overrideSource by remember { mutableStateOf<ToolSource?>(null) }
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }
    val sources = state.sources
    val busy = state.phase != null || state.checking
    var name by rememberSaveable(sources.firstOrNull()?.uri) {
        mutableStateOf((sources.firstOrNull()?.name?.substringBeforeLast('.') ?: "Document").take(60) + "_compressed")
    }
    val requested = when {
        preset == CompressionPreset.CUSTOM && customLossless -> CompressionSettings(0, 0)
        preset == CompressionPreset.CUSTOM -> CompressionSettings(dpi.toIntOrNull() ?: -1, quality.toIntOrNull() ?: -1, tone)
        else -> CompressionSettings(preset.dpi, preset.quality)
    }.copy(streams = streams, objects = objects, deduplicate = duplicates, recompressFlate = recompress)
    val targetBytes = target.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 && it <= 512_000.0 }
        ?.let { (it * if (mb) 1_048_576 else 1024).toLong() } ?: -1L
    val request = CompressionRequest(requested, if (preset == CompressionPreset.TARGET) TargetCompression(
        targetBytes, minDpi.toIntOrNull() ?: -1, minQuality.toIntOrNull() ?: -1, stronger, gray) else null)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), jobs::addPicker)
    val destination = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        val candidates = state.compressionRows.mapNotNull(CompressionRow::output) + state.result?.outputs.orEmpty()
        if (folder != null) candidates.firstOrNull { it.uri.toString() == exportId }?.let { jobs.export(it, folder) }
        exportId = null
    }
    val format = { bytes: Long -> Formatter.formatFileSize(context, bytes) }
    fun share(output: ToolOutput) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, output.uri)
            clipData = ClipData.newRawUri(output.name, output.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { context.startActivity(Intent.createChooser(intent, "Share compressed PDF")) }
    }
    val successful = state.compressionRows.filter { it.outcome != null }
    val originals = successful.sumOf { it.outcome!!.sourceBytes }
    val retained = successful.sumOf { it.outcome!!.outputBytes }
    LazyColumn(Modifier.widthIn(max = 1000.dp).fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item("select") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button({ picker.launch(arrayOf("application/pdf")) }, enabled = !busy) { Text("Choose PDFs") }
                TextButton({ library = true }, enabled = !busy) { Text("Add from Files") }
            }
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                val label = when (state.phase) {
                    Phase.PROCESSING -> "Optimising resources and writing a candidate"
                    Phase.VALIDATING, Phase.VERIFYING -> "Verifying a candidate"
                    Phase.PUBLISHING -> "Saving verified PDF"
                    else -> "Inspecting PDF"
                }
                Text(label + if (state.currentDocument > 0) " · ${state.currentDocument} of ${sources.size}" else "",
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                TextButton(jobs::cancel) { Text("Cancel processing") }
            }
            state.message?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                if (it.contains("interrupted") && it.contains("destination"))
                    TextButton(jobs::acknowledgeExport, enabled = !busy) { Text("Acknowledge export") }
            }
        }
        items(sources, key = { "input:${it.uri}" }) { source ->
            val flags = source.report?.features ?: 0
            val images = source.report?.images
            Column {
                Text(source.name, style = MaterialTheme.typography.titleSmall)
                val summary = listOfNotNull(source.bytes?.let(format), source.pages.takeIf { it > 0 }?.let { "$it pages" },
                    images?.pdfVersion?.takeIf { it > 0 }?.let { "PDF ${it / 10}.${it % 10}" }).joinToString(" · ")
                if (summary.isNotBlank()) Text(summary)
                if (source.error != null) Text(problem(source.error))
                if (flags and SIGNATURE != 0) Text("Rewriting could invalidate signatures. Compression is unavailable.")
                if (flags and ENCRYPTED != 0) Text("Encrypted output is qualification-gated.")
                if (flags and (COMPLEX_CATALOG or PAGE_ANNOTATIONS) != 0)
                    Text("Use lossless optimisation to preserve this document’s interactive structures.")
                if (images != null) {
                    Text("${images.category} · ${images.images} image streams")
                    if (images.images > 0) Text("Approximately ${format(images.kib * 1024L)} in encoded images")
                    if (images.graphics and 8 != 0) Text("The PDF already uses object streams.")
                    if (images.graphics and (16 or 512) != 0) Text("Some image transformations are outside the supported preservation policy.")
                    Text(if (images.images > 0 && flags and (COMPLEX_CATALOG or PAGE_ANNOTATIONS) == 0)
                        "Suggested starting point: High quality." else "Suggested starting point: Lossless.")
                }
                FlowRow {
                    if (sources.size > 1) TextButton({ overrideSource = source }, enabled = !busy) {
                        Text(overrides[source.uri]?.label ?: "Use common preset")
                    }
                    TextButton({ jobs.remove(source); overrides = overrides - source.uri }, enabled = !busy) { Text("Remove PDF") }
                }
                HorizontalDivider()
            }
        }
        if (sources.isNotEmpty()) item("configuration") {
            Text("Compression preset", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                CompressionPreset.entries.forEach {
                    FilterChip(preset == it, { preset = it }, enabled = !busy, label = { Text(it.label) })
                }
            }
            if (preset == CompressionPreset.CUSTOM) {
                CheckSetting("Lossless only", customLossless, !busy) { customLossless = it }
                if (!customLossless) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SettingNumber(dpi, { dpi = it }, "Image target DPI", !busy, 3)
                        SettingNumber(quality, { quality = it }, "JPEG quality", !busy, 2)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        ImageTone.entries.forEach {
                            FilterChip(tone == it, { tone = it }, enabled = !busy, label = { Text(it.label) })
                        }
                    }
                }
            }
            if (preset == CompressionPreset.TARGET) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingNumber(target, { target = it }, "Target size", !busy, 8, decimal = true)
                    FilterChip(!mb, { mb = false }, enabled = !busy, label = { Text("KiB") })
                    FilterChip(mb, { mb = true }, enabled = !busy, label = { Text("MiB") })
                }
                CheckSetting("Allow stronger compression", stronger, !busy) { stronger = it }
                if (stronger) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SettingNumber(minDpi, { minDpi = it }, "Minimum DPI", !busy, 3)
                        SettingNumber(minQuality, { minQuality = it }, "Minimum JPEG quality", !busy, 2)
                    }
                }
                CheckSetting("Allow grayscale images", gray, !busy) { gray = it }
                Text("Tries up to four candidates from the original. The target may be out of reach.")
            }
            Text(if (requested.lossless) "Lossless optimisation retains the appearance of images and page content."
            else "Up to ${requested.dpi} DPI at the largest known placement · JPEG quality ${requested.quality}. Text and vectors stay in the PDF.")
            if (!requested.lossless && (requested.tone != ImageTone.PRESERVE || gray || preset == CompressionPreset.MAXIMUM))
                Text("Selected settings can reduce fine detail or remove colour from eligible images.")
            com.simplecraft.pdfcraft.ui.components.OptionsPanel("structural settings", advanced, { advanced = !advanced }) {
                CheckSetting("Compress uncompressed streams", streams, !busy) { streams = it }
                CheckSetting("Generate object streams", objects, !busy) { objects = it }
                CheckSetting("Deduplicate identical eligible images", duplicates, !busy) { duplicates = it }
                CheckSetting("Recompress eligible Flate streams", recompress, !busy) { recompress = it }
                Text("Document metadata, attachments and interactive structures are preserved where supported.")
            }
            if (sources.size == 1) OutlinedTextField(name, { name = it.take(84) }, label = { Text("Output PDF filename") },
                enabled = !busy, singleLine = true)
            val canRun = request.valid() && sources.any { it.report != null } &&
                (sources.size != 1 || runCatching { outputNames(name, 1) }.isSuccess)
            if (!request.valid()) Text("Check the DPI, quality and target size limits.")
            Button({ jobs.compress(preset, request, overrides, name) }, enabled = !busy && canRun) {
                Text(if (sources.size > 1) "Compress ${sources.size} PDFs" else "Compress PDF")
            }
        }
        if (state.compressionRows.isNotEmpty() || state.result != null) item("summary") {
            Text("Compression results", style = MaterialTheme.typography.titleMedium)
            if (successful.size > 1) Text("${successful.size} verified PDFs · ${format(originals)} → ${format(retained)}")
            TextButton(files, enabled = !busy) { Text("View in Files") }
        }
        items(state.compressionRows, key = { "result:${it.input.uri}" }) { row ->
            Text(row.input.name, style = MaterialTheme.typography.titleSmall)
            if (row.message != null) Text(row.message)
            if (row.output != null && row.outcome != null) {
                val outcome = row.outcome
                val saved = outcome.sourceBytes - outcome.outputBytes
                val percent = NumberFormat.getPercentInstance().apply { maximumFractionDigits = 1 }
                    .format(saved.toDouble() / outcome.sourceBytes)
                Text("${format(outcome.sourceBytes)} → ${format(outcome.outputBytes)} · $saved bytes saved ($percent)")
                Text("${row.input.pages} pages · ${row.preset.label}" + if (outcome.selected.lossless) ""
                    else " · ${outcome.selected.dpi} DPI · JPEG ${outcome.selected.quality} · ${outcome.selected.tone.label}")
                outcome.targetBytes?.let { limit ->
                    Text(if (outcome.outputBytes <= limit) "Target ${format(limit)} met in ${outcome.attempts} attempts."
                    else "Target ${format(limit)} missed. Showing the closest verified candidate from ${outcome.attempts} attempts.")
                }
                row.inventory?.let {
                    Text("${it.optimized} images optimised · ${it.deduplicated} identical references consolidated")
                    if (it.skipped > 0) Text("${it.skipped} image candidates were kept at their original quality.")
                }
                FlowRow {
                    TextButton({ comparing = row }, enabled = !busy) { Text("Compare pages") }
                    TextButton({ row.output.indexId?.let(open) }, enabled = row.output.indexId != null) { Text("Open PDF") }
                    TextButton({ share(row.output) }) { Text("Share PDF") }
                    TextButton({ exportId = row.output.uri.toString(); destination.launch(null) }, enabled = !busy) { Text("Export PDF") }
                }
            }
        }
        if (state.compressionRows.isEmpty()) items(state.result?.outputs.orEmpty(), key = { it.uri }) { output ->
            Text(output.name)
            Text("Verified PDF · ${format(output.bytes)}")
            FlowRow {
                TextButton({ output.indexId?.let(open) }, enabled = output.indexId != null) { Text("Open PDF") }
                TextButton({ share(output) }) { Text("Share PDF") }
                TextButton({ exportId = output.uri.toString(); destination.launch(null) }, enabled = !busy) { Text("Export PDF") }
            }
        }
    }
    if (library) {
        val query by remember(search) { repository.documents(DocumentQuery(search = search)) }
            .collectAsState(initial = Result.success(DocumentPage(emptyList(), 0)))
        val chosen = remember { mutableStateListOf<String>() }
        HerbDialog(onDismissRequest = { library = false }, title = { Text("Choose PDFs from Files") },
            text = {
                Column {
                    OutlinedTextField(search, { search = it.take(160) }, label = { Text("Search PDFs") }, singleLine = true)
                    LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        items(query.getOrNull()?.records.orEmpty(), key = { it.id }) { item ->
                            Row {
                                Checkbox(item.id in chosen, {
                                    if (it && chosen.size < MAX_INPUTS) chosen.add(item.id) else if (!it) chosen.remove(item.id)
                                })
                                Text(item.metadata.name, Modifier.padding(top = 12.dp))
                            }
                        }
                    }
                }
            }, confirmButton = { TextButton({ jobs.addIndexed(chosen.toList()); library = false }, enabled = chosen.isNotEmpty()) { Text("Add PDFs") } },
            dismissButton = { TextButton({ library = false }) { Text("Cancel") } })
    }
    overrideSource?.let { source ->
        HerbDialog(onDismissRequest = { overrideSource = null }, title = { Text("Preset for ${source.name}") },
            text = { Column {
                TextButton({ overrides = overrides - source.uri; overrideSource = null }) { Text("Use common preset") }
                CompressionPreset.entries.filter { it !in setOf(CompressionPreset.TARGET, CompressionPreset.CUSTOM) }.forEach {
                    TextButton({ overrides = overrides + (source.uri to it); overrideSource = null }) { Text(it.label) }
                }
            } }, confirmButton = { TextButton({ overrideSource = null }) { Text("Close") } })
    }
    comparing?.let { CompareCompression(jobs, it) { comparing = null } }
}

@Composable
private fun SettingNumber(value: String, change: (String) -> Unit, label: String, enabled: Boolean, limit: Int,
    decimal: Boolean = false) {
    OutlinedTextField(value, { text -> change(text.filter { it in '0'..'9' || decimal && it == '.' }.take(limit)) },
        label = { Text(label) }, enabled = enabled, singleLine = true, modifier = Modifier.width(162.dp))
}

@Composable
private fun CheckSetting(label: String, value: Boolean, enabled: Boolean, changed: (Boolean) -> Unit) {
    Row { Checkbox(value, changed, enabled = enabled); Text(label, Modifier.padding(top = 12.dp)) }
}

@Composable
private fun CompareCompression(jobs: ManipulationJobs, row: CompressionRow, close: () -> Unit) {
    val result = row.output ?: return
    var page by rememberSaveable { mutableIntStateOf(0) }
    var after by rememberSaveable { mutableStateOf(true) }
    var large by rememberSaveable { mutableStateOf(false) }
    val beforeSession by comparisonSource(jobs, row.input)
    val outputSource = remember(result) { ToolSource(result.uri, result.name, result.bytes) }
    val afterSession by comparisonSource(jobs, outputSource)
    val edges = if (large) 980 else 520
    val beforeImage by comparedPage(beforeSession, page, edges)
    val afterImage by comparedPage(afterSession, page, edges)
    HerbDialog(onDismissRequest = close, title = { Text("Compare verified PDF · page ${page + 1}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BoxWithConstraints {
                    val both = maxWidth >= 470.dp
                    if (both) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ComparedImage("Original", beforeImage, Modifier.weight(1f), large)
                        ComparedImage("Compressed", afterImage, Modifier.weight(1f), large)
                    } else ComparedImage(if (after) "Compressed" else "Original",
                        if (after) afterImage else beforeImage, Modifier.fillMaxWidth(), large)
                }
                Row {
                    TextButton({ after = !after }) { Text(if (after) "Show original" else "Show compressed") }
                    TextButton({ large = !large }) { Text(if (large) "Fit page" else "Enlarge pages") }
                }
                Row {
                    TextButton({ page-- }, enabled = page > 0) { Text("Previous page") }
                    TextButton({ page++ }, enabled = page + 1 < row.input.pages) { Text("Next page") }
                }
            }
        }, confirmButton = { TextButton(close) { Text("Close") } })
}

@Composable
private fun ComparedImage(label: String, bitmap: Bitmap?, modifier: Modifier, large: Boolean) {
    Column(modifier) {
        Text(label)
        if (bitmap == null) Text("Opening page preview…")
        else Image(bitmap.asImageBitmap(), "$label PDF page", Modifier.fillMaxWidth().height(if (large) 420.dp else 240.dp),
            contentScale = ContentScale.Fit)
    }
}
@Composable
private fun comparisonSource(jobs: ManipulationJobs, source: ToolSource): State<ToolPreview?> =
    produceState<ToolPreview?>(null, source.uri) {
        val session = try { jobs.preview(source) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        value = session
        if (session != null) try { awaitCancellation() } finally { session.close() }
    }
@Composable
private fun comparedPage(session: ToolPreview?, page: Int, edge: Int): State<Bitmap?> =
    produceState<Bitmap?>(null, session, page, edge) {
        value = try { session?.page(page, edge) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
