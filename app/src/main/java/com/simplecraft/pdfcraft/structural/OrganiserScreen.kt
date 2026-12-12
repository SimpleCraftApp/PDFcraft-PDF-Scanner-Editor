package com.simplecraft.pdfcraft.structural

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.documents.DocumentPage
import com.simplecraft.pdfcraft.documents.DocumentQuery
import com.simplecraft.pdfcraft.documents.DocumentRepository
import kotlinx.coroutines.awaitCancellation
import kotlin.math.abs

private val A4 = Paper(595, 842)
private enum class Sheet { LIBRARY, ADD, SELECTION, EDIT, MOVE, BLANK, CROP, RESIZE, PREVIEW, SAVE, EXTRACT, COPIES }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OrganiserScreen(jobs: ManipulationJobs, state: ToolState, repository: DocumentRepository,
    discard: () -> Unit) {
    val view by jobs.organiser.collectAsState()
    val busy = state.checking || state.phase != null
    val sourceMap = remember(view.sources) { view.sources.associateBy(OrganiserSource::key) }
    val pages = view.pages
    val anchor = remember(pages, view.selection) { pages.indexOfFirst { it.id in view.selection } }
    val selectedPage = pages.getOrNull(anchor)
    var focusedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val focus = pages.firstOrNull { it.id == focusedId } ?: selectedPage ?: pages.firstOrNull()
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    val thumbnails = remember(jobs, busy, pages.isEmpty()) { OrganiserThumbnails(jobs) }
    LaunchedEffect(thumbnails) { try { awaitCancellation() } finally { thumbnails.close() } }
    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let { uri -> jobs.organiserPicker(uri, null) }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let { uri -> jobs.organiserPicker(uri, ImagePlacement(A4, 0, ImageFit.FIT)) }
    }
    fun launchPdf() { sheet = null; pdfPicker.launch(arrayOf("application/pdf")) }
    fun launchImage() {
        sheet = null
        imagePicker.launch(arrayOf("image/jpeg", "image/png", "image/webp", "image/heif", "image/heic", "image/heif-sequence"))
    }
    val close = { sheet = null }
    val edit: (PageAssembly.() -> Unit) -> Unit = jobs::changeAssembly
    val showPreview: (LogicalPage) -> Unit = { focusedId = it.id; sheet = Sheet.PREVIEW }
    val title = view.sources.firstOrNull()?.source?.name ?: "Choose a PDF"
    Column(Modifier.widthIn(max = 1120.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
        if (pages.isNotEmpty()) {
            com.simplecraft.pdfcraft.ui.components.WorkflowNote("${pages.size} pages · ${view.selection.size} selected" + if (view.dirty) " · Unsaved changes" else "")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                TextButton({ edit { undo() } }, enabled = !busy && view.undo) { Text("Undo") }
                TextButton({ edit { redo() } }, enabled = !busy && view.redo) { Text("Redo") }
                TextButton({ sheet = Sheet.SELECTION }, enabled = !busy) { Text("Select") }
                TextButton({ sheet = Sheet.EDIT }, enabled = !busy) { Text("Edit pages") }
                TextButton({ sheet = Sheet.ADD }, enabled = !busy) { Text("Add pages") }
                TextButton({ focus?.let(showPreview) }, enabled = !busy && focus != null) { Text("Preview") }
                Button({ sheet = Sheet.SAVE }, enabled = !busy) { Text("Save as new PDF") }
            }
        } else {
            Text("Choose the first document. You can add pages from other PDFs or images once it opens.")
            Row {
                TextButton(::launchPdf, enabled = !busy) { Text("Choose PDF") }
                TextButton({ sheet = Sheet.LIBRARY }, enabled = !busy) { Text("Choose from Files") }
            }
        }
        if (busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (state.checking) "Checking source…" else when (state.phase) {
                    Phase.VALIDATING, Phase.VERIFYING -> "Verifying PDF…"
                    Phase.PUBLISHING -> "Saving verified PDF…"
                    else -> "Preparing PDF…"
                }, Modifier.weight(1f))
                TextButton(jobs::cancel) { Text("Cancel") }
            }
        }
        state.message?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        if (pages.isNotEmpty()) {
            OrganiserGrid(pages, view.selection, sourceMap, thumbnails, busy, edit, showPreview, Modifier.weight(1f))
        }
    }

    val defaultName = title.substringBeforeLast('.').take(60)
    when (sheet) {
        Sheet.LIBRARY -> OrganiserLibrary(repository, close) { jobs.organiserIndexed(it); close() }
        Sheet.ADD -> MenuDialog("Add pages", close, listOf(
            "Choose another PDF" to ::launchPdf,
            "Choose PDF from Files" to { sheet = Sheet.LIBRARY },
            "Insert an image" to ::launchImage,
            "Insert blank pages" to { sheet = Sheet.BLANK }))
        Sheet.SELECTION -> SelectionDialog(pages.size, close, edit)
        Sheet.EDIT -> MenuDialog("Edit pages", close, buildList {
            fun option(label: String, target: Sheet) { add(label to { sheet = target }) }
            fun immediate(label: String, action: PageAssembly.() -> Unit) { add(label to { edit(action); close() }) }
            option("Move selected pages", Sheet.MOVE)
            immediate("Rotate clockwise", { replace(selected.ifEmpty { pages.mapTo(mutableSetOf(), LogicalPage::id) }) { it.rotated(90) } })
            immediate("Rotate counterclockwise", { replace(selected.ifEmpty { pages.mapTo(mutableSetOf(), LogicalPage::id) }) { it.rotated(270) } })
            immediate("Rotate 180°", { replace(selected.ifEmpty { pages.mapTo(mutableSetOf(), LogicalPage::id) }) { it.rotated(180) } })
            option("Crop pages", Sheet.CROP)
            option("Resize pages", Sheet.RESIZE)
            if (view.selection.isNotEmpty()) {
                option("Duplicate selection", Sheet.COPIES)
                option("Extract selection", Sheet.EXTRACT)
                immediate("Reverse selected positions", { reverse(true) })
                immediate("Delete selection", { if (!delete()) jobs.message("Keep at least one page in the assembly.") })
            }
            immediate("Reverse all pages", { reverse(false) })
        })
        Sheet.MOVE -> MoveDialog(view, close, edit)
        Sheet.BLANK -> {
            val neighbour = pages.getOrNull(anchor.coerceAtLeast(0))
            val preview = neighbour?.let { pagePreview(it.origin, sourceMap, thumbnails).value }
            val paper = preview?.let { neighbour.resize?.paper ?: neighbour.crop.visible(it.paper.rotated(neighbour.rotation)) }
            BlankDialog(pages.size, anchor, paper, close) { size, count, slot ->
                val valid = count <= MAX_PAGES - pages.size
                if (valid) edit { insert(List(count) { AssemblyOrigin.Blank(size) }, slot) }
                valid
            }
        }
        Sheet.CROP -> if (focus != null) {
            val preview by pagePreview(focus.origin, sourceMap, thumbnails, large = true)
            CropDialog(focus, preview, view.selection.size, close) { crop, batch ->
                val ids = if (batch) view.selection else setOf(focus.id)
                jobs.cropAssembly(focus, ids, crop)
            }
        }
        Sheet.RESIZE -> if (focus != null) {
            val preview by pagePreview(focus.origin, sourceMap, thumbnails)
            ResizeDialog(focus, preview, view.selection.size, close) { change, batch ->
                jobs.resizeAssembly(if (batch) view.selection else setOf(focus.id), change)
            }
        }
        Sheet.PREVIEW -> if (focus != null) {
            val index = pages.indexOf(focus)
            PreviewDialog(focus, index, pages.size, sourceMap, thumbnails, close) { delta ->
                focusedId = pages.getOrNull(index + delta)?.id
            }
        }
        Sheet.COPIES -> NumberDialog("Duplicate selected pages", "Copies per page", 1..5, close) { count ->
            val valid = view.selection.isNotEmpty() && view.selection.size * count <= MAX_PAGES - pages.size
            if (valid) edit { duplicate(count) }
            valid
        }
        Sheet.SAVE, Sheet.EXTRACT -> {
            val extract = sheet == Sheet.EXTRACT
            SaveDialog(defaultName + if (extract) "_extracted" else "_organised", close) { name ->
                close()
                jobs.saveAssembly(name, extract)
            }
        }
        null -> Unit
    }
    view.pending?.let { source ->
        key(source.key, source.source.uri) {
            InsertDialog(source, pages.size, anchor, jobs::dismissOrganiserInsert, jobs::insertOrganiserSource)
        }
    }
    if (view.confirmExit && sheet != Sheet.SAVE) {
        HerbDialog(onDismissRequest = { jobs.confirmOrganiserExit(false) }, title = { Text("Save your changes?") },
            text = { Text("Save a new PDF or discard your unsaved edits.") },
            confirmButton = { TextButton({ sheet = Sheet.SAVE }) { Text("Save as new PDF") } },
            dismissButton = { Row {
                TextButton(discard) { Text("Discard") }
                TextButton({ jobs.confirmOrganiserExit(false) }) { Text("Continue editing") }
            } })
    }
}

@Composable
private fun OrganiserGrid(pages: List<LogicalPage>, selected: Set<Long>, sources: Map<Int, OrganiserSource>,
    thumbnails: OrganiserThumbnails, busy: Boolean, edit: (PageAssembly.() -> Unit) -> Unit,
    preview: (LogicalPage) -> Unit, modifier: Modifier) {
    val grid = rememberLazyGridState()
    val selection by rememberUpdatedState(selected)
    val update by rememberUpdatedState(edit)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var pointer by remember { mutableStateOf<Offset?>(null) }
    var moving by remember { mutableStateOf(emptySet<Long>()) }
    var moved by remember { mutableStateOf(false) }
    fun nearest(point: Offset, candidates: Set<Long> = emptySet()): LazyGridItemInfo? =
        grid.layoutInfo.visibleItemsInfo.filter { it.key !in candidates }.minByOrNull {
            val dx = (point.x - it.offset.x - it.size.width / 2f) / it.size.width
            val dy = (point.y - it.offset.y - it.size.height / 2f) / it.size.height
            dx * dx + dy * dy
        }
    val drop by remember(grid, rtl) { derivedStateOf {
        val point = pointer
        val target = if (point == null || !moved) null else nearest(point, moving)
        if (target == null || point == null) null
        else (target.key as Long) to ((point.x >= target.offset.x + target.size.width / 2f) != rtl)
    } }
    val dragging = pointer != null && moved
    LaunchedEffect(grid, dragging) {
        while (dragging) {
            withFrameNanos { }
            val point = pointer ?: continue
            if (!moved) continue
            val height = grid.layoutInfo.viewportSize.height
            val edge = minOf(height * .22f, 108f)
            val step = when {
                point.y < edge -> (point.y - edge).coerceAtLeast(-edge) * .22f
                point.y > height - edge -> (point.y - height + edge).coerceAtMost(edge) * .22f
                else -> 0f
            }
            if (abs(step) >= 1f) grid.scrollBy(step)
        }
    }
    val gestures = Modifier.pointerInput(grid, busy) {
        if (!busy) detectDragGesturesAfterLongPress(
            onDragStart = { touch ->
                val item = nearest(touch)
                if (item != null && touch.x >= item.offset.x && touch.x <= item.offset.x + item.size.width &&
                    touch.y >= item.offset.y && touch.y <= item.offset.y + item.size.height) {
                    val id = item.key as Long
                    moving = if (id in selection) selection else setOf(id)
                    if (id !in selection) update { toggle(id) }
                    pointer = touch
                }
                moved = false
            },
            onDragEnd = {
                val ids = moving
                drop?.let { (target, after) -> update { moveRelative(ids, target, after) } }
                pointer = null
                moving = emptySet()
            },
            onDragCancel = { pointer = null; moving = emptySet() },
        ) { event, delta ->
            pointer?.let { point -> event.consume(); pointer = point + delta; moved = true }
        }
    }
    LazyVerticalGrid(GridCells.Adaptive(102.dp), modifier.fillMaxWidth().then(gestures), state = grid,
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 8.dp)) {
        itemsIndexed(pages, key = { _, page -> page.id }) { index, page ->
            val chosen = page.id in selected
            val raster = if (busy) null else pagePreview(page.origin, sources, thumbnails).value
            val highlighted = drop?.first == page.id
            Surface(color = when {
                highlighted -> MaterialTheme.colorScheme.tertiaryContainer
                chosen -> MaterialTheme.colorScheme.secondaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            }, shape = MaterialTheme.shapes.small) {
                Column(Modifier.clickable(enabled = !busy, onClickLabel = "Toggle selection") {
                    edit { toggle(page.id) }
                }.semantics {
                    this.selected = chosen
                    contentDescription = "Page ${index + 1}" + if (page.rotation != 0 || page.crop != PageCrop() || page.resize != null) ", edited" else ""
                    customActions = if (busy) emptyList() else listOf(
                        CustomAccessibilityAction("Preview page") { preview(page); true },
                        CustomAccessibilityAction("Move earlier") { edit { step(setOf(page.id), -1) }; true },
                        CustomAccessibilityAction("Move later") { edit { step(setOf(page.id), 1) }; true },
                        CustomAccessibilityAction("Move to beginning") { edit { move(setOf(page.id), 0) }; true },
                        CustomAccessibilityAction("Move to end") { edit { move(setOf(page.id), this.pages.size - 1) }; true },
                    )
                }.padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(104.dp), contentAlignment = Alignment.Center) {
                        raster?.let { DrawOrganiserPage(it, page, Modifier.fillMaxSize()) }
                    }
                    Text("${index + 1}", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun OrganiserLibrary(repository: DocumentRepository, close: () -> Unit, choose: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val entries by remember(query) { repository.documents(DocumentQuery(search = query)) }
        .collectAsState(initial = Result.success(DocumentPage(emptyList(), 0)))
    HerbDialog(onDismissRequest = close, title = { Text("Choose from Files") }, text = {
        Column {
            OutlinedTextField(query, { query = it.take(160) }, label = { Text("Search PDFs") }, singleLine = true)
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(entries.getOrNull()?.records.orEmpty(), key = { it.id }) { item ->
                    TextButton({ choose(item.id) }) { Text(item.metadata.name) }
                }
            }
        }
    }, confirmButton = { TextButton(close) { Text("Close") } })
}
