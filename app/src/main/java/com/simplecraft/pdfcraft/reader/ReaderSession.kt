package com.simplecraft.pdfcraft.reader

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import com.simplecraft.pdfcraft.documents.DocumentRepository
import com.simplecraft.pdfcraft.documents.Location
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface ReaderState {
    val name: String? get() = null
    data object Closed : ReaderState
    data object Closing : ReaderState
    data class Opening(override val name: String? = null, val copied: Long? = null, val total: Long? = null) : ReaderState
    data class Locked(override val name: String, val retry: Boolean) : ReaderState
    data class Ready(
        override val name: String,
        val page: Int,
        val count: Int,
        val capabilities: PdfCapabilities,
        val pageFailure: PdfFailure? = null,
        val position: ReadingPosition = ReadingPosition(page),
        val revision: Long = 0,
        val requiresPassword: Boolean = false,
    ) : ReaderState
    data class Failed(override val name: String?, val reason: PdfFailure) : ReaderState
}

internal class ReaderSession(
    context: Context,
    private val repository: DocumentRepository,
    private val sources: PdfSources,
    private val scope: CoroutineScope,
    private val engine: PdfEngine<PdfSourceLease, Bitmap> = IsolatedPdfEngine(context),
) {
    private data class Target(val id: String, val revision: Long, val initialPage: Int)
    private val target = MutableStateFlow<Target?>(null)
    private val foreground = MutableStateFlow(false)
    private data class ScheduledViewport(val generation: Long, val demand: ViewportDemand)
    private val viewport = MutableStateFlow<ScheduledViewport?>(null)
    private var viewportGeneration = 0L
    private val _rasters = MutableStateFlow(ReaderRasters())
    val rasters = _rasters.asStateFlow()
    private val preferenceStore = ReaderPreferenceStore(context)
    var preferences = preferenceStore.load()
        private set
    private var checkpoint: ReadingPosition? = null
    private var saveJob: Job? = null
    private var closingCheckpoint: Job? = null
    private val _state = MutableStateFlow<ReaderState>(ReaderState.Closed)
    val state = _state.asStateFlow()
    private var revision = 0L
    val lowRam: Boolean = context.getSystemService(ActivityManager::class.java).isLowRamDevice
    private val cacheBudget = memoryBudget(context)
    private var cacheLimit = cacheBudget
    private var currentCache: SessionCache? = null
    private var passwordPrompt: CompletableDeferred<String>? = null
    private val rasterPriority = MutableStateFlow(false)
    private data class TextOwner(val target: Target, val source: PdfSourceLease, val document: PdfDocument<Bitmap>,
        val cache: SessionCache, val access: PdfTextAccess)
    private var textOwner: TextOwner? = null
    private val pageText = RenderCache<Int, PdfPageText>(480_000) { it.text.length * 2 + 32 }

    init {
        scope.launch { foreground.collect { active -> if (!active) flushPosition() } }
        scope.launch {
            combine(target, foreground) { selected, active -> selected.takeIf { active } }
                .collectLatest { selected ->
                    if (selected != null) runSession(selected) else {
                        viewport.value = null
                        _rasters.value = ReaderRasters()
                        _state.value = ReaderState.Closed
                    }
                }
        }
    }

    fun foreground(active: Boolean) {
        foreground.value = active
    }

    fun show(id: String, page: Int) {
        if (target.value?.id == id) return
        passwordPrompt?.cancel()
        flushPosition()
        checkpoint = null
        viewport.value = null
        _rasters.value = ReaderRasters()
        _state.value = ReaderState.Opening()
        target.value = Target(id, ++revision, page)
    }

    fun hide() {
        if (target.value == null) return
        flushPosition()
        target.value = null
        viewport.value = null
        _rasters.value = ReaderRasters()
        passwordPrompt?.cancel()
        currentCache?.trim()
        _state.value = ReaderState.Closing
    }

    fun retry() {
        val current = target.value ?: return
        viewport.value = null
        _rasters.value = ReaderRasters()
        _state.value = ReaderState.Opening(_state.value.name)
        target.value = current.copy(revision = ++revision)
    }

    fun request(demand: ViewportDemand) {
        val ready = _state.value as? ReaderState.Ready ?: return
        if (demand.page !in 0 until ready.count) return
        val bounded = demand.copy(
            visible = (listOf(demand.page) + demand.visible).distinct().filter { it in 0 until ready.count }.take(4),
            thumbnails = demand.thumbnails.distinct().filter { it in 0 until ready.count }.take(6),
            tiles = demand.tiles.asSequence().filter { it.valid }.distinct().take(tileLimit()).toList(),
            previewEdge = demand.previewEdge.coerceIn(320, 1024),
        )
        if (viewport.value?.demand != bounded) viewport.value = ScheduledViewport(++viewportGeneration, bounded)
    }

    fun savePreferences(value: ReaderPreferences) {
        preferences = value
        preferenceStore.save(value)
    }

    fun readingPosition(value: ReadingPosition) {
        val ready = _state.value as? ReaderState.Ready ?: return
        val safe = value.bounded(ready.count)
        if (safe == checkpoint) return
        checkpoint = safe
        val id = target.value?.id ?: return
        saveJob?.cancel()
        saveJob = scope.launch { delay(850); persistPosition(id, safe) }
    }

    private fun flushPosition() {
        saveJob?.cancel()
        val position = checkpoint ?: return
        val id = target.value?.id ?: return
        closingCheckpoint = scope.launch { persistPosition(id, position) }
    }

    private suspend fun persistPosition(id: String?, value: ReadingPosition) {
        if (id == null) return
        try { repository.saveReadingPosition(id, value, System.currentTimeMillis()) }
        catch (error: CancellationException) { throw error }
        catch (_: Exception) { /* Reading remains available if history cannot be saved. */ }
    }

    fun submitPassword(value: String) {
        if (value.isNotEmpty() && value.length <= MAX_PASSWORD_LENGTH) passwordPrompt?.complete(value)
    }

    fun trimMemory() {
        cacheLimit = 0
        currentCache?.trim()
        pageText.resize(0)
        _rasters.value = _rasters.value.copy(tiles = emptyMap(), thumbnails = emptyMap())
        viewport.value?.demand?.let { request(it) }
    }

    private fun tileLimit() = if (cacheLimit == 0L) 4 else if (lowRam) 9 else 16

    private suspend fun <T> textOperation(background: Boolean, block: suspend (TextOwner) -> T): T {
        val owner = textOwner ?: throw PdfException(PdfFailure.TEXT_UNAVAILABLE)
        if (background) rasterPriority.first { !it }
        currentCoroutineContext().ensureActive()
        if (textOwner !== owner || !isCurrent(owner.target)) throw kotlinx.coroutines.CancellationException()
        withContext(Dispatchers.IO) { owner.source.checkAccess() }
        val result = block(owner)
        if (textOwner !== owner || !isCurrent(owner.target)) throw kotlinx.coroutines.CancellationException()
        withContext(Dispatchers.IO) { owner.source.checkAccess() }
        if (textOwner !== owner || !isCurrent(owner.target)) throw kotlinx.coroutines.CancellationException()
        return result
    }

    suspend fun extractPage(page: Int, background: Boolean = false): PdfPageText = textOperation(background) { owner ->
        pageText[page] ?: run {
            val text = StringBuilder()
            var offset: Int? = 0
            var partial = false
            while (offset != null) {
                currentCoroutineContext().ensureActive()
                if (textOwner !== owner || !isCurrent(owner.target)) throw kotlinx.coroutines.CancellationException()
                if (background) rasterPriority.first { !it }
                val chunk = owner.access.textChunk(page, offset)
                text.append(chunk.text)
                if (text.length > MAX_PAGE_TEXT) throw PdfException(PdfFailure.TEXT_LIMIT)
                partial = partial || chunk.partial
                offset = chunk.next
            }
            PdfPageText(text.toString(), partial).also {
                if (textOwner === owner && isCurrent(owner.target)) pageText.put(page, it)
            }
        }
    }

    suspend fun findOnPage(page: Int, query: TextQuery): PdfSearchBatch = textOperation(true) { owner ->
        owner.access.find(page, query, owner.cache.geometry(owner.document, page))
    }

    suspend fun selectText(page: Int, start: PdfBoundary, end: PdfBoundary): PdfSelection? =
        textOperation(false) { owner ->
            owner.access.select(page, start, end, owner.cache.geometry(owner.document, page))
        }

    suspend fun pageLinks(page: Int): List<PdfLink> = textOperation(false) { owner ->
        owner.access.links(page, owner.cache.geometry(owner.document, page))
    }

    suspend fun pageGeometry(page: Int): PageGeometry = textOperation(false) { owner ->
        owner.cache.geometry(owner.document, page)
    }

    suspend fun bookmarks() = target.value?.id?.let { repository.bookmarks(it) }.orEmpty()

    suspend fun addBookmark(page: Int, label: String): Boolean {
        val id = target.value?.id ?: return false
        val ready = _state.value as? ReaderState.Ready ?: return false
        if (page !in 0 until ready.count) return false
        val position = checkpoint?.takeIf { it.page == page } ?: ReadingPosition(page)
        return repository.addBookmark(id, position, label)
    }

    suspend fun nameBookmark(bookmark: Long, label: String) {
        target.value?.id?.let { repository.nameBookmark(it, bookmark, label) }
    }

    suspend fun deleteBookmarks(ids: Set<Long>) {
        target.value?.id?.let { repository.deleteBookmarks(it, ids) }
    }

    private fun isCurrent(selected: Target): Boolean = foreground.value && target.value == selected

    private suspend fun runSession(selected: Target) {
        var name: String? = null
        var lease: PdfSourceLease? = null
        var document: PdfDocument<Bitmap>? = null
        var cache: SessionCache? = null
        if (!activeReader.tryAcquire()) {
            if (isCurrent(selected)) _state.value = ReaderState.Failed(null, PdfFailure.READER_BUSY)
            return
        }
        try {
            _state.value = ReaderState.Opening()
            closingCheckpoint?.join()
            val (record, locations) = repository.readerEntry(selected.id).getOrNull()
                ?: throw PdfException(PdfFailure.SOURCE_UNAVAILABLE)
            name = record.metadata.name
            val (source, location) = prepare(selected, name, locations)
            lease = source
            var authenticated = false
            document = open(selected, name, source) { authenticated = true }
            val opened = document
            val position = (checkpoint ?: repository.readingPosition(selected.id) ?:
                ReadingPosition(selected.initialPage, mode = preferences.mode, fit = preferences.fit)).bounded(opened.pageCount)
            if (!isCurrent(selected)) return
            val ready = ReaderState.Ready(name, position.page, opened.pageCount, opened.capabilities,
                position = position, revision = selected.revision, requiresPassword = authenticated)
            cache = SessionCache(cacheLimit)
            currentCache = cache
            opened.textAccess?.let { textOwner = TextOwner(selected, source, opened, cache, it) }
            if (cacheLimit > 0) pageText.resize(480_000)
            _state.value = ready
            scope.launch {
                try { repository.recordReaderOpen(selected.id, location) }
                catch (error: CancellationException) { throw error }
                catch (_: Exception) { /* A history write must not prevent reading. */ }
            }
            present(selected, ready, source, opened, cache)
        } catch (error: PdfException) {
            if (isCurrent(selected)) { _rasters.value = ReaderRasters(); _state.value = ReaderState.Failed(name, error.failure) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            if (isCurrent(selected)) { _rasters.value = ReaderRasters(); _state.value = ReaderState.Failed(name, PdfFailure.WORKER_FAILED) }
        } finally {
            passwordPrompt?.cancel()
            passwordPrompt = null
            cache?.trim()
            textOwner = null
            pageText.resize(0)
            currentCache = null
            withContext(NonCancellable) {
                try {
                    try { document?.close() } finally { withContext(Dispatchers.IO) { runCatching { lease?.close() } } }
                } finally { activeReader.release() }
            }
        }
    }

    private suspend fun prepare(
        selected: Target, name: String, locations: List<Location>,
    ): Pair<PdfSourceLease, Location> {
        var last = PdfFailure.SOURCE_UNAVAILABLE
        for (location in locations) {
            var candidate: PdfSourceLease? = null
            var delivered = false
            try {
                val success = withTimeoutOrNull(120_000) {
                    candidate = sources.prepare(location) { count, length ->
                        if (isCurrent(selected)) _state.value = ReaderState.Opening(name, count, length)
                    }
                    true
                }
                val source = candidate
                if (success != true || source == null) throw PdfException(PdfFailure.SOURCE_UNAVAILABLE)
                delivered = true
                return source to location
            } catch (error: PdfException) {
                last = error.failure
            } finally {
                if (!delivered) withContext(NonCancellable + Dispatchers.IO) { runCatching { candidate?.close() } }
            }
        }
        throw PdfException(last)
    }

    private suspend fun open(selected: Target, name: String, source: PdfSourceLease, challenge: () -> Unit): PdfDocument<Bitmap> {
        runCatchingPassword { engine.open(source, null) }?.let { return it }
        challenge()
        var retry = false
        while (isCurrent(selected)) {
            val prompt = CompletableDeferred<String>()
            passwordPrompt = prompt
            _state.value = ReaderState.Locked(name, retry)
            val opened = try {
                val password = prompt.await()
                passwordPrompt = null
                _state.value = ReaderState.Opening(name)
                runCatchingPassword { engine.open(source, password) }
            } finally { passwordPrompt = null }
            if (opened != null) return opened
            delay(350)
            retry = true
        }
        throw CancellationException()
    }

    private suspend fun runCatchingPassword(open: suspend () -> PdfDocument<Bitmap>): PdfDocument<Bitmap>? =
        try {
            open()
        } catch (error: PdfException) {
            if (error.failure == PdfFailure.PASSWORD_REQUIRED_OR_UNSUPPORTED ||
                error.failure == PdfFailure.PASSWORD_REJECTED_OR_UNSUPPORTED
            ) null else throw error
        }

    private suspend fun present(
        selected: Target, ready: ReaderState.Ready, source: PdfSourceLease,
        document: PdfDocument<Bitmap>, cache: SessionCache,
    ) = coroutineScope {
        val monitor = launch { document.disconnected.await(); throw PdfException(PdfFailure.WORKER_FAILED) }
        try {
            viewport.collectLatest { scheduled ->
                if (scheduled == null || !isCurrent(selected)) return@collectLatest
                val frame = scheduled.demand
                val old = _rasters.value
                _rasters.value = old.copy(
                    previews = old.previews.filterKeys { it in frame.visible },
                    tiles = if (old.tilePage == frame.page) old.tiles.filterKeys { it in frame.tiles } else emptyMap(),
                    tilePage = frame.page,
                    thumbnails = old.thumbnails.filterKeys { it in frame.thumbnails },
                )
                withContext(Dispatchers.IO) { source.checkAccess() }

                suspend fun perform(page: Int, edge: Int, priority: ViewportPriority, tile: RenderRegion? = null) {
                    try {
                        val geometry = cache.geometry(document, page)
                        val current = _rasters.value
                        if (current.geometry[page] != geometry) {
                            _rasters.value = current.copy(geometry = (current.geometry + (page to geometry))
                                .entries.toList().takeLast(160).associate { it.toPair() })
                        }
                        val region = tile ?: RenderRegion.fit(geometry, edge, edge)
                        val key = RenderKey(selected.revision, page, region)
                        val pool = cache.pool(priority)
                        val published = when (priority) {
                            ViewportPriority.VISIBLE -> current.previews[page]
                            ViewportPriority.TILE -> current.tiles[region]
                            ViewportPriority.THUMBNAIL -> current.thumbnails[page]
                            ViewportPriority.NEARBY -> current.previews[page]
                        }?.takeIf { it.width == region.width && it.height == region.height }
                        val image = pool[key] ?: published ?: (if (priority == ViewportPriority.VISIBLE) cache.prefetched(key) else null)
                            ?: document.render(page, region)
                        withContext(Dispatchers.IO) { source.checkAccess() }
                        if (viewport.value != scheduled || !isCurrent(selected)) return
                        pool.put(key, image)
                        val raster = _rasters.value
                        _rasters.value = when (priority) {
                            ViewportPriority.VISIBLE -> raster.copy(previews = raster.previews + (page to image))
                            ViewportPriority.TILE -> raster.copy(tiles = raster.tiles + (region to image))
                            ViewportPriority.THUMBNAIL -> raster.copy(thumbnails = raster.thumbnails + (page to image))
                            ViewportPriority.NEARBY -> raster
                        }
                        if (priority == ViewportPriority.VISIBLE && page == frame.page &&
                            (_state.value as? ReaderState.Ready)?.pageFailure != null
                        ) _state.value = ready
                    } catch (error: PdfException) {
                        if (error.failure in terminalFailures) throw error
                        if (priority == ViewportPriority.VISIBLE && page == frame.page && viewport.value == scheduled) {
                            _state.value = ready.copy(page = page, pageFailure = error.failure)
                        }
                    }
                }

                rasterPriority.value = true
                try {
                    for (work in frame.work(document.pageCount, tileLimit(), prefetch = cacheLimit > 0)) {
                        if (viewport.value != scheduled || !isCurrent(selected)) break
                        if (work.priority == ViewportPriority.NEARBY || work.priority == ViewportPriority.THUMBNAIL) {
                            rasterPriority.value = false
                        }
                        if (work.priority == ViewportPriority.NEARBY) delay(100)
                        perform(work.page, work.edge, work.priority, work.tile)
                    }
                } finally {
                    rasterPriority.value = false
                }
            }
        } finally { monitor.cancel() }
    }

    private class SessionCache(budget: Long) {
        private val previews = RenderCache<RenderKey, Bitmap>(budget * 3 / 8, Bitmap::getAllocationByteCount)
        private val tiles = RenderCache<RenderKey, Bitmap>(budget * 3 / 8, Bitmap::getAllocationByteCount)
        private val nearby = RenderCache<RenderKey, Bitmap>(budget / 8, Bitmap::getAllocationByteCount)
        private val thumbnails = RenderCache<RenderKey, Bitmap>(budget / 8, Bitmap::getAllocationByteCount)
        private val sizes = RenderCache<Int, PageGeometry>(160) { 1 }
        fun pool(priority: ViewportPriority) = when (priority) {
            ViewportPriority.VISIBLE -> previews
            ViewportPriority.TILE -> tiles
            ViewportPriority.NEARBY -> nearby
            ViewportPriority.THUMBNAIL -> thumbnails
        }
        fun prefetched(key: RenderKey): Bitmap? = nearby[key]
        suspend fun geometry(document: PdfDocument<Bitmap>, page: Int): PageGeometry =
            sizes[page] ?: document.geometry(page).also { sizes.put(page, it) }
        fun trim() {
            previews.resize(0)
            tiles.resize(0)
            nearby.resize(0)
            thumbnails.resize(0)
            sizes.resize(0)
        }
    }

    private companion object {
        val terminalFailures = setOf(PdfFailure.WORKER_FAILED, PdfFailure.ACCESS_REVOKED,
            PdfFailure.SOURCE_CHANGED, PdfFailure.SOURCE_UNAVAILABLE)
        val activeReader = Semaphore(1)
        fun memoryBudget(context: Context): Long {
            val memory = context.getSystemService(ActivityManager::class.java)
            val heap = memory.memoryClass * 1024L * 1024L
            return if (memory.isLowRamDevice) 6L * 1024 * 1024 else (heap / 12).coerceIn(8L shl 20, 24L shl 20)
        }
    }
}
