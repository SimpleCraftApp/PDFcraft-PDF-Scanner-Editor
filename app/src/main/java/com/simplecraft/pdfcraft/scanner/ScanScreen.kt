package com.simplecraft.pdfcraft.scanner

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import com.simplecraft.pdfcraft.ui.theme.press
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.net.toUri
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.simplecraft.pdfcraft.structural.PublicationFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

private enum class ScanSheet { MODES, EDIT, CROP, FILTER, TUNE, SPLIT, PAPER, SAVE, EXPORT, DISCARD, PREVIEW }
private enum class PickFolder { PDF, JPEG, PNG }

@OptIn(ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ScanScreen(jobs: ScanJobs, open: (String) -> Unit, organise: ((String) -> Unit)?,
    compress: ((String) -> Unit)?, convert: ((String) -> Unit)? = null, recognize: ((String) -> Unit)? = null,
    files: () -> Unit) {
    val context = LocalContext.current
    val state by jobs.ui.collectAsState()
    val draft = state.draft
    val busy = state.work != null
    var camera by rememberSaveable { mutableStateOf(false) }
    var automatic by rememberSaveable { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf(ScanMode.DOCUMENT) }
    var current by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var retake by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by rememberSaveable { mutableStateOf<ScanSheet?>(null) }
    var output by rememberSaveable { mutableStateOf(PickFolder.PDF) }
    var pagePaper by rememberSaveable { mutableStateOf(false) }
    val page = draft.pages.find { it.id.toString() == current } ?: draft.pages.firstOrNull()
    val previewCache = remember(jobs) { ScanPreviewCache(jobs) }
    val range = remember(selected, draft.pages) { draft.pages.mapNotNullTo(mutableSetOf()) { it.id.takeIf { id -> id.toString() in selected } } }
    fun afterPick(uris: List<Uri>) {
        if (uris.isEmpty()) return
        camera = false
        jobs.import(uris, mode, retake?.let(UUID::fromString))
        retake = null
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_SCAN_PAGES), ::afterPick)
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), ::afterPick)
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        it?.let { uri -> when (output) {
            PickFolder.PDF -> jobs.exportPdf(uri)
            PickFolder.JPEG -> jobs.exportImages(range, PublicationFormat.JPEG, uri)
            PickFolder.PNG -> jobs.exportImages(range, PublicationFormat.PNG, uri)
        } }
    }
    fun share(uris: List<Uri>, mime: String) {
        if (uris.isEmpty()) return
        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = mime
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.single())
            else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            clipData = ClipData.newRawUri("PDFcraft scan", uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (runCatching { context.startActivity(Intent.createChooser(send, "Share scan")) }.isFailure)
            jobs.notice("No app is available to share this scan.")
    }
    LaunchedEffect(state.shares) {
        if (state.shares.isNotEmpty()) {
            share(state.shares, state.mime)
            jobs.clearShares()
        }
    }
    fun modify(batch: Boolean = false, change: (ScanPage) -> ScanPage) {
        val chosen = page ?: return
        val ids = if (batch) range.ifEmpty { draft.pages.mapTo(mutableSetOf(), ScanPage::id) } else setOf(chosen.id)
        jobs.edit { old -> old.edited(old.pages.map { if (it.id in ids) change(it) else it }) }
    }
    val close = { sheet = null }
    val disabled = busy || state.recoveryDamaged
    val inputTypes = arrayOf("image/jpeg", "image/png", "image/webp", "image/heif", "image/heic")
    LazyColumn(Modifier.fillMaxSize().widthIn(max = 1000.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item("import") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ camera = !camera; if (!camera) retake = null }, enabled = !disabled) {
                    Text(if (camera) "Review scan" else if (draft.pages.isEmpty()) "Open camera" else "Add with camera")
                }
                TextButton({ photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    enabled = !disabled) { Text("Import photos") }
                TextButton({ documents.launch(inputTypes) }, enabled = !disabled) { Text("Browse image files") }
                TextButton({ sheet = ScanSheet.MODES }, enabled = !disabled) { Text(mode.label) }
            }
            Text("${draft.pages.size} scan pages" + if (range.isEmpty()) "" else " · ${range.size} selected")
            if (retake != null) Text("The next capture or import replaces the selected page.")
            if (mode == ScanMode.CARD) Text("Capture the front and back separately. Review their order before saving.")
            if (mode == ScanMode.BOOK) Text("Capture the spread, then use Split book spread to edit each page independently.")
        }
        if (state.work != null || state.message != null || state.exportInterrupted) item("status") {
            state.work?.let { detail ->
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(detail, Modifier.weight(1f))
                    TextButton(jobs::cancel) { Text("Cancel") }
                }
            }
            state.message?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            if (state.exportInterrupted) {
                Text("An interrupted export may remain in the selected folder. Check it before exporting again.")
                TextButton(jobs::acknowledgeExport, enabled = !busy) { Text("Acknowledge export") }
            }
        }
        if (camera && !state.recoveryDamaged) item("camera") {
            CameraPanel(mode, automatic, { automatic = it }, !busy && draft.pages.size < MAX_SCAN_PAGES + if (retake != null) 1 else 0) {
                jobs.capture(it, mode, retake?.let(UUID::fromString))
                if (retake != null) camera = false
                retake = null
            }
        }
        if (!camera && draft.pages.isNotEmpty()) {
            state.result?.let { result ->
                item("result") {
                    Text(result.output.name, style = MaterialTheme.typography.titleMedium)
                    Text("${result.pages} verified pages · ${result.output.bytes} bytes")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton({ result.output.indexId?.let(open) }, enabled = result.output.indexId != null) { Text("Open PDF") }
                        if (organise != null) TextButton({ result.output.indexId?.let(organise) },
                            enabled = result.output.indexId != null) { Text("Organise pages") }
                        if (compress != null) TextButton({ result.output.indexId?.let(compress) },
                            enabled = result.output.indexId != null) { Text("Compress PDF") }
                        if (convert != null) TextButton({ result.output.indexId?.let(convert) },
                            enabled = result.output.indexId != null) { Text("Convert PDF") }
                        if (recognize != null) TextButton({ result.output.indexId?.let(recognize) },
                            enabled = result.output.indexId != null) { Text("Recognise text") }
                        TextButton({ share(listOf(result.output.uri), "application/pdf") }) { Text("Share PDF") }
                        TextButton({ output = PickFolder.PDF; folder.launch(null) }, enabled = !busy) { Text("Export PDF") }
                        TextButton(files) { Text("Show in Files") }
                    }
                }
            }
            item("review") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Button({ sheet = ScanSheet.SAVE }, enabled = !busy) { Text("Save PDF") }
                    TextButton({ pagePaper = false; sheet = ScanSheet.PAPER }, enabled = !busy) { Text("Paper settings") }
                    TextButton({ sheet = ScanSheet.EXPORT }, enabled = !busy) { Text("Export images") }
                    TextButton({ sheet = ScanSheet.PREVIEW }, enabled = !busy) { Text("Preview document") }
                    TextButton({ selected = if (range.isEmpty()) ArrayList(draft.pages.map { it.id.toString() }) else arrayListOf() },
                        enabled = !busy) { Text(if (range.isEmpty()) "Select all" else "Clear selection") }
                }
            }
            itemsIndexed(draft.pages, key = { _, item -> item.id.toString() }) { index, item ->
                val thumbnail = if (!busy) scanThumbnail(item, 220, previewCache).value else null
                val chosen = item.id in range
                ListItem(
                    headlineContent = { Text("Page ${index + 1}") },
                    supportingContent = { Text("${item.mode.label} · ${item.enhancement.label}") },
                    leadingContent = {
                        Box(Modifier.size(72.dp, 85.dp), contentAlignment = Alignment.Center) {
                            if (thumbnail != null) Image(thumbnail.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        }
                    },
                    trailingContent = { Checkbox(chosen, { checked ->
                        val id = item.id.toString()
                        selected = ArrayList(if (checked) selected + id else selected - id)
                    }, enabled = !busy, modifier = Modifier.semantics { contentDescription = "Select page ${index + 1}" }) },
                    modifier = (if (com.simplecraft.pdfcraft.ui.theme.LocalReducedMotion.current) Modifier else Modifier.animateItem()).combinedClickable(enabled = !busy, onClick = {
                        current = item.id.toString(); sheet = ScanSheet.EDIT
                    }, onLongClick = {
                        val id = item.id.toString()
                        selected = ArrayList(if (id in selected) selected - id else selected + id)
                    }),
                )
                if (!busy) Row {
                    TextButton({ moveScanPage(jobs, item.id, -1) }, enabled = index > 0) { Text("Move up") }
                    TextButton({ moveScanPage(jobs, item.id, 1) }, enabled = index < draft.pages.lastIndex) { Text("Move down") }
                }
            }
        }
        if (!camera && (draft.pages.isNotEmpty() || state.recoveryDamaged)) item("discard") {
            TextButton({ sheet = ScanSheet.DISCARD }, enabled = !busy) { Text("Discard scan draft") }
        }
        if (!camera && draft.pages.isEmpty() && !busy && !state.recoveryDamaged) item("empty") {
            Text("Capture or import images. Scan drafts stay on this device until you discard them.")
        }
    }

    when (sheet) {
        ScanSheet.MODES -> ScanOptions("Scanning mode", close, ScanMode.entries.map { item ->
            item.label to { mode = item; close() }
        })
        ScanSheet.EDIT -> if (page != null) {
            val options = buildList {
                add("Crop and adjust corners" to { sheet = ScanSheet.CROP })
                add("Rotate clockwise" to { modify { it.copy(turns = (it.turns + 1) % 4) }; close() })
                add("Enhancement" to { sheet = ScanSheet.FILTER })
                add("Image adjustments" to { sheet = ScanSheet.TUNE })
                add("Page paper settings" to { pagePaper = true; sheet = ScanSheet.PAPER })
                if (page.mode == ScanMode.BOOK && draft.pages.size < MAX_SCAN_PAGES) add("Split book spread" to { sheet = ScanSheet.SPLIT })
                if (draft.pages.size < MAX_SCAN_PAGES) add("Duplicate page" to {
                    jobs.edit { old ->
                        val position = old.pages.indexOfFirst { it.id == page.id }
                        if (position < 0 || old.pages.size >= MAX_SCAN_PAGES) old
                        else old.edited(old.pages.toMutableList().apply { add(position + 1, page.duplicate()) })
                    }; close()
                })
                add("Retake page" to { retake = page.id.toString(); mode = page.mode; camera = true; close() })
                add("Replace with image file" to {
                    retake = page.id.toString(); mode = page.mode; close(); documents.launch(inputTypes)
                })
                add("Delete page" to { jobs.edit { old -> old.edited(old.pages.filterNot { it.id == page.id }) }; close() })
            }
            ScanOptions("Edit scan page", close, options)
        }
        ScanSheet.CROP -> if (page != null) ScanCropDialog(jobs, page, close) { crop, turns ->
            modify { it.copy(crop = crop, turns = turns) }; close()
        }
        ScanSheet.FILTER -> if (page != null) FilterDialog(page.enhancement, range.size, close) { filter, batch ->
            modify(batch) { it.copy(enhancement = filter) }; close()
        }
        ScanSheet.TUNE -> if (page != null) TuningDialog(page.tuning, range.size, close) { tune, batch ->
            modify(batch) { it.copy(tuning = tune) }; close()
        }
        ScanSheet.SPLIT -> if (page != null) BookDialog(jobs, page, close) { left, right ->
            jobs.edit { old ->
                val position = old.pages.indexOfFirst { it.id == page.id }
                if (position < 0 || old.pages.size >= MAX_SCAN_PAGES) old
                else old.edited(old.pages.toMutableList().apply {
                    set(position, page.copy(detected = left, crop = left))
                    add(position + 1, page.duplicate().copy(detected = right, crop = right))
                })
            }
            close()
        }
        ScanSheet.PAPER -> PaperDialog(if (pagePaper) page?.placement ?: draft.placement else draft.placement, close,
            reset = if (pagePaper) ({ modify { it.copy(placement = null) }; close() }) else null) { paper ->
            if (pagePaper) modify { it.copy(placement = paper) } else jobs.edit { it.edited().copy(placement = paper) }
            close()
        }
        ScanSheet.SAVE -> ScanSaveDialog(draft.quality, draft.pages.zipWithNext().any { (a, b) ->
            a.mode == ScanMode.CARD && b.mode == ScanMode.CARD
        }, draft.pairCards, close) { name, quality, pair -> jobs.save(name, quality, pair); close() }
        ScanSheet.EXPORT -> ScanOptions(if (range.isEmpty()) "Export all images" else "Export selected images", close, listOf(
            "Share JPEG" to { jobs.exportImages(range, PublicationFormat.JPEG); close() },
            "Share PNG" to { jobs.exportImages(range, PublicationFormat.PNG); close() },
            "Save JPEG to folder" to { output = PickFolder.JPEG; close(); folder.launch(null) },
            "Save PNG to folder" to { output = PickFolder.PNG; close(); folder.launch(null) },
        ))
        ScanSheet.DISCARD -> HerbDialog(onDismissRequest = close, title = { Text("Discard this scan draft?") },
            text = { Text("The draft and its private originals will be removed. Saved PDFs remain in Files.") },
            confirmButton = { TextButton({ jobs.discard(); close() }) { Text("Discard") } },
            dismissButton = { TextButton(close) { Text("Keep draft") } })
        ScanSheet.PREVIEW -> if (page != null) {
            val index = draft.pages.indexOf(page)
            val bitmap by scanThumbnail(page, 760, previewCache)
            ScanDialog("Preview page ${index + 1} of ${draft.pages.size}", close, null) {
                Text("Review the corrected image before PDF placement.")
                if (bitmap != null) Image(bitmap!!.asImageBitmap(), "Processed scan page",
                    Modifier.fillMaxWidth().height(290.dp), contentScale = ContentScale.Fit)
                else Text("Preparing preview…")
                Row {
                    TextButton({ current = draft.pages[index - 1].id.toString() }, enabled = index > 0) { Text("Previous") }
                    TextButton({ current = draft.pages[index + 1].id.toString() },
                        enabled = index < draft.pages.lastIndex) { Text("Next") }
                }
            }
        }
        null -> Unit
    }
}

private fun moveScanPage(jobs: ScanJobs, id: UUID, by: Int) = jobs.edit { old ->
    val from = old.pages.indexOfFirst { it.id == id }
    val to = from + by
    if (from < 0 || to !in old.pages.indices) old
    else old.edited(old.pages.toMutableList().apply { add(to, removeAt(from)) })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CameraPanel(mode: ScanMode, automatic: Boolean, auto: (Boolean) -> Unit, enabled: Boolean,
    capture: (java.io.File) -> Unit) {
    val context = LocalContext.current
    val activity = remember(context) { context.activity() as? ComponentActivity }
    var granted by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        asked = true
        granted = it
    }
    DisposableEffect(activity) {
        val observer = object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                granted = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }
    if (!granted || activity == null) {
        val settings = asked && activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
        Text("Allow camera access to capture pages. Image import is available without it.")
        TextButton({
            if (settings) runCatching {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
            } else permission.launch(Manifest.permission.CAMERA)
        }) { Text(if (settings) "Open app settings" else "Allow camera") }
        return
    }
    var status by remember { mutableStateOf(CameraStatus()) }
    var flash by remember { mutableStateOf(ScanFlash.OFF) }
    val deliver by rememberUpdatedState(capture)
    val texture = remember(context) { TextureView(context) }
    val controller = remember(context, texture) { ScanCamera(context.applicationContext, texture, { status = it }) { deliver(it) } }
    DisposableEffect(activity, controller) {
        activity.lifecycle.addObserver(controller)
        onDispose { activity.lifecycle.removeObserver(controller); controller.close() }
    }
    LaunchedEffect(controller, mode, automatic, enabled) { controller.configure(mode, automatic, enabled) }
    val accent = MaterialTheme.colorScheme.primary
    val frame by rememberUpdatedState(status.frame)
    Box(Modifier.fillMaxWidth().heightIn(min = 225.dp, max = 400.dp).aspectRatio(4f / 3f).background(Color.Black)) {
        AndroidView(factory = { texture }, modifier = Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Live document camera preview" }
            .pointerInput(controller) { detectTapGestures { point ->
                val size = frame ?: return@detectTapGestures
                val rect = fittedRect(this.size.width.toFloat(), this.size.height.toFloat(), size.width, size.height)
                if (rect.contains(point)) controller.focus((point.x - rect.left) / rect.width, (point.y - rect.top) / rect.height)
            } }
            .pointerInput(controller) { detectTransformGestures { _, _, zoom, _ ->
                if (kotlin.math.abs(zoom - 1f) > .008f) controller.adjustZoom(zoom)
            } }) {
            val dimensions = status.frame ?: return@Canvas
            val quad = status.detection?.corners ?: return@Canvas
            val bounds = fittedRect(size.width, size.height, dimensions.width, dimensions.height)
            val points = quad.points.map { Offset(bounds.left + it.x * bounds.width, bounds.top + it.y * bounds.height) }
            points.forEach { drawCircle(accent, 5.dp.toPx(), it) }
            points.forEachIndexed { index, point -> drawLine(accent, point, points[(index + 1) % 4], 3.dp.toPx()) }
        }
    }
    Text(status.issue ?: if (status.busy) "Capturing…" else status.detection?.guidance ?: if (status.ready)
        "Position the document" else "Starting camera…", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        val haptic = com.simplecraft.pdfcraft.ui.theme.feedback()
        Button({
            haptic(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            controller.capture()
        }, enabled = enabled && status.ready && !status.busy, interactionSource = source,
            modifier = Modifier.heightIn(min = 56.dp).press(source)) {
            com.simplecraft.pdfcraft.ui.shell.ShellIcon(com.simplecraft.pdfcraft.R.drawable.ic_shell_scan)
            Spacer(Modifier.width(8.dp))
            Text("Capture page")
        }
        if (mode != ScanMode.PHOTO) FilterChip(automatic, { auto(!automatic) }, label = { Text("Auto capture") })
        if (status.bothLenses) TextButton(controller::switchLens, enabled = !status.busy) { Text("Switch camera") }
        if (status.canFlash) {
            FilterChip(status.torch, { controller.setTorch(!status.torch) }, label = { Text("Torch") })
            if (!status.torch) TextButton({
                flash = ScanFlash.entries[(flash.ordinal + 1) % ScanFlash.entries.size]
                controller.setFlash(flash)
            }) { Text("Flash ${flash.name.lowercase()}") }
        }
        if (status.canZoom) {
            TextButton({ controller.adjustZoom(.85f) }) { Text("Zoom out") }
            TextButton({ controller.adjustZoom(1.18f) }) { Text("Zoom in") }
        }
        if (status.issue != null) TextButton(controller::retry) { Text("Retry camera") }
    }
    status.exposure?.let { range ->
        Text("Camera exposure")
        Slider(status.exposureIndex.toFloat(), { controller.setExposure(it.toInt()) },
            valueRange = range.lower.toFloat()..range.upper.toFloat(),
            modifier = Modifier.semantics { contentDescription = "Camera exposure compensation" })
    }
}

internal fun fittedRect(width: Float, height: Float, imageWidth: Int, imageHeight: Int): Rect {
    val scale = minOf(width / imageWidth, height / imageHeight)
    val w = imageWidth * scale
    val h = imageHeight * scale
    return Rect((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext === this) null else baseContext.activity()
    else -> null
}

private class ScanPreviewCache(private val jobs: ScanJobs) {
    private val access = Mutex()
    private val bitmaps = object : android.util.LruCache<Pair<ScanPage, Int>, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: Pair<ScanPage, Int>, value: Bitmap) = value.allocationByteCount
    }
    suspend fun render(page: ScanPage, edge: Int): Bitmap = access.withLock {
        val key = page to edge
        bitmaps.get(key) ?: withContext(Dispatchers.IO) {
            processScan(jobs.source(page), page, edge)
        }.also { bitmaps.put(key, it) }
    }
}

@Composable
private fun scanThumbnail(page: ScanPage, edge: Int, cache: ScanPreviewCache) = produceState<Bitmap?>(null, page, edge, cache) {
    value = try { cache.render(page, edge) }
    catch (error: CancellationException) { throw error }
    catch (_: Exception) { null }
}
