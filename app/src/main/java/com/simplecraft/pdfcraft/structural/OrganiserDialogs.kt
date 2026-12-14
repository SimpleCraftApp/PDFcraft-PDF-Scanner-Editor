package com.simplecraft.pdfcraft.structural

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import android.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun MenuDialog(title: String, close: () -> Unit, actions: List<Pair<String, () -> Unit>>) {
    EditorDialog(title, close, null) {
        actions.forEach { (label, action) -> TextButton(action) { Text(label) } }
    }
}

@Composable
internal fun SelectionDialog(count: Int, close: () -> Unit, edit: (PageAssembly.() -> Unit) -> Unit) {
    var range by rememberSaveable { mutableStateOf("") }
    val parse = remember(range, count) { runCatching { pageRanges(range, count) } }
    EditorDialog("Select pages", close, "Apply ranges", parse.isSuccess,
        { edit { select(parse.getOrThrow()) }; close() }) {
        for ((mode, label) in listOf(SelectionMode.ALL to "Select all", SelectionMode.NONE to "Clear selection",
            SelectionMode.INVERT to "Invert selection", SelectionMode.ODD to "Odd pages", SelectionMode.EVEN to "Even pages"))
            TextButton({ edit { select(mode) }; close() }) { Text(label) }
        OutlinedTextField(range, { range = it.take(150_000) }, label = { Text("Pages or ranges") },
            placeholder = { Text("1–3, 5") }, singleLine = true)
        if (range.isNotBlank()) parse.exceptionOrNull()?.message?.let { Text(it) }
    }
}

@Composable
internal fun MoveDialog(view: OrganiserView, close: () -> Unit, edit: (PageAssembly.() -> Unit) -> Unit) {
    val remaining = view.pages.size - view.selection.size
    var position by rememberSaveable { mutableStateOf("1") }
    var relative by rememberSaveable { mutableStateOf("Slot") }
    var issue by rememberSaveable { mutableStateOf(false) }
    val number = position.toIntOrNull()
    val valid = view.selection.isNotEmpty() && number != null && if (relative == "Slot")
        number in 1..(remaining + 1) else view.pages.getOrNull(number - 1)?.id?.let { it !in view.selection } == true
    EditorDialog("Move selected pages", close, "Move", valid, {
        val value = number ?: return@EditorDialog
        val target = view.pages.getOrNull(value - 1)
        edit {
            val moved = if (relative == "Slot") move(selected, value - 1)
                else target?.let { moveRelative(selected, it.id, relative == "After") } == true
            if (!moved) issue = true else close()
        }
    }) {
        if (view.selection.isEmpty()) Text("Select one or more pages first.")
        else {
            Text("The selected pages move together in their current relative order.")
            TextButton({ edit { step(selected, -1) }; close() }) { Text("Move earlier") }
            TextButton({ edit { step(selected, 1) }; close() }) { Text("Move later") }
            TextButton({ edit { move(selected, 0) }; close() }) { Text("Move to beginning") }
            TextButton({ edit { move(selected, remaining) }; close() }) { Text("Move to end") }
            Choices(listOf("Slot", "Before", "After"), relative) { relative = it }
            NumberField(position, { position = it; issue = false },
                if (relative == "Slot") "Position among remaining pages (1–${remaining + 1})" else "Existing page number")
            if (issue) Text("The pages are already at that position.")
        }
    }
}

@Composable
internal fun BlankDialog(total: Int, anchor: Int, neighbour: Paper?, close: () -> Unit,
    insert: (Paper, Int, Int) -> Boolean) {
    var preset by rememberSaveable { mutableStateOf("A4") }
    var orientation by rememberSaveable { mutableStateOf("Portrait") }
    var customWidth by rememberSaveable { mutableStateOf("595") }
    var customHeight by rememberSaveable { mutableStateOf("842") }
    var position by rememberSaveable { mutableStateOf("End") }
    var copies by rememberSaveable { mutableStateOf("1") }
    val size = choosePaper(preset, orientation, customWidth, customHeight, neighbour)
    val count = copies.toIntOrNull()
    EditorDialog("Insert blank pages", close, "Insert", size != null && count != null && count in 1..minOf(100, MAX_PAGES - total),
        { if (size != null && count != null && insert(size, count, insertionSlot(total, anchor, position))) close() }) {
        PaperOptions(preset, { preset = it }, orientation, { orientation = it }, customWidth, { customWidth = it },
            customHeight, { customHeight = it }, neighbour != null)
        NumberField(copies, { copies = it }, "Blank pages, up to 100")
        InsertionOptions(anchor, position) { position = it }
    }
}

@Composable
internal fun InsertDialog(source: OrganiserSource, total: Int, anchor: Int, close: () -> Unit,
    insert: (List<IntRange>, Int, ImagePlacement?) -> Boolean) {
    var input by rememberSaveable { mutableStateOf("") }
    var position by rememberSaveable { mutableStateOf("End") }
    var preset by rememberSaveable { mutableStateOf("A4") }
    var orientation by rememberSaveable { mutableStateOf("Automatic") }
    var width by rememberSaveable { mutableStateOf("595") }
    var height by rememberSaveable { mutableStateOf("842") }
    var margin by rememberSaveable { mutableStateOf("0") }
    var fill by rememberSaveable { mutableStateOf(false) }
    var black by rememberSaveable { mutableStateOf(false) }
    val ratio = source.imageSize
    val size = choosePaper(preset, orientation, width, height, null, ratio)
    val image = if (source.image == null) null else size?.let {
        ImagePlacement(it, margin.toIntOrNull() ?: -1, if (fill) ImageFit.FILL else ImageFit.FIT,
            if (black) Color.BLACK else Color.WHITE).takeIf(ImagePlacement::valid)
    }
    val ranges = remember(input, source.count) {
        runCatching { if (input.isBlank()) listOf(0 until source.count) else pageRanges(input, source.count) }
    }
    val fits = ranges.getOrNull()?.sumOf { it.last - it.first + 1 }?.let { it <= MAX_PAGES - total } == true
    EditorDialog("Insert from ${source.source.name}", close, "Insert", fits && (source.image == null || image != null), {
        insert(ranges.getOrThrow(), insertionSlot(total, anchor, position), image)
    }) {
        if (source.image == null) {
            Text("${source.count} available pages. Leave ranges blank to insert all pages.")
            OutlinedTextField(input, { input = it.take(150_000) }, label = { Text("Pages or ranges") },
                placeholder = { Text("1–3, 5") }, singleLine = true)
            ranges.exceptionOrNull()?.message?.let { Text(it) }
        } else {
            PaperOptions(preset, { preset = it }, orientation, { orientation = it }, width, { width = it },
                height, { height = it }, false, image = true)
            NumberField(margin, { margin = it }, "Margins in points")
            Choices(listOf("Fit image", "Fill and crop image"), if (fill) "Fill and crop image" else "Fit image") {
                fill = it == "Fill and crop image"
            }
            Choices(listOf("White background", "Black background"), if (black) "Black background" else "White background") {
                black = it == "Black background"
            }
        }
        if (!fits && ranges.isSuccess) Text("The assembly can contain up to $MAX_PAGES pages.")
        InsertionOptions(anchor, position) { position = it }
    }
}

@Composable
internal fun CropDialog(page: LogicalPage, preview: PagePreview?, selected: Int, close: () -> Unit,
    apply: (PageCrop, Boolean) -> Unit) {
    var left by rememberSaveable(page.id) { mutableStateOf(page.crop.left.toString()) }
    var top by rememberSaveable(page.id) { mutableStateOf(page.crop.top.toString()) }
    var right by rememberSaveable(page.id) { mutableStateOf(page.crop.right.toString()) }
    var bottom by rememberSaveable(page.id) { mutableStateOf(page.crop.bottom.toString()) }
    var batch by rememberSaveable { mutableStateOf(false) }
    val crop = PageCrop(left.toIntOrNull() ?: -1, top.toIntOrNull() ?: -1, right.toIntOrNull() ?: -1, bottom.toIntOrNull() ?: -1)
    val upright = preview?.paper?.rotated(page.rotation)
    val visible = upright?.let(crop::visible)
    val valid = crop.valid() && visible != null && visible.width >= MIN_VISIBLE_SIDE && visible.height >= MIN_VISIBLE_SIDE
    fun update(value: PageCrop) {
        left = value.left.toString(); top = value.top.toString()
        right = value.right.toString(); bottom = value.bottom.toString()
    }
    EditorDialog("Crop pages", close, "Apply crop", valid, { apply(crop, batch); close() }) {
        Text("Drag an edge or enter margins in points. Cropping hides content. Hidden content stays in the PDF.")
        if (preview != null) DrawOrganiserPage(preview, page.copy(crop = PageCrop(), resize = null),
            Modifier.fillMaxWidth().height(180.dp), crop.takeIf(PageCrop::valid) ?: PageCrop(), ::update)
        NumberField(left, { left = it }, "Left")
        NumberField(top, { top = it }, "Top")
        NumberField(right, { right = it }, "Right")
        NumberField(bottom, { bottom = it }, "Bottom")
        TextButton({ update(PageCrop()) }) { Text("Reset crop") }
        if (selected > 1) BatchChoice(batch, { batch = it }, "Match crop across selected pages of the same size")
        if (!valid && upright != null) Text("Keep at least $MIN_VISIBLE_SIDE points visible in each direction.")
    }
}

@Composable
internal fun ResizeDialog(page: LogicalPage, preview: PagePreview?, selected: Int, close: () -> Unit,
    apply: (PageResize?, Boolean) -> Unit) {
    var preset by rememberSaveable { mutableStateOf("A4") }
    var orientation by rememberSaveable { mutableStateOf("Portrait") }
    var width by rememberSaveable { mutableStateOf("595") }
    var height by rememberSaveable { mutableStateOf("842") }
    var margin by rememberSaveable { mutableStateOf(page.resize?.margin?.toString() ?: "0") }
    var fit by rememberSaveable { mutableStateOf(page.resize?.mode != ResizeMode.CANVAS) }
    var batch by rememberSaveable { mutableStateOf(false) }
    val resize = choosePaper(preset, orientation, width, height, null)?.let {
        PageResize(it, margin.toIntOrNull() ?: -1, if (fit) ResizeMode.FIT else ResizeMode.CANVAS)
    }?.takeIf(PageResize::valid)
    val candidate = if (page.origin is AssemblyOrigin.Blank && resize != null)
        PagePreview(resize.paper.rotated(page.rotation))
    else preview
    EditorDialog("Resize pages", close, "Apply resize", resize != null, { apply(resize, batch); close() }) {
        if (candidate != null) DrawOrganiserPage(candidate, if (page.origin is AssemblyOrigin.Blank && resize != null)
            page.copy(crop = PageCrop(), resize = null) else page.copy(resize = resize), Modifier.fillMaxWidth().height(145.dp))
        PaperOptions(preset, { preset = it }, orientation, { orientation = it }, width, { width = it },
            height, { height = it }, false)
        NumberField(margin, { margin = it }, "Margins in points")
        Choices(listOf("Fit proportionally", "Keep content size"), if (fit) "Fit proportionally" else "Keep content size") {
            fit = it == "Fit proportionally"
        }
        Text("Both modes centre the visible content. Keeping its size requires a canvas large enough to fit it.")
        if (selected > 1) BatchChoice(batch, { batch = it }, "Apply to selected pages")
        if (page.resize != null) TextButton({ apply(null, batch); close() }) { Text("Reset resize") }
    }
}

@Composable
internal fun PreviewDialog(page: LogicalPage, index: Int, total: Int, sources: Map<Int, OrganiserSource>,
    thumbnails: OrganiserThumbnails, close: () -> Unit, jump: (Int) -> Unit) {
    var original by rememberSaveable { mutableStateOf(false) }
    val preview by pagePreview(page.origin, sources, thumbnails, large = true)
    EditorDialog("Preview page ${index + 1} of $total", close, null) {
        Text("Approximate screen preview. Save a new PDF to verify the output.")
        val display = if (original) page.copy(rotation = 0, crop = PageCrop(), resize = null) else page
        if (preview != null) DrawOrganiserPage(preview!!, display, Modifier.fillMaxWidth().height(285.dp))
        else Text("Preview unavailable. Reconnect the source or choose a different PDF if access has changed.")
        Row {
            TextButton({ jump(-1) }, enabled = index > 0) { Text("Previous") }
            TextButton({ jump(1) }, enabled = index < total - 1) { Text("Next") }
        }
        if (page.rotation != 0 || page.crop != PageCrop() || page.resize != null)
            TextButton({ original = !original }) { Text(if (original) "Show pending edits" else "Show source") }
    }
}

@Composable
internal fun NumberDialog(title: String, label: String, limits: IntRange, close: () -> Unit,
    apply: (Int) -> Boolean) {
    var input by rememberSaveable { mutableStateOf(limits.first.toString()) }
    var rejected by rememberSaveable { mutableStateOf(false) }
    val value = input.toIntOrNull()
    EditorDialog(title, close, "Apply", value != null && value in limits,
        { if (value != null && apply(value)) close() else rejected = true }) {
        NumberField(input, { input = it; rejected = false }, label)
        if (rejected) Text("This edit would exceed the assembly limits.")
    }
}

@Composable
internal fun SaveDialog(initial: String, close: () -> Unit, save: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    val validity = remember(name) { runCatching { outputNames(name, 1) } }
    EditorDialog("Save a verified copy", close, "Save PDF", validity.isSuccess, { save(name) }) {
        OutlinedTextField(name, { name = it.take(84) }, label = { Text("Output filename") }, singleLine = true)
        Text("Source PDFs are kept. Standard document-level metadata may be omitted from the assembled copy.")
        validity.exceptionOrNull()?.message?.let { Text(it) }
    }
}

@Composable
private fun EditorDialog(title: String, close: () -> Unit, confirm: String?, enabled: Boolean = true,
    apply: () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    HerbDialog(onDismissRequest = close, title = { Text(title) }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp),
            content = content)
    }, confirmButton = {
        if (confirm == null) TextButton(close) { Text("Close") }
        else TextButton(apply, enabled = enabled) { Text(confirm) }
    }, dismissButton = { if (confirm != null) TextButton(close) { Text("Cancel") } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(choices: List<String>, selection: String, choose: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        choices.forEach { choice -> FilterChip(selection == choice, { choose(choice) }, label = { Text(choice) }) }
    }
}

@Composable
private fun NumberField(value: String, change: (String) -> Unit, label: String) {
    OutlinedTextField(value, { change(it.filter(Char::isDigit).take(5)) }, label = { Text(label) },
        singleLine = true, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun BatchChoice(batch: Boolean, change: (Boolean) -> Unit, label: String) {
    Row {
        Checkbox(batch, change)
        TextButton({ change(!batch) }) { Text(label) }
    }
}

@Composable
private fun InsertionOptions(anchor: Int, position: String, change: (String) -> Unit) {
    if (anchor >= 0) Text("Selected page for insertion is page ${anchor + 1}.")
    Choices(if (anchor >= 0) listOf("Beginning", "Before", "After", "End") else listOf("Beginning", "End"), position, change)
}

private fun insertionSlot(total: Int, anchor: Int, option: String) = when {
    option == "Beginning" -> 0
    option == "Before" && anchor >= 0 -> anchor
    option == "After" && anchor >= 0 -> anchor + 1
    else -> total
}

@Composable
private fun PaperOptions(preset: String, setPreset: (String) -> Unit, orientation: String, setOrientation: (String) -> Unit,
    width: String, setWidth: (String) -> Unit, height: String, setHeight: (String) -> Unit, neighbour: Boolean, image: Boolean = false) {
    Choices(listOf("A4", "A5", "Letter", "Legal", "Custom") + if (neighbour) listOf("Match neighbour") else
        if (image) listOf("Image aspect") else emptyList(), preset, setPreset)
    if (preset != "Match neighbour") {
        Choices(if (image) listOf("Automatic", "Portrait", "Landscape") else listOf("Portrait", "Landscape"),
            orientation, setOrientation)
    }
    if (preset == "Custom") {
        NumberField(width, setWidth, "Width in points")
        NumberField(height, setHeight, "Height in points")
    }
}

private fun choosePaper(preset: String, orientation: String, width: String, height: String,
    neighbour: Paper?, image: Paper? = null): Paper? {
    if (preset == "Match neighbour") return neighbour?.takeIf(Paper::valid)
    val size = when (preset) {
        "A5" -> Paper(420, 595)
        "Letter" -> Paper(612, 792)
        "Legal" -> Paper(612, 1008)
        "Custom" -> Paper(width.toIntOrNull() ?: 0, height.toIntOrNull() ?: 0)
        "Image aspect" -> image?.let {
            val scale = 842.0 / maxOf(it.width, it.height)
            Paper((it.width * scale).roundToInt(), (it.height * scale).roundToInt())
        } ?: return null
        else -> Paper(595, 842)
    }
    val landscape = orientation == "Landscape" || (orientation == "Automatic" && image != null && image.width > image.height)
    return (if ((size.width > size.height) == landscape) size else size.rotated(90)).takeIf(Paper::valid)
}
