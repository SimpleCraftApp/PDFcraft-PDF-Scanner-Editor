package com.simplecraft.pdfcraft.scanner

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withTranslation
import com.simplecraft.pdfcraft.structural.Paper
import com.simplecraft.pdfcraft.structural.decodePageImage
import com.simplecraft.pdfcraft.structural.outputNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun ScanDialog(title: String, close: () -> Unit, confirm: String?, enabled: Boolean = true,
    apply: () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    HerbDialog(onDismissRequest = close, title = { Text(title) },
        text = { Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(7.dp), content = content) },
        confirmButton = {
            if (confirm == null) TextButton(close) { Text("Close") }
            else TextButton(apply, enabled = enabled) { Text(confirm) }
        },
        dismissButton = { if (confirm != null) TextButton(close) { Text("Cancel") } })
}

@Composable
internal fun ScanOptions(title: String, close: () -> Unit, choices: List<Pair<String, () -> Unit>>) {
    ScanDialog(title, close, null) {
        for ((label, choose) in choices) TextButton(choose, Modifier.fillMaxWidth()) { Text(label) }
    }
}

@Composable
private fun rawPreview(jobs: ScanJobs, page: ScanPage) = produceState<Bitmap?>(null, page.source) {
    value = try { withContext(Dispatchers.IO) { decodePageImage(jobs.source(page), 820).bitmap } }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { null }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ScanCropDialog(jobs: ScanJobs, page: ScanPage, close: () -> Unit, apply: (Quad, Int) -> Unit) {
    var positions by rememberSaveable(page.id.toString()) {
        mutableStateOf(page.crop.points.flatMap { listOf(it.x, it.y) }.toFloatArray())
    }
    var turns by rememberSaveable(page.id.toString()) { mutableIntStateOf(page.turns) }
    var chosen by rememberSaveable { mutableIntStateOf(0) }
    val quad = Quad.from(List(4) { Corner(positions[it * 2], positions[it * 2 + 1]) })
    fun set(updated: Quad) { positions = updated.points.flatMap { listOf(it.x, it.y) }.toFloatArray() }
    val bitmap by rawPreview(jobs, page)
    val accent = MaterialTheme.colorScheme.primary
    val dot = MaterialTheme.colorScheme.onPrimary
    val shape by rememberUpdatedState(quad)
    val changeCorner by rememberUpdatedState<(Int, Corner) -> Unit> { index, point ->
        val changed = shape.replace(index, point)
        if (changed.valid()) set(changed)
    }
    ScanDialog("Adjust document corners", close, "Apply crop", quad.valid() && bitmap != null, { apply(quad, turns) }) {
        Text("Drag each corner or choose a corner and adjust its position.")
        val raster = bitmap
        if (raster != null) {
            val w = if (turns % 2 == 0) raster.width else raster.height
            val h = if (turns % 2 == 0) raster.height else raster.width
            Canvas(Modifier.fillMaxWidth().height(230.dp).semantics { contentDescription = "Scan with four adjustable crop corners" }
                .pointerInput(raster, turns) {
                    var active = 0
                    var touch = Offset.Zero
                    fun fitted() = fittedRect(size.width.toFloat(), size.height.toFloat(), w, h)
                    detectDragGestures(onDragStart = {
                        touch = it
                        val b = fitted()
                        val target = Corner((it.x - b.left) / b.width, (it.y - b.top) / b.height)
                        active = shape.points.indices.minBy { index -> shape.points[index].rotate(turns).distance(target) }
                        chosen = active
                    }) { event, movement ->
                        event.consume()
                        touch += movement
                        val b = fitted()
                        val upright = Corner(((touch.x - b.left) / b.width).coerceIn(0f, 1f),
                            ((touch.y - b.top) / b.height).coerceIn(0f, 1f))
                        changeCorner(active, upright.rotate(-turns))
                    }
                }) {
                val bounds = fittedRect(size.width, size.height, w, h)
                drawIntoCanvas { compose ->
                    val canvas = compose.nativeCanvas
                    canvas.withTranslation(bounds.center.x, bounds.center.y) {
                        rotate(turns * 90f)
                        val scale = bounds.width / w
                        this.scale(scale, scale)
                        drawBitmap(raster, -raster.width / 2f, -raster.height / 2f,
                            android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                    }
                }
                val points = quad.points.map { it.rotate(turns) }
                    .map { Offset(bounds.left + it.x * bounds.width, bounds.top + it.y * bounds.height) }
                points.forEachIndexed { index, point ->
                    drawLine(accent, point, points[(index + 1) % 4], 2.dp.toPx())
                    drawCircle(accent, (if (index == chosen) 9.dp else 6.dp).toPx(), point)
                    drawCircle(dot, 2.dp.toPx(), point)
                }
            }
        } else Text("Opening the original image…")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("Upper left", "Upper right", "Lower right", "Lower left").forEachIndexed { index, string ->
                FilterChip(chosen == index, { chosen = index }, label = { Text(string) })
            }
        }
        val selected = quad.points[chosen].rotate(turns)
        fun adjust(x: Float, y: Float) { changeCorner(chosen, Corner(x, y).rotate(-turns)) }
        Text("Horizontal corner position")
        Slider(selected.x, { adjust(it, selected.y) }, modifier = Modifier.semantics { contentDescription = "Horizontal corner position" })
        Text("Vertical corner position")
        Slider(selected.y, { adjust(selected.x, it) }, modifier = Modifier.semantics { contentDescription = "Vertical corner position" })
        FlowRow {
            TextButton({ turns = (turns + 1) % 4 }) { Text("Rotate") }
            TextButton({ set(Quad.Full) }) { Text("Entire image") }
            TextButton({ page.detected?.let(::set) }, enabled = page.detected != null) { Text("Automatic corners") }
        }
    }
}

@Composable
internal fun BookDialog(jobs: ScanJobs, page: ScanPage, close: () -> Unit, apply: (Quad, Quad) -> Unit) {
    var fraction by rememberSaveable { mutableFloatStateOf(.5f) }
    val (left, right) = page.crop.split(fraction)
    val bitmap by rawPreview(jobs, page)
    val accent = MaterialTheme.colorScheme.primary
    ScanDialog("Split book spread", close, "Create two pages", left.valid() && right.valid(), { apply(left, right) }) {
        Text("Place the divider at the gutter. Adjust each page’s crop after splitting.")
        val image = bitmap
        if (image != null) Box(Modifier.fillMaxWidth().height(240.dp)) {
            Image(image.asImageBitmap(), "Original book spread", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            Canvas(Modifier.fillMaxSize()) {
                val b = fittedRect(size.width, size.height, image.width, image.height)
                fun point(p: Corner) = Offset(b.left + p.x * b.width, b.top + p.y * b.height)
                drawLine(accent, point(left.tr), point(left.br), 3.dp.toPx())
            }
        }
        Slider(fraction, { fraction = it }, valueRange = .15f.. .85f,
            modifier = Modifier.semantics { contentDescription = "Book page divider position" })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilterDialog(initial: Enhancement, selected: Int, close: () -> Unit, apply: (Enhancement, Boolean) -> Unit) {
    var filter by rememberSaveable { mutableStateOf(initial) }
    var batch by rememberSaveable { mutableStateOf(false) }
    ScanDialog("Document enhancement", close, "Apply enhancement", apply = { apply(filter, batch) }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Enhancement.entries.forEach { FilterChip(filter == it, { filter = it }, label = { Text(it.label) }) }
        }
        Text(if (filter == Enhancement.BINARY) "Black and white uses local thresholds to emphasise text."
            else "Preview the enhancement from the scan page. The source image stays available.")
        BatchScanChoice(selected, batch) { batch = it }
    }
}

@Composable
internal fun TuningDialog(initial: Tuning, selected: Int, close: () -> Unit, apply: (Tuning, Boolean) -> Unit) {
    var values by rememberSaveable {
        mutableStateOf(intArrayOf(initial.brightness, initial.contrast, initial.saturation,
            initial.exposure, initial.sharpness, initial.threshold))
    }
    var shadows by rememberSaveable { mutableStateOf(initial.shadows) }
    var batch by rememberSaveable { mutableStateOf(false) }
    ScanDialog("Adjust image", close, "Apply adjustments", apply = {
        apply(Tuning(values[0], values[1], values[2], values[3], values[4], values[5], shadows), batch)
    }) {
        listOf("Brightness", "Contrast", "Saturation", "Exposure", "Sharpness", "Black and white threshold").forEachIndexed { index, label ->
            Text("$label ${values[index]}")
            Slider(values[index].toFloat(), { value -> values = values.copyOf().also { it[index] = value.roundToInt() } },
                valueRange = (if (index == 4) 0f else -50f)..50f,
                modifier = Modifier.semantics { contentDescription = label })
        }
        Row { Checkbox(shadows, { shadows = it }); Text("Correct shadows in supported modes") }
        TextButton({ values = IntArray(6); shadows = true }) { Text("Reset adjustments") }
        BatchScanChoice(selected, batch) { batch = it }
    }
}

@Composable
private fun BatchScanChoice(selected: Int, batch: Boolean, change: (Boolean) -> Unit) {
    Row { Checkbox(batch, change); Text(if (selected > 0) "Apply to selected pages" else "Apply to all pages") }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PaperDialog(initial: ScanPlacement, close: () -> Unit, reset: (() -> Unit)? = null,
    apply: (ScanPlacement) -> Unit) {
    var paper by rememberSaveable { mutableStateOf(initial.paper) }
    var direction by rememberSaveable { mutableStateOf(initial.direction) }
    var margin by rememberSaveable { mutableStateOf(initial.margin.toString()) }
    var width by rememberSaveable { mutableStateOf(initial.custom.width.toString()) }
    var height by rememberSaveable { mutableStateOf(initial.custom.height.toString()) }
    var black by rememberSaveable { mutableStateOf(initial.black) }
    val inset = margin.toIntOrNull()
    val custom = Paper(width.toIntOrNull() ?: 0, height.toIntOrNull() ?: 0)
    val candidate = when (paper) { ScanPaper.CUSTOM -> custom; else -> paper.size }
    val valid = inset != null && inset in 0..100 && (candidate == null ||
        candidate.valid() && minOf(candidate.width, candidate.height) >= inset * 2 + 12)
    ScanDialog("PDF paper settings", close, "Apply settings", valid, {
        apply(ScanPlacement(paper, direction, checkNotNull(inset), if (paper == ScanPaper.CUSTOM) custom else initial.custom, black))
    }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            ScanPaper.entries.forEach { FilterChip(paper == it, { paper = it }, label = { Text(it.label) }) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            PaperDirection.entries.forEach {
                FilterChip(direction == it, { direction = it }, label = { Text(it.name.lowercase().replaceFirstChar(Char::uppercaseChar)) })
            }
        }
        if (paper == ScanPaper.CUSTOM) {
            ScanNumber(width, { width = it }, "Width in points")
            ScanNumber(height, { height = it }, "Height in points")
        }
        ScanNumber(margin, { margin = it }, "Margins in points")
        FlowRow {
            FilterChip(!black, { black = false }, label = { Text("White paper") })
            FilterChip(black, { black = true }, label = { Text("Black paper") })
        }
        Text("The image keeps its proportions and fits inside the margins.")
        if (reset != null) TextButton(reset) { Text("Use document paper settings") }
    }
}

@Composable
private fun ScanNumber(value: String, change: (String) -> Unit, label: String) {
    OutlinedTextField(value, { change(it.filter(Char::isDigit).take(4)) }, label = { Text(label) },
        modifier = Modifier.fillMaxWidth(), singleLine = true)
}

@Composable
internal fun ScanSaveDialog(initial: ScanQuality, allowCardPairs: Boolean, initiallyPaired: Boolean, close: () -> Unit,
    save: (String, ScanQuality, Boolean) -> Unit) {
    var name by rememberSaveable { mutableStateOf("Scan") }
    var quality by rememberSaveable { mutableStateOf(initial) }
    var pair by rememberSaveable { mutableStateOf(initiallyPaired) }
    val validation = remember(name) { runCatching { outputNames(name, 1) } }
    ScanDialog("Save a new PDF", close, "Save PDF", validation.isSuccess, { save(name, quality, allowCardPairs && pair) }) {
        OutlinedTextField(name, { name = it.take(84) }, label = { Text("PDF filename") }, singleLine = true)
        validation.exceptionOrNull()?.message?.let { Text(it) }
        for (preset in ScanQuality.entries) {
            Row {
                RadioButton(preset == quality, { quality = preset }, modifier = Modifier.semantics { contentDescription = preset.label })
                Text(preset.label, Modifier.padding(top = 13.dp))
            }
        }
        if (allowCardPairs) Row {
            Checkbox(pair, { pair = it })
            Text("Place consecutive ID front and back images on one PDF page")
        }
        Text("Colour uses lossless encoding at Maximum and JPEG at other settings. Black and white and grayscale use lossless encoding.")
    }
}
