package com.simplecraft.pdfcraft.structural

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.reader.IsolatedPdfEngine
import com.simplecraft.pdfcraft.reader.RenderRegion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class EditEntry(val label: String) {
    ANNOTATE("Annotate PDF"), FORMS("Fill PDF forms"), SIGN("Signature Studio"), INSPECT("Inspect signatures"),
}

private data class EditorSource(val fingerprint: Fingerprint, val report: StructuralReport)
private val editColors = listOf("Navy" to 0x162c57, "Yellow" to 0xf5c842, "Red" to 0xaf2037, "Green" to 0x127243)

@Composable
internal fun PdfEditingScreen(entry: EditEntry, initialUri: Uri?, initialPage: Int, onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val transaction = remember(context) { StructuralTransaction(context) }
    val scope = rememberCoroutineScope()
    var uri by remember { mutableStateOf(initialUri) }
    val input = remember(uri) {
        uri?.takeIf { it.scheme == "content" }?.let { chosen ->
            StructuralInput.granted(context, chosen) {
                chosen.authority == context.packageName + ".documents" ||
                    context.checkUriPermission(chosen, android.os.Process.myPid(), android.os.Process.myUid(),
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }
        }
    }
    var source by remember(uri) { mutableStateOf<EditorSource?>(null) }
    var page by remember(uri) { mutableIntStateOf(if (uri == initialUri) initialPage else 0) }
    var preview by remember(uri, page) { mutableStateOf<Bitmap?>(null) }
    var edits by remember(uri) { mutableStateOf(emptyList<PdfEdit>()) }
    var undo by remember(uri) { mutableStateOf(emptyList<List<PdfEdit>>()) }
    var redo by remember(uri) { mutableStateOf(emptyList<List<PdfEdit>>()) }
    var selected by remember(uri, page) { mutableIntStateOf(-1) }
    var kind by remember { mutableStateOf(if (entry == EditEntry.SIGN) EditKind.DRAWN_SIGNATURE else EditKind.HIGHLIGHT) }
    var tab by remember { mutableStateOf(entry) }
    var color by remember { mutableIntStateOf(if (entry == EditEntry.SIGN) 0 else 1) }
    var weight by remember { mutableIntStateOf(2) }
    var text by remember { mutableStateOf("") }
    var message by remember(uri) { mutableStateOf<String?>(null) }
    var loading by remember(uri) { mutableStateOf(input != null) }
    var choosingKind by remember { mutableStateOf(false) }
    var exit by remember { mutableStateOf<(() -> Unit)?>(null) }
    var fields by remember(uri, page) { mutableStateOf<List<EditField>?>(null) }
    var signatures by remember(uri) { mutableStateOf<List<EditField>>(emptyList()) }
    var showFields by remember(uri, page) { mutableStateOf(false) }
    var editingField by remember(uri, page) { mutableStateOf<EditField?>(null) }
    var value by remember(uri, page) { mutableStateOf("") }
    var outputName by remember(uri) { mutableStateOf("Edited PDF") }
    var job by remember { mutableStateOf<Job?>(null) }
    val report = source?.report
    val blocked = report == null || report.features and (SIGNATURE or ENCRYPTED) != 0

    fun leave(action: () -> Unit) { if (job != null || edits.isNotEmpty()) exit = action else action() }
    BackHandler { leave(onClose) }

    fun change(next: List<PdfEdit>) {
        try { if (next.isNotEmpty()) editWire(next) }
        catch (error: StructuralException) { message = problem(error.error); return }
        undo = (undo + listOf(edits)).takeLast(24)
        edits = next
        redo = emptyList()
        message = null
    }

    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) uri = it }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val original = input ?: return@rememberLauncherForActivityResult
        val expected = source?.fingerprint ?: return@rememberLauncherForActivityResult
        if (tree == null || blocked || edits.isEmpty() || job != null) return@rememberLauncherForActivityResult
        val name = outputName.trim().removeSuffix(".pdf") + ".pdf"
        val changes = edits
        job = scope.launch {
            try {
                transaction.execute(listOf(original.expecting(expected)), Operation.Edit(changes), listOf(name),
                    byteArrayOf(), TreeDestination(context, tree))
                message = "Verified PDF copy saved. Reopen the copy to see the saved changes."
                edits = emptyList()
                undo = emptyList()
                redo = emptyList()
                selected = -1
            } catch (cancelled: CancellationException) { message = "Save cancelled."; throw cancelled }
            catch (failure: StructuralException) { message = problem(failure.error) }
            finally { job = null }
        }
    }

    LaunchedEffect(input) {
        val current = input ?: return@LaunchedEffect
        loading = true
        try {
            val (hash, summary) = transaction.snapshot(current)
            page = page.coerceIn(0, summary.pages - 1)
            source = EditorSource(hash, summary)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: StructuralException) { message = problem(failure.error) }
        catch (_: Exception) { message = "The PDF could not be inspected." }
        finally { loading = false }
    }
    LaunchedEffect(source, page, tab) {
        val current = input ?: return@LaunchedEffect
        val expected = source ?: return@LaunchedEffect
        if (expected.report.features and ENCRYPTED != 0) return@LaunchedEffect
        loading = true
        try {
            if (tab == EditEntry.INSPECT) {
                signatures = transaction.editingFields(current, -1, expected.fingerprint)
                return@LaunchedEffect
            }
            if (tab == EditEntry.FORMS) fields = transaction.editingFields(current, page, expected.fingerprint)
            if (preview == null) transaction.acquire(current).use { lease ->
                if (withContext(Dispatchers.IO) { fingerprint(lease.descriptor, MAX_BYTES) } != expected.fingerprint)
                    fail(StructuralError.SOURCE_CHANGED)
                val doc = IsolatedPdfEngine(context).open(lease, null)
                try { preview = doc.render(page, RenderRegion.fit(doc.geometry(page), 960, 960)) }
                finally { withContext(NonCancellable) { doc.close() } }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: StructuralException) { message = problem(failure.error) }
        catch (_: Exception) { message = "The page could not be previewed." }
        finally { loading = false }
    }
    val visible = remember(edits, page) { edits.withIndex().filter { it.value.page == page && it.value.kind != EditKind.FIELD } }
    val needsText = kind in listOf(EditKind.NOTE, EditKind.TEXT, EditKind.STAMP)
    val busy = job != null

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { leave(onClose) }) { Text("Back") }
            TextButton(enabled = !busy, onClick = { leave { choose.launch(arrayOf("application/pdf")) } }) {
                Text(if (uri == null) "Choose PDF" else "Change PDF")
            }
            if (busy) TextButton(onClick = { job?.cancel() }) { Text("Cancel save") }
        }
        if (loading || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let { com.simplecraft.pdfcraft.ui.components.WorkflowNote(it) }
        if (report != null) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                EditEntry.entries.forEach { target ->
                    FilterChip(tab == target, {
                        tab = target
                        if (target == EditEntry.SIGN) { kind = EditKind.DRAWN_SIGNATURE; color = 0 }
                        if (target == EditEntry.ANNOTATE) { kind = EditKind.HIGHLIGHT; color = 1 }
                    }, label = { Text(target.label) }, enabled = !busy)
                }
            }
            if (report.features and SIGNATURE != 0) Text("Signature fields or document permission restrictions detected. Editing is locked.")
            if (report.features and ENCRYPTED != 0) Text("Encrypted PDFs are unavailable for editing.")
            if (tab == EditEntry.INSPECT) {
                if (report.features and SIGNATURE == 0) Text("No signature fields or document permission restrictions detected.")
                Text("Cryptographic integrity, signer identity and certificate trust are unverified.")
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    signatures.forEach { field ->
                        Text(field.name.ifBlank { "Signature field" }, style = MaterialTheme.typography.titleSmall)
                        Text(field.value)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = page > 0 && !busy, onClick = { page-- }) { Text("Previous") }
                    Text("Page " + (page + 1) + " of " + report.pages)
                    TextButton(enabled = page + 1 < report.pages && !busy, onClick = { page++ }) { Text("Next") }
                }
                if (tab == EditEntry.FORMS) {
                    TextButton(enabled = fields != null && !busy, onClick = { showFields = true }) {
                        Text("Page form fields (" + (fields?.size ?: 0) + ")")
                    }
                } else {
                    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        Box {
                            TextButton(enabled = !blocked && !busy, onClick = { choosingKind = true }) {
                                Text(if (tab == EditEntry.SIGN && kind == EditKind.STAMP) "Type signature" else kind.label)
                            }
                            DropdownMenu(choosingKind, { choosingKind = false }) {
                                val items = if (tab == EditEntry.SIGN) listOf(EditKind.DRAWN_SIGNATURE, EditKind.STAMP)
                                else EditKind.entries.filterNot { it in listOf(EditKind.FIELD, EditKind.DRAWN_SIGNATURE) }
                                items.forEach { item ->
                                    DropdownMenuItem(text = { Text(if (tab == EditEntry.SIGN && item == EditKind.STAMP) "Type signature" else item.label) },
                                        onClick = { kind = item; choosingKind = false })
                                }
                            }
                        }
                        TextButton(enabled = !blocked && !busy, onClick = { color = (color + 1) % editColors.size }) { Text(editColors[color].first) }
                        TextButton(enabled = !blocked && !busy, onClick = { weight = weight % 6 + 1 }) { Text("Stroke " + weight + " pt") }
                        TextButton(enabled = visible.isNotEmpty() && !busy, onClick = {
                            selected = visible[(visible.indexOfFirst { it.index == selected } + 1) % visible.size].index
                        }) { Text("Select mark") }
                        if (selected in edits.indices) {
                            TextButton(enabled = !busy, onClick = { change(edits.filterIndexed { i, _ -> i != selected }); selected = -1 }) { Text("Remove") }
                            TextButton(enabled = !busy, onClick = {
                                change(edits.mapIndexed { i, mark -> if (i == selected) mark.copy(color = editColors[color].second, width = weight) else mark })
                            }) { Text("Apply style") }
                        }
                    }
                    if (needsText) OutlinedTextField(text, { if (it.length <= 120) text = it },
                        label = { Text(if (tab == EditEntry.SIGN) "Typed visual signature or initials" else "Annotation text") },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    val bitmap = preview
                    if (bitmap != null) {
                        val aspect = bitmap.width.toFloat() / bitmap.height
                        val width = minOf(maxWidth, maxHeight * aspect)
                        EditPreview(bitmap, visible, selected, !blocked && !busy && tab != EditEntry.FORMS, kind,
                            editColors[color].second, Modifier.width(width).height(width / aspect)) { points ->
                            if (needsText && text.isBlank()) message = "Enter annotation text first."
                            else if (kind in listOf(EditKind.TEXT, EditKind.STAMP) && text.any { it !in ' '..'~' })
                                message = "Use printable Latin keyboard characters for visible text."
                            else change(edits + PdfEdit(kind, page, points, editColors[color].second, weight, text = if (needsText) text else ""))
                        }
                    }
                }
                if (!blocked) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = undo.isNotEmpty() && !busy, onClick = {
                            redo = redo + listOf(edits); edits = undo.last(); undo = undo.dropLast(1); selected = -1
                        }) { Text("Undo") }
                        TextButton(enabled = redo.isNotEmpty() && !busy, onClick = {
                            undo = undo + listOf(edits); edits = redo.last(); redo = redo.dropLast(1); selected = -1
                        }) { Text("Redo") }
                        Text(edits.size.toString() + " pending", Modifier.weight(1f))
                    }
                    OutlinedTextField(outputName, { if (it.length <= 76) outputName = it }, label = { Text("Copy name") },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
                    Button(enabled = edits.isNotEmpty() && outputName.isNotBlank() && !busy, onClick = { folder.launch(null) }) {
                        Text(if (busy) "Saving…" else "Save PDF copy")
                    }
                }
            }
        }
    }

    exit?.let { action ->
        HerbDialog(onDismissRequest = { exit = null }, title = { Text("Discard pending edits?") },
            confirmButton = { TextButton(onClick = { job?.cancel(); exit = null; action() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { exit = null }) { Text("Keep editing") } })
    }
    if (showFields) HerbDialog(onDismissRequest = { showFields = false }, title = { Text("Page form fields") },
        text = {
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                if (fields.isNullOrEmpty()) Text("No supported AcroForm widgets were found on this page.")
                fields.orEmpty().forEach { field ->
                    val pending = edits.findLast { it.kind == EditKind.FIELD && it.page == page && it.field == field.index }
                    val shown = pending?.text ?: field.value
                    TextButton(enabled = field.kind != 0 && !blocked, onClick = { editingField = field; value = shown; showFields = false }) {
                        Text(field.name.ifBlank { "Field " + (field.index + 1) } + " · " +
                            if (field.kind == 0) "Read only" else shown.ifBlank { "Empty" })
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { showFields = false }) { Text("Close") } })
    editingField?.let { field ->
        HerbDialog(onDismissRequest = { editingField = null }, title = { Text(field.name.ifBlank { "Form value" }) },
            text = {
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                    if (field.kind == 1) OutlinedTextField(value, { if (it.length <= 120) value = it }, label = { Text("Value") }, singleLine = true)
                    else field.options.forEach { option -> FilterChip(option == value, { value = option }, label = { Text(option.removePrefix("/")) }) }
                }
            }, confirmButton = {
                TextButton(enabled = (field.kind == 1 && value.all { it in ' '..'~' }) || (field.kind == 2 && value in field.options),
                    onClick = {
                        change(edits.filterNot { it.kind == EditKind.FIELD && it.page == page && it.field == field.index } +
                            PdfEdit(EditKind.FIELD, page, field = field.index, text = value))
                        editingField = null
                    }) { Text("Apply") }
            })
    }
}

@Composable
private fun EditPreview(image: Bitmap, edits: List<IndexedValue<PdfEdit>>, selected: Int, enabled: Boolean,
    kind: EditKind, rgb: Int, modifier: Modifier, onDraw: (List<EditPoint>) -> Unit) {
    val latestDraw by rememberUpdatedState(onDraw)
    val stroke = remember(image, kind) { mutableStateListOf<EditPoint>() }
    val freehand = kind in listOf(EditKind.INK, EditKind.DRAWN_SIGNATURE)
    val bitmap = remember(image) { image.asImageBitmap() }
    Box(modifier) {
        Image(bitmap, "PDF page preview", Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize().pointerInput(enabled, image, kind) {
            if (!enabled) return@pointerInput
            fun point(offset: Offset) = EditPoint(
                (offset.x * EDIT_GRID / size.width).toInt().coerceIn(0, EDIT_GRID),
                (offset.y * EDIT_GRID / size.height).toInt().coerceIn(0, EDIT_GRID))
            detectDragGestures(onDragStart = { stroke.clear(); stroke.add(point(it)) }, onDragCancel = { stroke.clear() },
                onDragEnd = {
                    if (stroke.size >= 2) latestDraw(if (freehand) stroke.toList() else listOf(stroke.first(), stroke.last()))
                    stroke.clear()
                }) { event, _ ->
                event.consume()
                val mark = point(event.position)
                if (stroke.lastOrNull() != mark) {
                    if (stroke.size == 1024) stroke[1023] = mark else stroke.add(mark)
                }
            }
        }) {
            fun xy(point: EditPoint) = Offset(point.x * size.width / EDIT_GRID, point.y * size.height / EDIT_GRID)
            val marks = edits + if (stroke.size >= 2) listOf(IndexedValue(-2,
                PdfEdit(kind, 0, if (freehand) stroke.toList() else listOf(stroke.first(), stroke.last()), rgb))) else emptyList()
            for ((index, edit) in marks) {
                val points = edit.points.map(::xy)
                val ink = Color(0xff000000.toInt() or edit.color)
                val thickness = if (index == selected) 4.dp.toPx() else edit.width.dp.toPx()
                val left = points.minOf { it.x }
                val top = points.minOf { it.y }
                val right = points.maxOf { it.x }
                val bottom = points.maxOf { it.y }
                val origin = Offset(left, top)
                val box = Size(right - left, bottom - top)
                when (edit.kind) {
                    EditKind.HIGHLIGHT -> drawRect(ink.copy(alpha = .34f), origin, box)
                    EditKind.UNDERLINE, EditKind.SQUIGGLY -> drawLine(ink, Offset(left, bottom), Offset(right, bottom), thickness)
                    EditKind.STRIKE -> drawLine(ink, Offset(left, (top + bottom) / 2), Offset(right, (top + bottom) / 2), thickness)
                    EditKind.INK, EditKind.DRAWN_SIGNATURE, EditKind.ARROW -> points.zipWithNext().forEach { (a, b) -> drawLine(ink, a, b, thickness) }
                    EditKind.ELLIPSE -> drawOval(ink, origin, box, style = Stroke(thickness))
                    EditKind.NOTE -> drawRect(ink, origin, box)
                    else -> drawRect(ink, origin, box, style = Stroke(thickness))
                }
            }
        }
    }
}
