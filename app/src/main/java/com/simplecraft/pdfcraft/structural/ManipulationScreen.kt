package com.simplecraft.pdfcraft.structural

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.documents.DocumentQuery
import com.simplecraft.pdfcraft.documents.DocumentRepository
import com.simplecraft.pdfcraft.ui.theme.DocumentSpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ManipulationScreen(jobs: ManipulationJobs, state: ToolState, repository: DocumentRepository,
    openPdf: (String) -> Unit, files: () -> Unit, back: () -> Unit, organise: (String) -> Unit,
    compress: (String) -> Unit) {
    val tool = state.tool ?: return
    val context = LocalContext.current
    val result = state.result
    var fromFiles by rememberSaveable { mutableStateOf(false) }
    var sourceSearch by rememberSaveable { mutableStateOf("") }
    var tree by rememberSaveable { mutableStateOf<Uri?>(null) }
    var exportIndex by rememberSaveable { mutableIntStateOf(-1) }
    var mergePreview by rememberSaveable { mutableStateOf<Uri?>(null) }
    var passwordFor by remember { mutableStateOf<ToolSource?>(null) }
    var password by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), jobs::addPicker)
    val destination = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { chosen ->
        if (chosen != null) {
            val output = result?.outputs?.getOrNull(exportIndex)
            if (output == null) tree = chosen else jobs.export(output, chosen)
        }
        exportIndex = -1
    }
    val busy = state.phase != null || state.checking
    val source = state.sources.firstOrNull()
    val pages = source?.pages ?: 0
    var selected by rememberSaveable(source?.uri, pages, tool) {
        mutableStateOf(if (tool == Manipulation.ROTATE) IntArray(pages) { it } else intArrayOf())
    }
    val selectedSet = remember(selected) { selected.toSet() }
    var ranges by rememberSaveable { mutableStateOf("") }
    var splitMode by rememberSaveable { mutableIntStateOf(0) }
    var angle by rememberSaveable { mutableIntStateOf(90) }
    var copies by rememberSaveable { mutableIntStateOf(1) }
    var name by rememberSaveable(source?.uri, tool) { mutableStateOf(
        if (tool == Manipulation.MERGE) "Merged" else (source?.name?.substringBeforeLast('.') ?: "Document")
            .take(62) + tool.suffix) }

    val ready = state.sources.all { it.report != null } && state.sources.isNotEmpty()
    val protected = state.sources.any { (it.report?.features ?: 0) and ENCRYPTED != 0 }
    val signed = state.sources.any { (it.report?.features ?: 0) and SIGNATURE != 0 }
    val complex = state.sources.any { (it.report?.features ?: 0) and COMPLEX_CATALOG != 0 }
    val configured = remember(state.sources, tool, splitMode, ranges, selected, angle, copies, name) {
        runCatching {
            if (!ready) return@runCatching null
            val op = when (tool) {
                Manipulation.MERGE -> Operation.Merge(state.sources.flatMapIndexed { index, item ->
                    (0 until item.pages).map { PageRef(index, it) }
                })
                Manipulation.SPLIT -> when (splitMode) {
                    0 -> Operation.SplitRanges(fixedRanges(pages, 1))
                    1 -> Operation.SplitRanges(pageRanges(ranges, pages))
                    2 -> Operation.Split(pageRanges(ranges, pages).map {
                        if (it.first != it.last) throw RangeError("Enter individual boundary page numbers.")
                        it.first + 1
                    })
                    else -> Operation.SplitRanges(fixedRanges(pages,
                        ranges.trim().toIntOrNull() ?: throw RangeError("Enter a group size.")))
                }
                Manipulation.EXTRACT -> Operation.Extract(selected.sorted())
                Manipulation.ROTATE -> Operation.Rotate(selected.sorted(), angle)
                Manipulation.DELETE -> Operation.Delete(selected.sorted())
                Manipulation.DUPLICATE -> Operation.Duplicate(selected.sorted().flatMap { page -> List(copies) { page } })
                Manipulation.ORGANISE, Manipulation.COMPRESS -> return@runCatching null
            }
            val plan = op.plan(state.sources.map { it.pages })
            Triple(op, outputNames(name, plan.size), if (op is Operation.Rotate) pages else plan.sumOf { it.pages.size })
        }
    }
    val plan = configured.getOrNull()
    val features = state.sources.fold(0) { flags, item -> flags or (item.report?.features ?: 0) }
    val annotations = features and PAGE_ANNOTATIONS != 0
    val blocked = protected || signed || ((complex || annotations) && tool != Manipulation.ROTATE)
    val phaseLabel = when (state.phase) {
        Phase.PREPARING, Phase.OPENING -> "Preparing documents"
        Phase.PROCESSING -> "Processing pages"
        Phase.VALIDATING -> "Verifying documents"
        Phase.PUBLISHING -> "Saving files"
        Phase.VERIFYING -> "Checking saved files"
        else -> if (state.checking) "Inspecting PDFs" else null
    }
    val activeSource = if (tool == Manipulation.MERGE) state.sources.firstOrNull { it.uri == mergePreview } ?: source else source
    val previewSource = if (ready && !busy && result == null && !protected) activeSource else null
    var preview by remember(previewSource?.uri) { mutableStateOf<ToolPreview?>(null) }
    LaunchedEffect(previewSource?.uri) {
        val item = previewSource ?: return@LaunchedEffect
        val opened = try { jobs.preview(item) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        preview = opened
        try { awaitCancellation() } finally { preview = null; opened?.close() }
    }

    LazyVerticalGrid(GridCells.Adaptive(108.dp), Modifier.widthIn(max = 1000.dp).fillMaxSize(),
        contentPadding = PaddingValues(DocumentSpacing.screen), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        fun full(content: @Composable () -> Unit) { item(span = { GridItemSpan(maxLineSpan) }) { content() } }
        full {
            Column {
                if (phaseLabel != null) {
                    Text(phaseLabel, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                    if (state.phase != null) TextButton(onClick = jobs::cancel) { Text("Cancel") }
                }
                state.message?.let { details ->
                    com.simplecraft.pdfcraft.ui.components.WorkflowNote(details)
                    if (details.contains("destination", ignoreCase = true) && details.contains("interrupted", ignoreCase = true))
                        TextButton(onClick = jobs::acknowledgeExport) { Text("Acknowledge export") }
                }
            }
        }
        if (result != null) {
            full { Column {
                com.simplecraft.pdfcraft.ui.components.WorkflowNote("${result.outputs.size} verified PDF(s) saved in PDFcraft")
                result.notes.forEach { Text(it) }
            } }
            result.outputs.forEachIndexed { index, output ->
                full { Column {
                    ListItem(headlineContent = { Text(output.name) },
                        supportingContent = { Text(Formatter.formatFileSize(context, output.bytes)) })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(enabled = !busy && output.indexId != null, onClick = { output.indexId?.let(openPdf) }) { Text("Open") }
                        TextButton(enabled = !busy && output.indexId != null &&
                            (tool != Manipulation.ORGANISE || !jobs.organiser.value.dirty),
                            onClick = { output.indexId?.let(organise) }) { Text("Organise pages") }
                        TextButton(enabled = !busy && output.indexId != null &&
                            (tool != Manipulation.ORGANISE || !jobs.organiser.value.dirty),
                            onClick = { output.indexId?.let(compress) }) { Text("Compress PDF") }
                        TextButton(enabled = !busy, onClick = {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "application/pdf"
                                putExtra(Intent.EXTRA_STREAM, output.uri)
                                clipData = ClipData.newRawUri(output.name, output.uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(Intent.createChooser(share, "Share PDF")) }
                        }) { Text("Share") }
                        TextButton(enabled = !busy, onClick = { exportIndex = index; destination.launch(null) }) { Text("Export copy") }
                    }
                    HorizontalDivider()
                } }
            }
            full { FlowRow {
                TextButton(onClick = files, enabled = !busy && (tool != Manipulation.ORGANISE || !jobs.organiser.value.dirty)) { Text("View in Files") }
                TextButton(onClick = back, enabled = !busy) {
                    Text(if (tool == Manipulation.ORGANISE && jobs.organiser.value.pages.isNotEmpty()) "Continue editing" else "Back to Tools")
                }
                if (tool != Manipulation.ORGANISE)
                    TextButton(onClick = { jobs.close(); jobs.open(tool) }, enabled = !busy) { Text("Repeat") }
            } }
        } else {
            full { FlowRow {
                TextButton(enabled = !busy, onClick = { picker.launch(arrayOf("application/pdf")) }) { Text("Choose PDFs") }
                TextButton(enabled = !busy, onClick = { fromFiles = true }) { Text("Add from Files") }
            } }
            state.sources.forEach { item ->
                full { Column {
                    val drag = if (tool == Manipulation.MERGE && !busy) Modifier.pointerInput(item.uri) {
                        var distance = 0f
                        detectDragGesturesAfterLongPress(onDragStart = { distance = 0f }, onDragEnd = {
                            if (kotlin.math.abs(distance) >= 30.dp.toPx()) jobs.move(item.uri, if (distance > 0) 1 else -1)
                        }) { change, amount -> change.consume(); distance += amount.y }
                    } else Modifier
                    ListItem(modifier = drag, headlineContent = { Text(item.name, maxLines = 2) },
                        supportingContent = { Text(listOfNotNull(item.bytes?.let { Formatter.formatFileSize(context, it) },
                            item.pages.takeIf { it > 0 }?.let { "$it pages" }, item.error?.let(::problem)).joinToString(" · ")) })
                    FlowRow {
                        if (tool == Manipulation.MERGE) {
                            val index = state.sources.indexOf(item)
                            TextButton(enabled = !busy && index > 0, onClick = { jobs.move(item.uri, -1) }) { Text("Move up") }
                            TextButton(enabled = !busy && index < state.sources.lastIndex, onClick = { jobs.move(item.uri, 1) }) { Text("Move down") }
                            TextButton(enabled = !busy && item.pages > 0, onClick = { mergePreview = item.uri }) { Text("Preview") }
                        }
                        if (item.error == StructuralError.PASSWORD) {
                            TextButton(enabled = !busy, onClick = { password = ""; passwordFor = item }) { Text("Enter password") }
                        }
                        TextButton(enabled = !busy, onClick = { jobs.remove(item) }) { Text("Remove") }
                    }
                } }
            }
            if (ready) {
                if (blocked) full { Text(when {
                    signed -> problem(StructuralError.SIGNED_DOCUMENT)
                    protected -> problem(StructuralError.UNSUPPORTED_SECURITY)
                    else -> {
                        val risks = listOfNotNull("forms".takeIf { features and FORMS != 0 },
                            "annotations".takeIf { annotations }, "outlines".takeIf { features and OUTLINES != 0 },
                            "destinations or page labels".takeIf { features and NAVIGATION != 0 },
                            "attachments".takeIf { features and ATTACHMENTS != 0 },
                            "tagged structure".takeIf { features and TAGGED != 0 })
                        if (risks.isEmpty()) problem(StructuralError.PRESERVATION)
                        else "This edit cannot safely preserve ${risks.joinToString(", ")}."
                    }
                }) }
                if (tool == Manipulation.MERGE && previewSource != null) {
                    full { Text("First page of ${previewSource.name}", style = MaterialTheme.typography.titleSmall) }
                    item { PageTile(preview, 0, false, null, 0, false) }
                }
                if (tool == Manipulation.SPLIT) full { Column {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Every page", "Ranges", "After pages", "Fixed groups").forEachIndexed { i, label ->
                            FilterChip(splitMode == i, onClick = { splitMode = i; ranges = "" }, enabled = !busy, label = { Text(label) })
                        }
                    }
                    if (splitMode != 0) OutlinedTextField(ranges, { if (it.length <= 150_000) ranges = it },
                        label = { Text(listOf("", "Ranges such as 1–5, 8–10", "Split after pages", "Pages per file")[splitMode]) },
                        modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true)
                } }
                if (tool !in listOf(Manipulation.MERGE, Manipulation.SPLIT)) {
                    full { Column {
                        val summary = if (tool == Manipulation.DELETE) "${selected.size} to remove · ${pages - selected.size} remain"
                            else "${selected.size} of $pages pages selected"
                        Text(summary, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
                        FlowRow {
                            TextButton(enabled = !busy, onClick = { selected = IntArray(pages) { it } }) { Text("All") }
                            TextButton(enabled = !busy, onClick = { selected = intArrayOf() }) { Text("Clear") }
                            TextButton(enabled = !busy, onClick = { selected = (0 until pages).filterNot(selectedSet::contains).toIntArray() }) { Text("Invert") }
                            TextButton(enabled = !busy, onClick = { selected = (0 until pages step 2).toList().toIntArray() }) { Text("Odd") }
                            TextButton(enabled = !busy, onClick = { selected = (1 until pages step 2).toList().toIntArray() }) { Text("Even") }
                        }
                        var manualError by rememberSaveable { mutableStateOf<String?>(null) }
                        OutlinedTextField(ranges, { if (it.length <= 150_000) { ranges = it; manualError = null } },
                            label = { Text("Page selection such as 1–3, 6") }, isError = manualError != null,
                            modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true)
                        TextButton(enabled = !busy, onClick = {
                            try { selected = pageRanges(ranges, pages).flatMap { it.toList() }.toIntArray(); manualError = null }
                            catch (error: RangeError) { manualError = error.message }
                        }) { Text("Apply selection") }
                        manualError?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
                        if (tool == Manipulation.ROTATE) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(90 to "Clockwise", 270 to "Counterclockwise", 180 to "180°").forEach { (turn, label) ->
                                FilterChip(angle == turn, { angle = turn }, enabled = !busy, label = { Text(label) })
                            }
                            TextButton(enabled = !busy, onClick = { angle = 0 }) { Text("Reset") }
                        }
                        if (tool == Manipulation.DUPLICATE) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            (1..5).forEach { count -> FilterChip(copies == count, { copies = count }, enabled = !busy,
                                label = { Text("$count") }) }
                            TextButton(enabled = !busy, onClick = { copies = 1 }) { Text("Reset copies") }
                            Text("Copies go after each selected page.")
                        }
                    } }
                }
                full { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(name, { if (it.length <= 84) name = it }, label = {
                        Text(if (tool == Manipulation.SPLIT) "Filename prefix" else "Output filename")
                    }, modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true)
                    if (plan != null) {
                        Text("${plan.second.size} PDF(s) · ${plan.third} pages")
                        Text(plan.second.take(3).joinToString(", ") + if (plan.second.size > 3) ", …" else "")
                        if (tool != Manipulation.ROTATE && features and METADATA_OMITTED != 0)
                            Text("The new PDF will omit document-level metadata.")
                    } else if (!blocked && !busy) {
                        Text(configured.exceptionOrNull()?.let { (it as? RangeError)?.message }
                            ?: "Check the selected pages and output settings.")
                    }
                    if (plan?.second?.size == 1) {
                        TextButton(enabled = !busy, onClick = { exportIndex = -1; destination.launch(tree) }) {
                            Text(if (tree == null) "Also save to a folder" else "Change destination")
                        }
                        tree?.lastPathSegment?.let { Text("Destination: ${it.substringAfter(':').take(90)}") }
                        if (tree != null) TextButton(enabled = !busy, onClick = { tree = null }) { Text("Save in PDFcraft only") }
                    } else if (plan != null) Text("Verified files are saved together in PDFcraft. Export individual copies from the results.")
                    Button(enabled = !busy && !blocked && plan != null,
                        onClick = { plan?.let { jobs.run(it.first, it.second, tree.takeIf { _ -> it.second.size == 1 }) } }) {
                        Text(tool.title)
                    }
                } }
                if (tool !in listOf(Manipulation.MERGE, Manipulation.SPLIT) && !protected) {
                    items(pages, key = { it }) { page ->
                        val picked = page in selectedSet
                        PageTile(preview, page, picked, if (busy) null else {
                            { selected = if (picked) selected.filterNot { it == page }.toIntArray() else selected + page }
                        }, if (picked && tool == Manipulation.ROTATE) angle else 0, tool == Manipulation.DELETE)
                    }
                }
            }
        }
    }
    if (fromFiles) {
        val available by remember(sourceSearch) { repository.documents(DocumentQuery(search = sourceSearch)) }.collectAsState(initial = Result.success(com.simplecraft.pdfcraft.documents.DocumentPage(emptyList(), 0)))
        HerbDialog(onDismissRequest = { fromFiles = false }, title = { Text("Add from Files") },
            text = { Column {
                OutlinedTextField(sourceSearch, { sourceSearch = it.take(160) }, label = { Text("Search PDFs") }, singleLine = true)
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(available.getOrNull()?.records.orEmpty(), key = { it.id }) { item ->
                        TextButton(onClick = { jobs.addIndexed(listOf(item.id)); fromFiles = false }) { Text(item.metadata.name) }
                    }
                }
            } }, confirmButton = { TextButton(onClick = { fromFiles = false }) { Text("Close") } })
    }
    passwordFor?.let { item ->
        com.simplecraft.pdfcraft.ProtectScreen()
        HerbDialog(properties = androidx.compose.ui.window.DialogProperties(securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn), onDismissRequest = { passwordFor = null; password = "" }, title = { Text("PDF password") },
            text = { OutlinedTextField(password, { if (it.length <= MAX_PASSWORD) password = it },
                label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation()) },
            confirmButton = { TextButton(enabled = password.isNotEmpty(), onClick = {
                val secret = password.toByteArray(Charsets.UTF_8)
                password = ""; passwordFor = null
                if (secret.size <= MAX_PASSWORD) jobs.retry(item, secret) else { secret.fill(0); jobs.message("The password is too long.") }
            }) { Text("Inspect PDF") } },
            dismissButton = { TextButton(onClick = { password = ""; passwordFor = null }) { Text("Cancel") } })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PageTile(preview: ToolPreview?, page: Int, chosen: Boolean, toggle: (() -> Unit)?, rotation: Int, removing: Boolean) {
    val bitmap by produceState<android.graphics.Bitmap?>(null, preview, page) {
        value = try { preview?.page(page) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    val body: @Composable ColumnScope.() -> Unit = {
        Box(Modifier.fillMaxWidth().height(99.dp).padding(6.dp), contentAlignment = Alignment.Center) {
            bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize().then(
                Modifier.rotate(rotation.toFloat()))) }
        }
        Text("Page ${page + 1}${if (removing && chosen) " · Remove" else ""}", Modifier.padding(5.dp),
            style = MaterialTheme.typography.labelMedium)
    }
    if (toggle == null) OutlinedCard(content = body)
    else OutlinedCard(onClick = toggle, modifier = Modifier.semantics { selected = chosen },
        colors = CardDefaults.outlinedCardColors(containerColor =
            if (chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface),
        content = body)
}
