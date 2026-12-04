package com.simplecraft.pdfcraft.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.simplecraft.pdfcraft.R
import com.simplecraft.pdfcraft.ui.theme.LocalReducedMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun ReaderHeader(name: String, close: () -> Unit, progress: Float? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(end = 4.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically) {
            ReaderIcon(R.drawable.ic_shell_back, "Close reader", close)
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            actions()
        }
        if (progress == null) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        else {
            Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(MaterialTheme.colorScheme.primary))
            }
        }
    }
}

@Composable
private fun ReaderIcon(icon: Int, label: String, onClick: () -> Unit, enabled: Boolean = true) {
    IconButton(onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(painterResource(icon), label, Modifier.size(20.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PremiumReader(
    ready: ReaderState.Ready, session: ReaderSession, onClose: () -> Unit, onDetails: () -> Unit,
    onShare: () -> Unit, onChoose: () -> Unit,
) {
    val raster by session.rasters.collectAsState()
    val scope = rememberCoroutineScope()
    val reducedMotion = LocalReducedMotion.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var preferences by remember { mutableStateOf(session.preferences.copy(mode = ready.position.mode, fit = ready.position.fit)) }
    var current by rememberSaveable(ready.revision) { mutableIntStateOf(ready.position.page) }
    var direction by remember { mutableIntStateOf(1) }
    var chrome by rememberSaveable { mutableStateOf(true) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var thumbnails by rememberSaveable { mutableStateOf(false) }
    var thumbnailPages by remember { mutableStateOf(emptyList<Int>()) }
    var menu by remember { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var jumping by rememberSaveable { mutableStateOf(false) }
    var zoom by remember { mutableStateOf(ReaderZoom()) }
    var lastLayout by rememberSaveable { mutableStateOf("") }
    var animation by remember { mutableStateOf<Job?>(null) }
    val list = rememberLazyListState(current)
    val pager = rememberPagerState(initialPage = current) { ready.count }

    fun update(value: ReaderPreferences) {
        preferences = value
        session.savePreferences(value)
        session.readingPosition(ReadingPosition(current, mode = value.mode, fit = value.fit))
    }
    fun move(page: Int) {
        if (page !in 0 until ready.count) return
        direction = if (page < current) -1 else 1
        animation?.cancel()
        zoom = ReaderZoom()
        current = page
        session.readingPosition(ReadingPosition(page, mode = preferences.mode, fit = preferences.fit))
        scope.launch {
            when (preferences.mode) {
                ReadingMode.VERTICAL -> list.scrollToItem(page)
                ReadingMode.HORIZONTAL -> pager.scrollToPage(page)
                ReadingMode.SINGLE -> Unit
            }
        }
    }

    val readerBack = fullscreen || !chrome || thumbnails || zoom.scale > 1f
    BackHandler(enabled = readerBack && !settings && !jumping) {
        when {
            thumbnails -> thumbnails = false
            fullscreen || !chrome -> { fullscreen = false; chrome = true }
            else -> { animation?.cancel(); zoom = ReaderZoom() }
        }
    }

    val canvas = when (preferences.canvas) {
        ReaderCanvas.SYSTEM -> MaterialTheme.colorScheme.surfaceContainer
        ReaderCanvas.DARK -> Color(0xff18191b)
        ReaderCanvas.BLACK -> Color.Black
    }
    val filter = remember(preferences.tone) { if (preferences.tone == PageTone.NIGHT) nightFilter else null }

    BoxWithConstraints(Modifier.fillMaxSize().background(canvas)) {
        val wide = maxWidth >= 720.dp
        ReaderWindow(preferences, fullscreen && !chrome, LocalConfiguration.current.smallestScreenWidthDp >= 600)
        Column(Modifier.fillMaxSize().focusable().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val step = when (event.key) {
                Key.PageUp -> -1
                Key.PageDown -> 1
                Key.DirectionLeft -> if (rtl) 1 else -1
                Key.DirectionRight -> if (rtl) -1 else 1
                else -> 0
            }
            if (step == 0) false else { move(current + step); true }
        }) {
            if (chrome) ReaderHeader(ready.name, onClose, (current + 1f) / ready.count) {
                TextButton(onClick = { jumping = true }, modifier = Modifier.semantics {
                    contentDescription = "Page ${current + 1} of ${ready.count}, go to page"
                }) { Text("${current + 1} / ${ready.count}", maxLines = 1) }
                ReaderIcon(R.drawable.ic_shell_grid, "Page thumbnails", { thumbnails = !thumbnails })
                Box {
                    ReaderIcon(R.drawable.ic_reader_more, "Reader options", { menu = true })
                    DropdownMenu(menu, { menu = false }) {
                        ReadingMode.entries.forEach { mode ->
                            DropdownMenuItem(text = { Text(mode.label) },
                                trailingIcon = if (preferences.mode == mode) ({ Text("On") }) else null,
                                onClick = { update(preferences.copy(mode = mode)); move(current); menu = false })
                        }
                        HorizontalDivider()
                        PageFit.entries.forEach { fit ->
                            DropdownMenuItem(text = { Text(fit.label) },
                                trailingIcon = if (preferences.fit == fit) ({ Text("On") }) else null,
                                onClick = { update(preferences.copy(fit = fit)); zoom = ReaderZoom(); menu = false })
                        }
                        DropdownMenuItem(text = { Text("Reset zoom") }, enabled = zoom != ReaderZoom(),
                            onClick = { animation?.cancel(); zoom = ReaderZoom(); menu = false })
                        DropdownMenuItem(text = { Text("Fullscreen") }, onClick = { fullscreen = true; chrome = false; menu = false })
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text("Document details") }, onClick = { menu = false; onDetails() })
                        DropdownMenuItem(text = { Text("Share original PDF") }, onClick = { menu = false; onShare() })
                        DropdownMenuItem(text = { Text("Reader preferences") }, onClick = { menu = false; settings = true })
                    }
                }
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (wide && thumbnails && chrome) {
                    ThumbnailList(ready.count, current, raster, filter, { thumbnailPages = it },
                        { move(it); thumbnails = false }, Modifier.width(166.dp).fillMaxHeight()
                            .background(MaterialTheme.colorScheme.surface))
                    VerticalDivider()
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                    val density = LocalDensity.current
                    val screen = with(density) { DisplaySize(maxWidth.toPx().coerceAtLeast(1f), maxHeight.toPx().coerceAtLeast(1f)) }
                    val baseWidth = with(density) { minOf(maxWidth - 16.dp, 820.dp).toPx().coerceAtLeast(1f) }
                    val model = fittedPage(raster.geometry[current], baseWidth, screen.height, preferences.fit)
                    val pageIsScrollable = preferences.mode != ReadingMode.VERTICAL && model.height > screen.height + 1
                    val inspect = zoom.scale > 1.001f || pageIsScrollable
                    val layoutWidthPx = baseWidth.roundToInt()
                    val viewportHeightPx = screen.height.roundToInt()
                    val activePrefs by rememberUpdatedState(preferences)
                    val liveModel by rememberUpdatedState(model)
                    val liveScreen by rememberUpdatedState(screen)
                    val liveReducedMotion by rememberUpdatedState(reducedMotion)
                    val liveInspect by rememberUpdatedState(inspect)
                    val liveWidth by rememberUpdatedState(baseWidth)

                    fun touchAnchor(y: Float): Pair<ReaderZoom, DisplaySize> {
                        if (activePrefs.mode != ReadingMode.VERTICAL || zoom.scale > 1.001f) return zoom to liveModel
                        val items = list.layoutInfo.visibleItemsInfo
                        val hit = items.firstOrNull { y >= it.offset && y < it.offset + it.size }
                            ?: items.firstOrNull { it.index == current } ?: return zoom to liveModel
                        current = hit.index
                        val paper = fittedPage(session.rasters.value.geometry[hit.index],
                            liveWidth, liveScreen.height, activePrefs.fit)
                        return ReaderZoom(y = hit.offset + hit.size / 2f - liveScreen.height / 2f) to paper
                    }

                    LaunchedEffect(screen, model) {
                        zoom = zoom.transform(1f, screen.width / 2, screen.height / 2, 0f, 0f, model, screen)
                    }

                    LaunchedEffect(preferences.mode, preferences.fit) {
                        val layout = preferences.mode.name + preferences.fit.name
                        if (lastLayout == layout) return@LaunchedEffect
                        lastLayout = layout
                        if (preferences.mode == ReadingMode.VERTICAL) {
                            list.scrollToItem(current)
                            if (current == ready.position.page && ready.position.mode == ReadingMode.VERTICAL &&
                                ready.position.fraction > 0 && ready.position.fit == preferences.fit
                            ) {
                                val page = current
                                val height = snapshotFlow {
                                    if (page in raster.geometry) list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == page }?.size
                                    else null
                                }.filterNotNull().first()
                                if (!list.isScrollInProgress && list.firstVisibleItemIndex == page) {
                                    list.scrollToItem(page, (height * ready.position.fraction).roundToInt())
                                }
                            }
                        } else if (preferences.mode == ReadingMode.HORIZONTAL) pager.scrollToPage(current)
                    }

                    LaunchedEffect(preferences.mode, preferences.fit, layoutWidthPx, viewportHeightPx, thumbnails, chrome) {
                        snapshotFlow {
                            val ids = when (preferences.mode) {
                                ReadingMode.VERTICAL -> list.layoutInfo.visibleItemsInfo.map { it.index }
                                ReadingMode.HORIZONTAL -> pager.layoutInfo.visiblePagesInfo.map { it.index }
                                ReadingMode.SINGLE -> listOf(current)
                            }
                            val position = when (preferences.mode) {
                                ReadingMode.VERTICAL -> {
                                    val info = list.layoutInfo
                                    val first = info.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }
                                    val centred = centredPage(info.visibleItemsInfo.map { VisibleItem(it.index, it.offset, it.size) },
                                        info.viewportStartOffset, info.viewportEndOffset)
                                    val fraction = if (first != null && first.size > 0) list.firstVisibleItemScrollOffset.toFloat() / first.size else 0f
                                    (centred ?: current) to ReadingPosition(list.firstVisibleItemIndex, fraction, preferences.mode, preferences.fit)
                                }
                                ReadingMode.HORIZONTAL -> pager.settledPage to ReadingPosition(pager.settledPage, mode = preferences.mode, fit = preferences.fit)
                                ReadingMode.SINGLE -> current to ReadingPosition(current, mode = preferences.mode, fit = preferences.fit)
                            }
                            val active = if (liveInspect) current else position.first
                            val activeModel = fittedPage(raster.geometry[active], baseWidth, screen.height, preferences.fit)
                            val tiles = if (raster.geometry.containsKey(active)) visibleTiles(activeModel, screen, zoom, session.lowRam) else emptyList()
                            val requestedThumbs = if (thumbnails && chrome) thumbnailPages else emptyList()
                            ViewportDemand(active, if (liveInspect) listOf(active) else ids, direction,
                                maxOf(layoutWidthPx, viewportHeightPx).coerceIn(640, 1024), tiles, requestedThumbs) to position.second
                        }.collect { (demand, position) ->
                            if (!liveInspect && demand.page != current) {
                                direction = if (demand.page < current) -1 else 1
                                current = demand.page
                            }
                            session.request(demand.copy(direction = direction))
                            session.readingPosition(position)
                        }
                    }

                    val gestures = Modifier.pointerInput(ready.revision) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            var active = false
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val pressed = event.changes.count { it.pressed }
                                if (pressed > 1 || (pressed > 0 && (zoom.scale > 1.001f ||
                                        (activePrefs.mode != ReadingMode.VERTICAL && liveModel.height > liveScreen.height + 1)))
                                ) {
                                    val focal = event.calculateCentroid(useCurrent = false)
                                    val pan = event.calculatePan()
                                    if (focal != Offset.Unspecified && (pressed > 1 || pan != Offset.Zero)) {
                                        animation?.cancel()
                                        active = true
                                        val (prior, paper) = touchAnchor(focal.y)
                                        zoom = prior.transform(event.calculateZoom(), focal.x, focal.y, pan.x, pan.y, paper, liveScreen)
                                        event.changes.forEach { it.consume() }
                                    }
                                } else if (active) event.changes.forEach { it.consume() }
                            } while (event.changes.any { it.pressed })
                        }
                    }.pointerInput(ready.revision, preferences.doubleTap) {
                        detectTapGestures(onTap = { chrome = !chrome },
                            onDoubleTap = if (!preferences.doubleTap) null else ({ focal ->
                                animation?.cancel()
                                val (from, paper) = touchAnchor(focal.y)
                                val to = if (from.scale > 1.001f) ReaderZoom() else
                                    from.transform(2.5f, focal.x, focal.y, 0f, 0f, paper, liveScreen)
                                if (liveReducedMotion) zoom = to else animation = scope.launch {
                                    Animatable(0f).animateTo(1f, tween(180)) {
                                        zoom = ReaderZoom(from.scale + (to.scale - from.scale) * value,
                                            from.x + (to.x - from.x) * value, from.y + (to.y - from.y) * value)
                                    }
                                }
                            }))
                    }

                    Box(Modifier.fillMaxSize().then(gestures), contentAlignment = Alignment.Center) {
                        val baseView = Modifier.fillMaxSize().then(if (inspect) Modifier.clearAndSetSemantics {} else Modifier)
                        when (preferences.mode) {
                            ReadingMode.VERTICAL -> LazyColumn(baseView, state = list,
                                horizontalAlignment = Alignment.CenterHorizontally, userScrollEnabled = !inspect,
                                contentPadding = PaddingValues(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(ready.count, key = { it }) { index ->
                                    val page = fittedPage(raster.geometry[index], baseWidth, screen.height, preferences.fit)
                                    Paper(raster, index, ready.count, page, ReaderZoom(), filter,
                                        Modifier.size(with(density) { page.width.toDp() }, with(density) { page.height.toDp() }))
                                }
                            }
                            ReadingMode.HORIZONTAL -> HorizontalPager(pager, baseView, userScrollEnabled = !inspect, key = { it }) { index ->
                                val page = fittedPage(raster.geometry[index], baseWidth, screen.height, preferences.fit)
                                Paper(raster, index, ready.count, page, ReaderZoom(), filter, Modifier.fillMaxSize())
                            }
                            ReadingMode.SINGLE -> if (!inspect) Paper(raster, current, ready.count, model, ReaderZoom(), filter, Modifier.fillMaxSize())
                        }
                        if (inspect) {
                            Paper(raster, current, ready.count, model, zoom, filter,
                                Modifier.fillMaxSize().background(canvas), showTiles = true)
                        }
                        if (ready.pageFailure != null && ready.page == current && raster.previews[current] == null) {
                            Surface { ReaderFailure(ready.pageFailure, session::retry, onChoose) }
                        } else if (raster.previews[current] == null) {
                            LinearProgressIndicator(Modifier.align(Alignment.TopCenter).width(64.dp).height(2.dp))
                        }
                    }
                }
            }
            if (chrome && preferences.mode != ReadingMode.VERTICAL) {
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { move(current - 1) }, enabled = current > 0) { Text("Previous") }
                    TextButton(onClick = { jumping = true }) { Text("Go to page") }
                    TextButton(onClick = { move(current + 1) }, enabled = current + 1 < ready.count) { Text("Next") }
                }
            }
        }
        if (!wide && thumbnails && chrome) {
            ModalBottomSheet(onDismissRequest = { thumbnails = false }) {
                Text("Pages", Modifier.padding(start = 20.dp, bottom = 12.dp), style = MaterialTheme.typography.titleMedium)
                ThumbnailList(ready.count, current, raster, filter, { thumbnailPages = it },
                    { move(it); thumbnails = false }, Modifier.fillMaxWidth().heightIn(max = 440.dp))
            }
        }
    }

    if (jumping) PageJump(current, ready.count, { jumping = false }) { move(it); jumping = false }
    if (settings) ReaderSettings(preferences, ready.capabilities, { settings = false }, ::update)
}

@Composable
private fun Paper(
    raster: ReaderRasters, page: Int, total: Int, base: DisplaySize, zoom: ReaderZoom,
    tone: ColorFilter?, modifier: Modifier, showTiles: Boolean = false,
) {
    val preview = raster.previews[page]
    val previewImage = remember(preview) { preview?.asImageBitmap() }
    val detail = remember(raster.tiles, raster.tilePage, page, showTiles) {
        if (showTiles && raster.tilePage == page) raster.tiles.mapValues { (_, bitmap) -> bitmap.asImageBitmap() }
        else emptyMap()
    }
    Canvas(modifier.clipToBounds().semantics { contentDescription = "PDF page ${page + 1} of $total" }) {
        val w = base.width * zoom.scale
        val h = base.height * zoom.scale
        val left = (size.width - w) / 2 + zoom.x
        val top = (size.height - h) / 2 + zoom.y
        drawRect(if (tone == null) Color.White else Color.Black, Offset(left, top), Size(w, h))
        fun layer(bitmap: androidx.compose.ui.graphics.ImageBitmap, x: Float, y: Float, right: Float, bottom: Float) {
            val dx = x.roundToInt()
            val dy = y.roundToInt()
            drawImage(bitmap, dstOffset = IntOffset(dx, dy),
                dstSize = IntSize((right.roundToInt() - dx).coerceAtLeast(1),
                    (bottom.roundToInt() - dy).coerceAtLeast(1)), colorFilter = tone)
        }
        previewImage?.let { layer(it, left, top, left + w, top + h) }
        for ((region, image) in detail) {
            val scaleX = w / region.fullWidth
            val scaleY = h / region.fullHeight
            layer(image, left + region.left * scaleX, top + region.top * scaleY,
                left + (region.left + region.width) * scaleX, top + (region.top + region.height) * scaleY)
        }
    }
}

@Composable
private fun ThumbnailList(
    count: Int, current: Int, raster: ReaderRasters, filter: ColorFilter?,
    requests: (List<Int>) -> Unit, navigate: (Int) -> Unit, modifier: Modifier,
) {
    val list = rememberLazyListState(current)
    val publish by rememberUpdatedState(requests)
    LaunchedEffect(list) { snapshotFlow { list.layoutInfo.visibleItemsInfo.map { it.index } }.collect { publish(it) } }
    DisposableEffect(list) { onDispose { publish(emptyList()) } }
    LazyColumn(modifier, state = list, contentPadding = PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(count, key = { it }) { index ->
            val selectedPage = current == index
            val page = raster.geometry[index]
            val ratio = page?.let { it.widthPoints.toFloat() / it.heightPoints }?.coerceIn(.5f, 2.1f) ?: .77f
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .background(if (selectedPage) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .semantics { selected = selectedPage }
                .clickable(role = Role.Button, onClickLabel = "Go to page ${index + 1}") { navigate(index) }
                .padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Canvas(Modifier.width(48.dp).height((48 / ratio).dp)) {
                    drawRect(if (filter == null) Color.White else Color.Black)
                    raster.thumbnails[index]?.let { drawImage(it.asImageBitmap(), dstSize = IntSize(size.width.roundToInt(),
                        size.height.roundToInt()), colorFilter = filter) }
                }
                Text("Page ${index + 1}", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun PageJump(page: Int, count: Int, dismiss: () -> Unit, navigate: (Int) -> Unit) {
    var input by remember { mutableStateOf((page + 1).toString()) }
    val number = input.toIntOrNull()?.takeIf { it in 1..count }
    fun submit() { if (number != null) navigate(number - 1) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Go to page") }, text = {
        OutlinedTextField(input, { if (it.length <= count.toString().length && it.all(Char::isDigit)) input = it },
            label = { Text("Page number") }, singleLine = true, supportingText = { Text("1–$count") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { submit() }))
    }, confirmButton = { TextButton(onClick = ::submit, enabled = number != null) { Text("Go") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun ReaderSettings(value: ReaderPreferences, capabilities: PdfCapabilities, dismiss: () -> Unit,
    onChange: (ReaderPreferences) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text("Reader preferences") }, text = {
        LazyColumn(Modifier.heightIn(max = 440.dp)) {
            item { PreferenceChoice("Canvas", ReaderCanvas.entries.map { it.label }, value.canvas.ordinal) {
                onChange(value.copy(canvas = ReaderCanvas.entries[it]))
            } }
            item { PreferenceChoice("Page colours", PageTone.entries.map { it.label }, value.tone.ordinal) {
                onChange(value.copy(tone = PageTone.entries[it]))
            } }
            item { PreferenceChoice("Orientation", ReaderOrientation.entries.map { it.label }, value.orientation.ordinal) {
                onChange(value.copy(orientation = ReaderOrientation.entries[it]))
            } }
            item { PreferenceToggle("Double-tap zoom", value.doubleTap) { onChange(value.copy(doubleTap = it)) } }
            item { PreferenceToggle("Keep screen awake", value.awake) { onChange(value.copy(awake = it)) } }
            if (!capabilities.enhancedAppearances) item {
                Text("Some form values or annotations may be absent on this Android version.",
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("Done") } })
}

@Composable
private fun PreferenceChoice(label: String, options: List<String>, selected: Int, change: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(options[selected], style = MaterialTheme.typography.labelMedium)
        }
        DropdownMenu(expanded, { expanded = false }) {
            options.forEachIndexed { index, option ->
                DropdownMenuItem(text = { Text(option) }, onClick = { change(index); expanded = false })
            }
        }
    }
}

@Composable
private fun PreferenceToggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, change, modifier = Modifier.semantics { contentDescription = label })
    }
}

@Composable
private fun ReaderWindow(preferences: ReaderPreferences, immersive: Boolean, wide: Boolean) {
    val activity = LocalContext.current.readerActivity() ?: return
    DisposableEffect(activity, preferences.orientation, wide) {
        val previous = activity.requestedOrientation
        val orientation = if (wide) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else when (preferences.orientation) {
            ReaderOrientation.SYSTEM -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            ReaderOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            ReaderOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        if (orientation != previous) activity.requestedOrientation = orientation
        onDispose { if (!activity.isChangingConfigurations && orientation != previous) activity.requestedOrientation = previous }
    }
    DisposableEffect(activity, preferences.awake) {
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val hadFlag = activity.window.attributes.flags and flag != 0
        if (preferences.awake && !hadFlag) activity.window.addFlags(flag)
        onDispose { if (preferences.awake && !hadFlag) activity.window.clearFlags(flag) }
    }
    DisposableEffect(activity, immersive) {
        val window = activity.window
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        val previous = bars.systemBarsBehavior
        if (immersive) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (immersive) {
                bars.show(WindowInsetsCompat.Type.systemBars())
                bars.systemBarsBehavior = previous
            }
        }
    }
}

private tailrec fun Context.readerActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.readerActivity()
    else -> null
}

private val nightFilter = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    -1f, 0f, 0f, 0f, 255f,
    0f, -1f, 0f, 0f, 255f,
    0f, 0f, -1f, 0f, 255f,
    0f, 0f, 0f, 1f, 0f,
)))
