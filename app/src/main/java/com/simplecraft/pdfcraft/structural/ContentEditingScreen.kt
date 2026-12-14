package com.simplecraft.pdfcraft.structural

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private data class ContentSource(val fingerprint: Fingerprint, val report: StructuralReport)

internal class ContentDraft(initial: Uri?, startPage: Int) {
    var uri by mutableStateOf(initial)
    var page by mutableIntStateOf(startPage)
    var generation by mutableIntStateOf(0)
    var expected by mutableStateOf<Fingerprint?>(null)
    var changes by mutableStateOf(emptyList<ContentChange>())
    var history by mutableStateOf(emptyList<List<ContentChange>>())
    var future by mutableStateOf(emptyList<List<ContentChange>>())
    var picture by mutableStateOf<ContentImage?>(null)
}

@Composable
internal fun ContentEditingScreen(draft: ContentDraft, onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val jobs = remember(context) { ContentJobs(context) }
    val scope = rememberCoroutineScope()
    val uri = draft.uri
    val page = draft.page
    val generation = draft.generation
    var source by remember(generation) { mutableStateOf<ContentSource?>(null) }
    var pageData by remember(generation, page) { mutableStateOf<ContentPage?>(null) }
    var preview by remember(generation, page) { mutableStateOf<Bitmap?>(null) }
    var draftPreview by remember(generation, page) { mutableStateOf<Bitmap?>(null) }
    var selected by remember(generation, page) { mutableStateOf<ContentObject?>(null) }
    var kind by remember(generation, page) { mutableStateOf<ContentKind?>(null) }
    var changes by draft::changes
    var history by draft::history
    var future by draft::future
    var picture by draft::picture
    var job by remember { mutableStateOf<Job?>(null) }
    var opening by remember(uri) { mutableStateOf(uri != null) }
    var message by remember(uri) { mutableStateOf<String?>(null) }
    var guard by remember { mutableStateOf<(() -> Unit)?>(null) }
    var place by remember(uri, page) { mutableStateOf(false) }
    var text by remember(uri, page) { mutableStateOf("") }
    var x by remember(uri, page) { mutableStateOf("20") }
    var y by remember(uri, page) { mutableStateOf("25") }
    var width by remember(uri, page) { mutableStateOf("25") }
    var height by remember(uri, page) { mutableStateOf("25") }
    var fontSize by remember(uri, page) { mutableStateOf("12") }
    var style by remember(uri, page) { mutableIntStateOf(0) }
    var angle by remember(uri, page) { mutableIntStateOf(0) }
    var reflected by remember(uri, page) { mutableStateOf(false) }
    var color by remember(uri, page) { mutableIntStateOf(0) }
    var query by remember(uri, page) { mutableStateOf("") }
    var replacement by remember(uri, page) { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }

    val busy = job != null
    fun confirm(action: () -> Unit) {
        if (changes.isEmpty() && !busy) action() else guard = action
    }
    BackHandler { confirm(onClose) }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { result ->
        if (result != null) {
            changes = emptyList()
            history = emptyList()
            future = emptyList()
            draftPreview = null
            picture = null
            selected = null
            kind = null
            draft.uri = result
            draft.page = 0
            draft.expected = null
            draft.generation++
        }
    }
    val chooseImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { result ->
        if (result != null && !busy) job = scope.launch {
            try {
                picture = jobs.selectImage(result)
                message = "Image selected for insertion or replacement."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: StructuralException) { message = problem(failure.error) }
            catch (_: Exception) { message = "This image could not be opened." }
            finally { job = null }
        }
    }

    fun select(item: ContentObject?) {
        selected = item
        kind = item?.kind
        x = item?.let { (it.x / 100.0).toString() } ?: "20"
        y = item?.let { (it.y / 100.0).toString() } ?: "25"
        width = item?.takeIf { it.width > 0 }?.let { (it.width / 100.0).toString() } ?: "25"
        height = item?.takeIf { it.height > 0 }?.let { (it.height / 100.0).toString() } ?: "25"
        text = item?.text.orEmpty()
        fontSize = (item?.fontSize?.takeIf { it in 4..96 } ?: 12).toString()
        color = item?.color ?: 0
        style = 0
        angle = item?.rotation ?: 0
        reflected = item?.reflected == true
    }

    fun update(next: List<ContentChange>) {
        if (next == changes) return
        try { if (next.isNotEmpty()) contentWire(next) }
        catch (failure: StructuralException) { message = problem(failure.error); return }
        history = (history + listOf(changes)).takeLast(24)
        changes = next
        future = emptyList()
        draftPreview = null
        message = "Change added to the draft."
    }

    fun queue(action: ContentAction) {
        if (action == ContentAction.CORRECT_OCR) {
            val item = selected ?: return
            update(changes.filterNot { it.page == page && it.id == item.id } +
                ContentChange(action, page, item.id, text = text))
            return
        }
        val px = percent(x)
        val py = percent(y)
        val w = if (action in listOf(ContentAction.WRITE_TEXT, ContentAction.INSERT_TEXT)) fontSize.toIntOrNull()
            ?.takeIf { it in 4..96 } else percent(width)
        val h = percent(height)
        if (listOf(px, py, w, h).any { it == null }) { message = "Enter valid dimensions and positions."; return }
        if (action in listOf(ContentAction.WRITE_TEXT, ContentAction.INSERT_TEXT) &&
            (text.isBlank() || text.any { it !in ' '..'~' })) {
            message = "Enter printable ASCII text. Multi-line text and embedded subsets are unavailable."
            return
        }
        val additions = listOf(ContentAction.INSERT_IMAGE, ContentAction.INSERT_TEXT, ContentAction.INSERT_RECTANGLE,
            ContentAction.DUPLICATE_IMAGE, ContentAction.REORDER)
        val replaceExisting = action !in additions
        val id = selected?.id ?: -1
        val old = if (!replaceExisting) changes else changes.filterNot { it.id == id && it.page == page &&
            it.action !in additions }
        val shape = ContentChange(action, page, id, x = checkNotNull(px), y = checkNotNull(py),
            width = checkNotNull(w), height = checkNotNull(h), rotation = angle, color = color,
            style = if (kind == ContentKind.TEXT) style else if (reflected) 1 else 0,
            text = if (action in listOf(ContentAction.WRITE_TEXT, ContentAction.INSERT_TEXT)) text else "")
        update(old + shape)
    }

    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { directory ->
        val chosen = uri ?: return@rememberLauncherForActivityResult
        val hash = source?.fingerprint ?: return@rememberLauncherForActivityResult
        if (directory == null || changes.isEmpty() || busy) return@rememberLauncherForActivityResult
        job = scope.launch {
            try {
                jobs.save(chosen, hash, changes, picture, "Edited content.pdf", TreeDestination(context, directory))
                changes = emptyList()
                history = emptyList()
                future = emptyList()
                draftPreview = null
                message = "Verified PDF copy saved. Open the copy to continue editing."
            } catch (cancelled: CancellationException) { message = "Save cancelled."; throw cancelled }
            catch (failure: StructuralException) { message = problem(failure.error) }
            catch (_: Exception) { message = "The PDF copy could not be saved." }
            finally { job = null }
        }
    }

    LaunchedEffect(generation, uri) {
        val chosen = uri ?: return@LaunchedEffect
        opening = true
        try {
            val (hash, report) = jobs.inspect(chosen)
            if (draft.expected?.let { it != hash } == true) fail(StructuralError.SOURCE_CHANGED)
            draft.expected = hash
            draft.page = page.coerceIn(0, report.pages - 1)
            source = ContentSource(hash, report)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: StructuralException) { message = problem(failure.error) }
        catch (_: Exception) { message = "The PDF could not be inspected." }
        finally { opening = false }
    }

    val protected = source?.let { it.report.features and (SIGNATURE or ENCRYPTED) != 0 } == true
    val picturePinned = sequenceOf(changes, history.flatten(), future.flatten()).flatten().any {
        it.action == ContentAction.INSERT_IMAGE || it.action == ContentAction.REPLACE_IMAGE
    }
    LaunchedEffect(source, page, uri) {
        val info = source ?: return@LaunchedEffect
        val chosen = uri ?: return@LaunchedEffect
        if (protected) {
            message = "Content editing is unavailable for signed and encrypted PDFs."
            return@LaunchedEffect
        }
        opening = true
        try {
            preview = jobs.previewSource(chosen, page, info.fingerprint)
            pageData = jobs.inspectPage(chosen, page, info.fingerprint)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: StructuralException) {
            message = if (failure.error == StructuralError.PRESERVATION)
                "This page uses content outside the qualified editing subset." else problem(failure.error)
        } catch (_: Exception) { message = "This page could not be inspected." }
        finally { opening = false }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { confirm(onClose) }) { Text("Back") }
            TextButton(enabled = !busy, onClick = { confirm { choose.launch(arrayOf("application/pdf")) } }) {
                Text(if (uri == null) "Choose PDF" else "Change PDF")
            }
            if (busy) TextButton(onClick = { job?.cancel() }) { Text("Cancel") }
        }
        if (busy || opening) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let { com.simplecraft.pdfcraft.ui.components.WorkflowNote(it) }
        source?.let { info ->
            Row {
                TextButton(enabled = page > 0 && !busy, onClick = { message = null; draft.page-- }) { Text("Previous") }
                Text("Page " + (page + 1) + " of " + info.report.pages)
                TextButton(enabled = page + 1 < info.report.pages && !busy, onClick = { message = null; draft.page++ }) { Text("Next") }
            }
        }
        val actual = draftPreview ?: preview
        if (actual != null) {
            Text(if (draftPreview != null) "Rendered proof of the draft" else "Original page preview",
                style = MaterialTheme.typography.labelMedium)
            ObjectPreview(actual, if (draftPreview == null) selected else null,
                if (!busy && draftPreview == null) ({ left, top ->
                    if (place && kind != null) {
                        x = (left / 100.0).toString()
                        y = (top / 100.0).toString()
                        place = false
                    } else pageData?.objects?.lastOrNull { item ->
                        item.width > 0 && item.height > 0 && left in item.x..(item.x + item.width) &&
                            top in item.top..(item.top + item.height)
                    }?.let(::select)
                }) else null)
        }
        pageData?.let { content ->
            Text("Supported page objects", style = MaterialTheme.typography.titleMedium)
            if (content.objects.isEmpty()) Text("No existing objects can be safely changed on this page.")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                items(content.objects, key = { it.id }) { item ->
                    FilterChip(selected?.id == item.id, { select(item) }, enabled = !busy,
                        label = { Text(item.kind.label + " " + (item.id + 1) + " · " + item.text.ifBlank { item.details }.take(35)) })
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(enabled = !busy && content.insertable, onClick = { select(null); kind = ContentKind.TEXT }) { Text("Insert text") }
                TextButton(enabled = !busy && content.insertable, onClick = {
                    select(null)
                    kind = ContentKind.IMAGE
                    if (!picturePinned) chooseImage.launch(arrayOf("image/*"))
                }) { Text("Insert image") }
                TextButton(enabled = !busy && content.insertable, onClick = { select(null); kind = ContentKind.RECTANGLE }) {
                    Text("Insert rectangle")
                }
                TextButton(enabled = !busy && content.objects.any { it.kind == ContentKind.TEXT },
                    onClick = { showSearch = !showSearch }) { Text("Find and replace") }
            }
            if (showSearch) {
                OutlinedTextField(query, { if (it.length <= 120) query = it }, label = { Text("Find on this page") },
                    modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true)
                OutlinedTextField(replacement, { if (it.length <= 120) replacement = it }, label = { Text("Replace with") },
                    modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true)
                val hits = if (query.isBlank()) emptyList() else content.objects.filter { it.kind == ContentKind.TEXT && it.text.contains(query) }
                TextButton(enabled = !busy && hits.isNotEmpty() && replacement.all { it in ' '..'~' }, onClick = {
                    val replacements = hits.map { item ->
                        val changed = item.text.replace(query, replacement)
                        if (changed.isBlank()) ContentChange(ContentAction.DELETE, page, item.id)
                        else ContentChange(ContentAction.WRITE_TEXT, page, item.id, x = item.x, y = item.y,
                            width = item.fontSize, color = item.color, text = changed)
                    }
                    update(changes.filterNot { old ->
                        old.page == page && old.action != ContentAction.REORDER && hits.any { it.id == old.id }
                    } + replacements)
                }) { Text("Queue replacements (" + hits.size + ")") }
            }
        }
        if (kind == ContentKind.OCR_WORD) {
            OutlinedTextField(text, { if (it.length <= 160) text = it }, Modifier.fillMaxWidth(),
                label = { Text("Searchable word") }, singleLine = true, enabled = !busy)
            Text("The scan will look the same. The corrected word will be available for search and extraction.")
            Button(enabled = !busy && text.isNotBlank() && text != selected?.text,
                onClick = { queue(ContentAction.CORRECT_OCR) }) { Text("Queue OCR correction") }
        }
        kind?.takeUnless { it == ContentKind.OCR_WORD }?.let { type ->
            selected?.let { Text(it.details, style = MaterialTheme.typography.labelMedium) }
            if (type == ContentKind.TEXT) OutlinedTextField(text, { if (it.length <= 160) text = it },
                modifier = Modifier.fillMaxWidth(), label = { Text("Text") }, enabled = !busy, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PositionField(x, { x = it }, "Left %", !busy, Modifier.weight(1f))
                PositionField(y, { y = it }, if (type == ContentKind.TEXT) "Baseline %" else "Top %", !busy, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (type == ContentKind.TEXT) PositionField(fontSize, { fontSize = it }, "Font size pt", !busy, Modifier.weight(1f))
                else {
                    PositionField(width, { width = it }, "Width %", !busy, Modifier.weight(1f))
                    PositionField(height, { height = it }, "Height %", !busy, Modifier.weight(1f))
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(enabled = !busy, onClick = { place = !place; draftPreview = null }) {
                    Text(if (place) "Tap page to position" else "Position on page")
                }
                if (type == ContentKind.IMAGE) {
                    TextButton(enabled = !busy, onClick = { angle = (angle + 90) % 360 }) { Text("Rotate " + angle + "°") }
                    TextButton(enabled = !busy, onClick = { reflected = !reflected }) { Text(if (reflected) "Reflected" else "Reflect") }
                } else {
                    val current = editPalette.indexOfFirst { it.second == color }
                    TextButton(enabled = !busy, onClick = { color = editPalette[(current + 1) % editPalette.size].second }) {
                        Text(editPalette.getOrNull(current)?.first ?: "Original colour")
                    }
                    if (type == ContentKind.TEXT) TextButton(enabled = !busy, onClick = { style = (style + 1) % 5 }) {
                        Text(listOf(if (selected == null) "Helvetica" else "Original font", "Helvetica bold", "Helvetica oblique", "Courier", "Times")[style])
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                val primary = when (type) {
                    ContentKind.TEXT -> if (selected == null) ContentAction.INSERT_TEXT else ContentAction.WRITE_TEXT
                    ContentKind.IMAGE -> if (selected == null) ContentAction.INSERT_IMAGE else ContentAction.TRANSFORM_IMAGE
                    ContentKind.RECTANGLE -> if (selected == null) ContentAction.INSERT_RECTANGLE else ContentAction.TRANSFORM_RECTANGLE
                    ContentKind.OCR_WORD -> error("OCR uses its own correction action")
                }
                Button(enabled = !busy && (primary != ContentAction.INSERT_IMAGE || picture != null),
                    onClick = { queue(primary) }) { Text("Queue change") }
                if (type == ContentKind.IMAGE && selected != null) {
                    TextButton(enabled = !busy, onClick = { queue(ContentAction.DUPLICATE_IMAGE) }) { Text("Duplicate") }
                    TextButton(enabled = !busy && !picturePinned, onClick = { chooseImage.launch(arrayOf("image/*")) }) { Text("Choose replacement") }
                    TextButton(enabled = !busy && picture != null, onClick = { queue(ContentAction.REPLACE_IMAGE) }) { Text("Queue replacement") }
                }
                if (selected != null) TextButton(enabled = !busy, onClick = { queue(ContentAction.DELETE) }) { Text("Remove object") }
            }
            val item = selected
            if (item != null && pageData?.canReorder == true) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(enabled = !busy, onClick = {
                        update(changes + ContentChange(ContentAction.REORDER, page, item.id))
                    }) { Text("Send existing object to back") }
                    TextButton(enabled = !busy, onClick = {
                        update(changes + ContentChange(ContentAction.REORDER, page, item.id, style = 1))
                    }) { Text("Bring existing object to front") }
                }
            }
            if (type == ContentKind.IMAGE && picturePinned) Text("Queued edits use the selected image for this draft.")
        }
        if (changes.isNotEmpty() || history.isNotEmpty() || future.isNotEmpty()) {
            HorizontalDivider()
            Text(changes.size.toString() + " pending content changes")
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(enabled = !busy && history.isNotEmpty(), onClick = {
                    future = future + listOf(changes); changes = history.last(); history = history.dropLast(1); draftPreview = null
                }) { Text("Undo") }
                TextButton(enabled = !busy && future.isNotEmpty(), onClick = {
                    history = history + listOf(changes); changes = future.last(); future = future.dropLast(1); draftPreview = null
                }) { Text("Redo") }
                TextButton(enabled = !busy && source != null && changes.isNotEmpty(), onClick = {
                    val chosen = uri
                    val hash = source?.fingerprint
                    if (chosen != null && hash != null) job = scope.launch {
                        try {
                            draftPreview = jobs.previewDraft(chosen, page, hash, changes, picture)
                            message = "Draft reopened and rendered successfully."
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: StructuralException) { message = problem(failure.error) }
                        catch (_: Exception) { message = "Unable to render the editing draft." }
                        finally { job = null }
                    }
                }) { Text("Render draft") }
                Button(enabled = !busy && source != null && changes.isNotEmpty(), onClick = { folder.launch(null) }) { Text("Save PDF copy") }
            }
        }
    }

    guard?.let { action ->
        HerbDialog(onDismissRequest = { guard = null }, title = { Text("Discard pending content edits?") },
            text = { Text("Unsaved edits are held in this session.") },
            confirmButton = { TextButton(onClick = { job?.cancel(); guard = null; action() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { guard = null }) { Text("Keep editing") } })
    }
}

private val editPalette = listOf("Black" to 0x000000, "Navy" to 0x172c58, "Red" to 0xad2539, "Green" to 0x217947)

private fun percent(value: String): Int? = value.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..100.0 }
    ?.let { (it * 100).roundToInt() }

@Composable
private fun PositionField(value: String, set: (String) -> Unit, label: String, enabled: Boolean, modifier: Modifier) {
    OutlinedTextField(value, { if (it.length <= 8) set(it) }, label = { Text(label) }, modifier = modifier,
        enabled = enabled, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}

@Composable
private fun ObjectPreview(bitmap: Bitmap, selected: ContentObject?, locate: ((Int, Int) -> Unit)?) {
    val latest by rememberUpdatedState(locate)
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Box(Modifier.fillMaxWidth().aspectRatio(bitmap.width.toFloat() / bitmap.height)) {
        Image(image, "PDF editing preview", Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize().pointerInput(bitmap) {
            detectTapGestures { point ->
                latest?.invoke((point.x * CONTENT_GRID / size.width).toInt().coerceIn(0, CONTENT_GRID),
                    (point.y * CONTENT_GRID / size.height).toInt().coerceIn(0, CONTENT_GRID))
            }
        }) {
            if (selected != null && selected.width > 0 && selected.height > 0) {
                drawRect(Color(0xff0d64bd),
                    Offset(selected.x * size.width / CONTENT_GRID, selected.top * size.height / CONTENT_GRID),
                    Size(selected.width * size.width / CONTENT_GRID, selected.height * size.height / CONTENT_GRID),
                    style = Stroke(2.dp.toPx()))
            }
        }
    }
}
