package com.simplecraft.pdfcraft.conversion

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.reader.PlatformPath
import com.simplecraft.pdfcraft.reader.currentPlatformPath
import com.simplecraft.pdfcraft.structural.Paper
import com.simplecraft.pdfcraft.structural.PublicationFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConversionScreen(jobs: ConversionJobs, state: ConversionQueueState, start: ConversionRoute,
    initialPage: Int?, openPdf: (String) -> Unit, organise: (String) -> Unit, compress: (String) -> Unit) {
    val context = LocalContext.current
    val fromPdf = start.source == ConvertSource.PDF
    var route by rememberSaveable(start) { mutableStateOf(start) }
    var selection by rememberSaveable(start, initialPage) { mutableStateOf(if (initialPage == null) SelectionMode.ALL else SelectionMode.RANGE) }
    var ranges by rememberSaveable(start, initialPage) { mutableStateOf(initialPage?.plus(1)?.toString().orEmpty()) }
    var dpi by rememberSaveable { mutableStateOf("150") }
    var quality by rememberSaveable { mutableStateOf("88") }
    var prefix by rememberSaveable { mutableStateOf("") }
    var padding by rememberSaveable { mutableStateOf("3") }
    var paper by rememberSaveable { mutableStateOf(ConvertPaper.AUTO) }
    var orientation by rememberSaveable { mutableStateOf(ConvertOrientation.AUTO) }
    var width by rememberSaveable { mutableStateOf("595") }
    var height by rememberSaveable { mutableStateOf("842") }
    var margin by rememberSaveable { mutableStateOf("24") }
    var grouping by rememberSaveable { mutableStateOf(ImageGrouping.COMBINED) }
    var rows by rememberSaveable { mutableStateOf("2") }
    var columns by rememberSaveable { mutableStateOf("2") }
    var edge by rememberSaveable { mutableStateOf("2500") }
    var minimum by rememberSaveable { mutableStateOf("1") }
    var fontSize by rememberSaveable { mutableStateOf("12") }
    var leading by rememberSaveable { mutableStateOf("3") }
    var font by rememberSaveable { mutableStateOf("sans-serif") }
    var lossless by rememberSaveable { mutableStateOf(false) }
    var grayscale by rememberSaveable { mutableStateOf(false) }
    var black by rememberSaveable { mutableStateOf(false) }
    var fill by rememberSaveable { mutableStateOf(false) }
    var captions by rememberSaveable { mutableStateOf(false) }
    var original by rememberSaveable { mutableStateOf(true) }
    var separators by rememberSaveable { mutableStateOf(true) }
    var number by rememberSaveable { mutableStateOf(true) }
    var centered by rememberSaveable { mutableStateOf(false) }
    var unique by rememberSaveable { mutableStateOf(true) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var delimiter by rememberSaveable { mutableStateOf(CsvDelimiter.COMMA) }
    var officeSheet by rememberSaveable { mutableStateOf("1") }
    var officeGrid by rememberSaveable { mutableStateOf(true) }
    var officeHeaders by rememberSaveable { mutableStateOf(false) }
    var export by remember { mutableStateOf<ConvertedFile?>(null) }
    var preview by remember { mutableStateOf<ConvertedFile?>(null) }
    var delete by remember { mutableStateOf<ConvertedFile?>(null) }
    var launchError by remember { mutableStateOf(false) }
    val busy = state.work != null
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), jobs::add)
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_CONVERSION_INPUTS), jobs::add)
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) export?.let { jobs.export(it, uri) }
        export = null
    }
    val unavailable = route.unavailable(currentPlatformPath() != PlatformPath.CLASSIC)
    val request = ConversionRequest(route, selection, ranges, dpi.toIntOrNull() ?: 0, quality.toIntOrNull() ?: 0,
        if (black) Color.BLACK else Color.WHITE, grayscale, lossless, prefix, padding.toIntOrNull() ?: 0,
        original, separators, grouping, paper, Paper(width.toIntOrNull() ?: 0, height.toIntOrNull() ?: 0),
        orientation, margin.toIntOrNull() ?: -1, fill, edge.toIntOrNull() ?: 0, columns.toIntOrNull() ?: 0,
        rows.toIntOrNull() ?: 0, captions, fontSize.toIntOrNull() ?: 0, leading.toIntOrNull() ?: -1, font, centered, number,
        unique, minimum.toIntOrNull() ?: 0, delimiter, officeSheet.toIntOrNull() ?: 0, officeGrid, officeHeaders)
    val valid = runCatching { request.validate() }.isSuccess
    fun openExternal(file: ConvertedFile, share: Boolean) {
        val uri = jobs.uri(file)
        val intent = (if (share) Intent(Intent.ACTION_SEND).apply { type = file.format.mime; putExtra(Intent.EXTRA_STREAM, uri) }
            else Intent(Intent.ACTION_VIEW).setDataAndType(uri, file.format.mime)).apply {
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try { context.startActivity(Intent.createChooser(intent, if (share) "Share conversion" else "Open conversion")) }
        catch (_: ActivityNotFoundException) { launchError = true }
    }
    LazyColumn(Modifier.fillMaxSize().widthIn(max = 760.dp), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item("route") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                ConversionRoute.entries.filter { (it.source == ConvertSource.PDF) == fromPdf &&
                    (fromPdf || (it.engine == ConvertEngine.OFFICE) == (start.engine == ConvertEngine.OFFICE)) }.forEach {
                    FilterChip(route == it, { route = it }, { Text(it.label) }, enabled = !busy &&
                        (state.inputs.isEmpty() || it.source == route.source))
                }
            }
            unavailable?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            route.fidelityLabel?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (start.engine == ConvertEngine.OFFICE) Text("Office routes accept DOCX, XLSX, PPTX or CSV as named. Legacy and OpenDocument formats are unavailable.",
                style = MaterialTheme.typography.bodySmall)
            else Text(if (fromPdf) "TIFF output requires a qualified encoder." else "TIFF input is unavailable. HEIF and HEIC depend on the device codec. Animated images use the first frame.",
                style = MaterialTheme.typography.bodySmall)
            if (fromPdf) Text("Converted copies carry no signature or encryption. Encrypted PDFs are unavailable.", style = MaterialTheme.typography.bodySmall)
        }
        item("choose") {
            FlowRow {
                Button({ files.launch(when (route.source) {
                    ConvertSource.PDF -> arrayOf("application/pdf")
                    ConvertSource.IMAGE -> arrayOf("image/*")
                    ConvertSource.DOCX -> arrayOf(PublicationFormat.DOCX.mime, "application/octet-stream")
                    ConvertSource.XLSX -> arrayOf(PublicationFormat.XLSX.mime, "application/octet-stream")
                    ConvertSource.PPTX -> arrayOf(PublicationFormat.PPTX.mime, "application/octet-stream")
                    else -> arrayOf("text/*", "application/octet-stream")
                }) }, enabled = !busy) { Text("Choose files") }
                if (route.source == ConvertSource.IMAGE) TextButton({ photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    enabled = !busy) { Text("Choose photos") }
            }
        }
        itemsIndexed(state.inputs) { index, input ->
            Text(input.name, style = MaterialTheme.typography.titleSmall)
            FlowRow {
                if (route.source == ConvertSource.IMAGE) {
                    TextButton({ jobs.edit(index, "up") }, enabled = !busy && index > 0) { Text("Move up") }
                    TextButton({ jobs.edit(index, "down") }, enabled = !busy && index < state.inputs.lastIndex) { Text("Move down") }
                    TextButton({ jobs.edit(index, "rotate") }, enabled = !busy) { Text("Rotate · ${input.turns * 90}°") }
                    TextButton({ jobs.edit(index, "duplicate") }, enabled = !busy && state.inputs.size < MAX_CONVERSION_INPUTS) { Text("Duplicate") }
                }
                TextButton({ jobs.edit(index, "remove") }, enabled = !busy) { Text("Remove") }
            }
        }
        item("settings") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (fromPdf) {
                    OptionRow(SelectionMode.entries, selection, SelectionMode::label, !busy) { selection = it }
                    if (selection == SelectionMode.RANGE) OutlinedTextField(ranges, { ranges = it.take(1500) }, label = { Text("Pages, for example 3, 1–2") }, enabled = !busy)
                }
                if (route.source == ConvertSource.CSV || route.output == PublicationFormat.CSV) {
                    Text("CSV separator")
                    OptionRow(CsvDelimiter.entries, delimiter, CsvDelimiter::label, !busy) { delimiter = it }
                }
                if (route == ConversionRoute.SHEET_CSV) NumberField(officeSheet, { officeSheet = it }, "Visible worksheet number", !busy)
                when (route.engine) {
                    ConvertEngine.RASTER, ConvertEngine.PDF_SLIDES -> {
                        OptionRow(listOf(72, 96, 150, 200, 300, 600), dpi.toIntOrNull(), { "$it DPI" }, !busy) { dpi = it.toString() }
                        NumberField(dpi, { dpi = it }, "Custom DPI", !busy)
                        if (route.output != PublicationFormat.PNG) NumberField(quality, { quality = it }, "Quality", !busy)
                        if (route.output == PublicationFormat.WEBP) Toggle("Lossless WebP", lossless, !busy) { lossless = it }
                        Toggle("Grayscale", grayscale, !busy) { grayscale = it }
                        Toggle("Black background", black, !busy) { black = it }
                    }
                    ConvertEngine.PDF_TEXT, ConvertEngine.PDF_WORD -> {
                        Text("Exports available text in renderer order. Image-only pages require OCR.")
                        Toggle("Mark page breaks", separators, !busy) { separators = it }
                    }
                    ConvertEngine.PDF_TABLE -> Text("Extracted tables need consistent rows and columns with visible gaps. Choose a page range to isolate a table.")
                    ConvertEngine.EMBEDDED -> {
                        Toggle("Unique JPEGs only", unique, !busy) { unique = it }
                        NumberField(minimum, { minimum = it }, "Minimum image side in pixels", !busy)
                        if (route.output == PublicationFormat.WEBP) {
                            Toggle("Lossless WebP", lossless, !busy) { lossless = it }
                            NumberField(quality, { quality = it }, "Quality", !busy)
                        }
                    }
                    ConvertEngine.IMAGE_PDF, ConvertEngine.TEXT_PDF, ConvertEngine.OFFICE -> if (route.output == PublicationFormat.PDF) {
                        val isImage = route.engine == ConvertEngine.IMAGE_PDF
                        OptionRow(ConvertPaper.entries, paper, ConvertPaper::label, !busy) { paper = it }
                        if (paper == ConvertPaper.CUSTOM) {
                            NumberField(width, { width = it }, "Page width in points", !busy)
                            NumberField(height, { height = it }, "Page height in points", !busy)
                        }
                        OptionRow(ConvertOrientation.entries, orientation, { it.name.lowercase().replaceFirstChar(Char::uppercase) }, !busy) { orientation = it }
                        NumberField(margin, { margin = it }, "Margins in points", !busy)
                        Toggle("Black page background", black, !busy) { black = it }
                        if (isImage) {
                            OptionRow(ImageGrouping.entries, grouping, ImageGrouping::label, !busy) { grouping = it }
                            Toggle("Fill and crop", fill, !busy) { fill = it }
                            Toggle("Grayscale images", grayscale, !busy) { grayscale = it }
                            if (grouping == ImageGrouping.CONTACT) {
                                NumberField(columns, { columns = it }, "Contact-sheet columns", !busy)
                                NumberField(rows, { rows = it }, "Contact-sheet rows", !busy)
                                Toggle("Filename captions", captions, !busy) { captions = it }
                            } else {
                                Toggle("Preserve quality where possible", lossless, !busy) { lossless = it }
                                NumberField(quality, { quality = it }, "JPEG quality", !busy)
                            }
                            NumberField(edge, { edge = it }, "Maximum image side in pixels", !busy)
                        } else {
                            OptionRow(listOf("sans-serif", "serif", "monospace"), font, { it }, !busy) { font = it }
                            NumberField(fontSize, { fontSize = it }, "Font size in points", !busy)
                            NumberField(leading, { leading = it }, "Additional line spacing", !busy)
                            if (route in setOf(ConversionRoute.CSV_PDF, ConversionRoute.SHEET_PDF)) {
                                Toggle("Draw grid lines", officeGrid, !busy) { officeGrid = it }
                                Toggle("Repeat first row on each page", officeHeaders, !busy) { officeHeaders = it }
                            } else Toggle("Centre text", centered, !busy) { centered = it }
                            Toggle("Page numbers", number, !busy) { number = it }
                        }
                    }
                }
                com.simplecraft.pdfcraft.ui.components.OptionsPanel("filename options", advanced, { advanced = !advanced }) {
                    OutlinedTextField(prefix, { prefix = it.take(62) }, label = { Text("Filename prefix") }, enabled = !busy)
                    NumberField(padding, { padding = it }, "Filename number padding", !busy)
                    if (route.engine == ConvertEngine.RASTER) Toggle("Use original page numbers", original, !busy) { original = it }
                    if (valid) Text(request.name(state.inputs.firstOrNull()?.name ?: "Document", if (route.engine == ConvertEngine.RASTER) 1 else null))
                }
                if (!valid) Text("Check the requested settings and filename.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ jobs.run(request) }, enabled = !busy && state.inputs.isNotEmpty() && valid && unavailable == null) { Text("Convert") }
                    if (route.engine == ConvertEngine.OFFICE && state.inputs.size == 1)
                        TextButton({ jobs.inspectOffice(request) }, enabled = !busy && valid) { Text("Inspect source") }
                }
                state.work?.let { Text(it); LinearProgressIndicator(Modifier.fillMaxWidth()); TextButton(jobs::cancel) { Text("Cancel") } }
                if (state.interruptedExport) {
                    Text("An interrupted export may remain in the chosen folder. Check that folder before retrying.")
                    TextButton(jobs::acknowledgeExport) { Text("Acknowledge") }
                }
                state.messages.forEach { Text(it) }
                if (launchError) Text("No application could open this result.")
            }
        }
        state.results.forEach { result ->
            item(result.id) {
                Text("${result.files.size} verified outputs · ${Formatter.formatFileSize(context, result.files.sumOf { it.hash.bytes })}",
                    style = MaterialTheme.typography.titleMedium)
                result.note?.let { Text(it) }
            }
            result.files.forEach { file -> item(file.file.path) {
                Text(file.name, style = MaterialTheme.typography.titleSmall)
                val details = listOfNotNull(file.format.name, Formatter.formatFileSize(context, file.hash.bytes),
                    file.dimensions?.let { "${it.first} × ${it.second} px" }, file.pages?.let { "$it pages" }, file.sourcePage?.let { "Source page $it" })
                Text(details.joinToString(" · "))
                FlowRow {
                    if (file.format != PublicationFormat.PDF) TextButton({ preview = file }) { Text("Preview") }
                    TextButton({ file.indexId?.let(openPdf) ?: openExternal(file, false) }) { Text("Open") }
                    TextButton({ openExternal(file, true) }) { Text("Share") }
                    TextButton({ export = file; folder.launch(null) }, enabled = !busy && !state.interruptedExport) { Text("Export") }
                    if (file.format != PublicationFormat.PDF) TextButton({ delete = file }, enabled = !busy) { Text("Delete") }
                    file.indexId?.let { id ->
                        TextButton({ organise(id) }, enabled = !busy) { Text("Organise") }
                        TextButton({ compress(id) }, enabled = !busy) { Text("Compress PDF") }
                    }
                }
            } }
        }
    }
    preview?.let { ConversionPreview(it) { preview = null } }
    state.tableReview?.let { OfficeTableReview(it, jobs::cancelTableReview, jobs::saveTableReview) }
    delete?.let { file ->
        HerbDialog({ delete = null }, title = { Text("Delete this private copy?") }, text = { Text(file.name) },
            confirmButton = { TextButton({ jobs.delete(file); delete = null }) { Text("Delete") } },
            dismissButton = { TextButton({ delete = null }) { Text("Cancel") } })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OfficeTableReview(review: PdfTableReview, cancel: () -> Unit, save: (List<OfficeSheet>, ConversionRoute) -> Unit) {
    var sheets by remember(review) { mutableStateOf(review.tables) }
    var route by remember(review) { mutableStateOf(review.request.route) }
    var shown by remember(review) { mutableIntStateOf(0) }
    var selected by remember(review) {
        mutableStateOf(if (route == ConversionRoute.PDF_CSV) setOf(0) else sheets.indices.toSet())
    }
    var editing by remember(review) { mutableStateOf<Int?>(null) }
    val active = sheets[shown]
    fun update(rows: List<List<OfficeCell>>) {
        sheets = sheets.mapIndexed { index, sheet -> if (index == shown) sheet.copy(rows = rows) else sheet }
    }
    val chosen = sheets.filterIndexed { index, _ -> index in selected }
    val canSave = chosen.isNotEmpty() && chosen.all { sheet -> sheet.rows.any { row -> row.any { it.text.isNotBlank() } } } &&
        (route != ConversionRoute.PDF_CSV || chosen.size == 1)
    HerbDialog(onDismissRequest = cancel, title = { Text("Review extracted tables") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${sheets.size} tables from ${review.selectedPages} selected pages. Check column alignment and cell values.")
            OptionRow(listOf(ConversionRoute.PDF_SHEET, ConversionRoute.PDF_CSV), route,
                { if (it == ConversionRoute.PDF_SHEET) "XLSX" else "CSV" }, true) {
                route = it
                if (it == ConversionRoute.PDF_CSV) selected = setOf(shown)
            }
            OptionRow(sheets.indices.toList(), shown, { sheets[it].name }, true) { shown = it; editing = null }
            Toggle("Include ${active.name}", shown in selected, true) { checked ->
                selected = if (checked && route == ConversionRoute.PDF_CSV) setOf(shown)
                    else if (checked) selected + shown else selected - shown
            }
            Text("${active.rows.size} rows · ${active.rows.maxOfOrNull { it.size } ?: 0} columns")
            LazyColumn(Modifier.heightIn(max = 245.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(active.rows) { index, row ->
                    if (editing == index) {
                        row.forEachIndexed { column, cell ->
                            OutlinedTextField(cell.text, { value ->
                                update(active.rows.mapIndexed { rowIndex, cells ->
                                    if (rowIndex != index) cells else cells.mapIndexed { cellIndex, old ->
                                        if (cellIndex == column) OfficeCell(value.take(OFFICE_CELL_CHARS)) else old
                                    }
                                })
                            }, label = { Text("Row ${index + 1}, column ${column + 1}") })
                        }
                        TextButton({ editing = null }) { Text("Done editing") }
                    } else {
                        Text(row.joinToString("  |  ") { it.text }, style = MaterialTheme.typography.bodySmall)
                        FlowRow {
                            TextButton({ editing = index }) { Text("Edit row ${index + 1}") }
                            TextButton({ update(active.rows.filterIndexed { rowIndex, _ -> rowIndex != index }); editing = null },
                                enabled = active.rows.size > 1) { Text("Remove row ${index + 1}") }
                        }
                    }
                }
            }
        }
    }, confirmButton = { TextButton({ save(chosen, route) }, enabled = canSave) { Text("Save reviewed tables") } },
        dismissButton = { TextButton(cancel) { Text("Cancel") } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> OptionRow(values: List<T>, selected: T?, label: (T) -> String, enabled: Boolean, choose: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        values.forEach { FilterChip(selected == it, { choose(it) }, { Text(label(it)) }, enabled = enabled) }
    }
}

@Composable
private fun NumberField(value: String, change: (String) -> Unit, label: String, enabled: Boolean) {
    OutlinedTextField(value, { change(it.filter { char -> char in '0'..'9' }.take(4)) }, label = { Text(label) },
        enabled = enabled, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}

@Composable
private fun Toggle(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Checkbox(checked, change, enabled = enabled)
        Text(label)
    }
}

@Composable
private fun ConversionPreview(file: ConvertedFile, close: () -> Unit) {
    var bitmap by remember(file) { mutableStateOf<Bitmap?>(null) }
    var text by remember(file) { mutableStateOf(file.previewText) }
    LaunchedEffect(file) {
        withContext(Dispatchers.IO) {
            if (file.dimensions != null) {
                val edge = maxOf(file.dimensions.first, file.dimensions.second)
                bitmap = BitmapFactory.decodeFile(file.file.path, BitmapFactory.Options().apply {
                    inSampleSize = Integer.highestOneBit((edge / 600).coerceAtLeast(1))
                })
            } else if (file.previewText == null && !file.format.officePackage) {
                text = file.file.reader(Charsets.UTF_8).use { reader -> val chars = CharArray(8192); String(chars, 0, reader.read(chars).coerceAtLeast(0)) }
            }
        }
    }
    val sample = bitmap
    DisposableEffect(sample) { onDispose { sample?.recycle() } }
    HerbDialog(close, title = { Text(file.name) }, text = {
        if (sample != null) Image(sample.asImageBitmap(), "Verified conversion preview", Modifier.heightIn(max = 360.dp))
        else Text(text ?: "Preparing preview…", Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()))
    }, confirmButton = { TextButton(close) { Text("Close") } })
}
