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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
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
        val bitmap: Bitmap? = null,
        val pageFailure: PdfFailure? = null,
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
    private data class Target(val id: String, val revision: Long)
    private val target = MutableStateFlow<Target?>(null)
    private val foreground = MutableStateFlow(false)
    private val viewport = MutableStateFlow(Viewport(0))
    private val _state = MutableStateFlow<ReaderState>(ReaderState.Closed)
    val state = _state.asStateFlow()
    private var revision = 0L
    private val cacheBudget = memoryBudget(context)
    private var cacheLimit = cacheBudget
    private var currentCache: SessionCache? = null
    private var passwordPrompt: CompletableDeferred<String>? = null

    init {
        scope.launch {
            combine(target, foreground) { selected, active -> selected.takeIf { active } }
                .collectLatest { selected ->
                    if (selected == null) _state.value = ReaderState.Closed else runSession(selected)
                }
        }
    }

    fun foreground(active: Boolean) {
        foreground.value = active
        if (!active) {
            passwordPrompt?.cancel()
            currentCache?.trim()
            _state.value = ReaderState.Closed
        }
    }

    fun show(id: String, page: Int) {
        if (target.value?.id == id) return
        passwordPrompt?.cancel()
        viewport.value = Viewport(page.coerceAtLeast(0), generation = viewport.value.generation + 1)
        _state.value = ReaderState.Opening()
        target.value = Target(id, ++revision)
    }

    fun hide() {
        if (target.value == null) return
        target.value = null
        passwordPrompt?.cancel()
        currentCache?.trim()
        _state.value = ReaderState.Closing
    }

    fun retry() {
        val current = target.value ?: return
        _state.value = ReaderState.Opening(_state.value.name)
        target.value = current.copy(revision = ++revision)
    }

    fun setPage(index: Int) {
        val visible = _state.value as? ReaderState.Ready ?: return
        if (index !in 0 until visible.count) return
        val previous = viewport.value
        viewport.value = previous.copy(page = index, generation = previous.generation + 1)
        _state.value = visible.copy(page = index, bitmap = null, pageFailure = null)
    }

    fun sizeChanged(width: Int, height: Int) {
        if (width < 1 || height < 1) return
        val previous = viewport.value
        val w = width.coerceAtMost(1600)
        val h = height.coerceAtMost(1600)
        if (w != previous.width || h != previous.height) {
            viewport.value = previous.copy(width = w, height = h, generation = previous.generation + 1)
        }
    }

    fun submitPassword(value: String) {
        if (value.isNotEmpty() && value.length <= MAX_PASSWORD_LENGTH) passwordPrompt?.complete(value)
    }

    fun trimMemory() {
        cacheLimit = 0
        currentCache?.trim()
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
            val (record, locations) = repository.readerEntry(selected.id).getOrNull()
                ?: throw PdfException(PdfFailure.SOURCE_UNAVAILABLE)
            name = record.metadata.name
            val (source, location) = prepare(selected, name, locations)
            lease = source
            document = open(selected, name, source)
            val opened = document
            val bounds = viewport.value
            val page = bounds.page.coerceIn(0, opened.pageCount - 1)
            if (page != bounds.page) viewport.value = bounds.copy(page = page)
            if (!isCurrent(selected)) return
            _state.value = ReaderState.Ready(name, page, opened.pageCount, opened.capabilities)
            scope.launch {
                try { repository.recordReaderOpen(selected.id, location) }
                catch (error: CancellationException) { throw error }
                catch (_: Exception) { /* A history write must not prevent reading. */ }
            }
            cache = SessionCache(cacheLimit)
            currentCache = cache
            present(selected, name, source, opened, cache)
        } catch (error: PdfException) {
            if (isCurrent(selected)) _state.value = ReaderState.Failed(name, error.failure)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            if (isCurrent(selected)) _state.value = ReaderState.Failed(name, PdfFailure.WORKER_FAILED)
        } finally {
            passwordPrompt?.cancel()
            passwordPrompt = null
            cache?.trim()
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

    private suspend fun open(selected: Target, name: String, source: PdfSourceLease): PdfDocument<Bitmap> {
        runCatchingPassword { engine.open(source, null) }?.let { return it }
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
        selected: Target, name: String, source: PdfSourceLease, document: PdfDocument<Bitmap>, cache: SessionCache,
    ) = coroutineScope {
        val monitor = launch { document.disconnected.await(); throw PdfException(PdfFailure.WORKER_FAILED) }
        try {
            viewport.collectLatest { frame ->
                val page = frame.page
                if (!frame.measured || page !in 0 until document.pageCount || !isCurrent(selected)) return@collectLatest
                val ready = ReaderState.Ready(name, page, document.pageCount, document.capabilities)
                try {
                    withContext(Dispatchers.IO) { source.checkAccess() }
                    val region = RenderRegion.fit(cache.geometry(document, page), frame.width, frame.height)
                    val request = RenderRequest(RenderKey(selected.revision, page, region),
                        frame.generation, RenderPriority.VISIBLE)
                    val cached = cache[request]
                    if (cached == null) _state.value = ready
                    val bitmap = cached ?: document.render(page, region)
                    if (cached == null) withContext(Dispatchers.IO) { source.checkAccess() }
                    if (viewport.value != frame || !isCurrent(selected)) return@collectLatest
                    if (cached == null) cache.store(request, bitmap)
                    _state.value = ready.copy(bitmap = bitmap)
                    val neighbour = page + 1
                    if (neighbour < document.pageCount && cacheLimit >= region.bytes.toLong() * 2) {
                        delay(250)
                        val near = RenderRegion.fit(cache.geometry(document, neighbour), frame.width, frame.height)
                        val previews = renderPlan(listOf(RenderRequest(RenderKey(selected.revision, neighbour, near),
                            frame.generation, RenderPriority.ADJACENT)), selected.revision, frame.generation)
                        for (preview in previews) {
                            if (viewport.value == frame && isCurrent(selected)) {
                                try {
                                    if (cache[preview] == null) {
                                        val image = document.render(preview.key.page, preview.key.region)
                                        if (viewport.value == frame && isCurrent(selected)) cache.store(preview, image)
                                    }
                                } catch (error: PdfException) {
                                    if (error.failure == PdfFailure.WORKER_FAILED) throw error
                                }
                            }
                        }
                    }
                } catch (error: PdfException) {
                    if (error.failure in listOf(PdfFailure.WORKER_FAILED, PdfFailure.ACCESS_REVOKED,
                            PdfFailure.SOURCE_CHANGED, PdfFailure.SOURCE_UNAVAILABLE)) throw error
                    if (viewport.value == frame && isCurrent(selected)) _state.value = ready.copy(pageFailure = error.failure)
                }
            }
        } finally { monitor.cancel() }
    }

    private class SessionCache(budget: Long) {
        private val pages = RenderCache<RenderKey, Bitmap>(budget * 7 / 8, Bitmap::getAllocationByteCount)
        private val thumbs = RenderCache<RenderKey, Bitmap>(budget / 8, Bitmap::getAllocationByteCount)
        private val sizes = RenderCache<Int, PageGeometry>(32) { 1 }
        private fun cache(request: RenderRequest) = if (request.priority == RenderPriority.THUMBNAIL) thumbs else pages
        operator fun get(request: RenderRequest): Bitmap? = cache(request)[request.key]
        fun store(request: RenderRequest, bitmap: Bitmap) = cache(request).put(request.key, bitmap)
        suspend fun geometry(document: PdfDocument<Bitmap>, page: Int): PageGeometry =
            sizes[page] ?: document.geometry(page).also { sizes.put(page, it) }
        fun trim() {
            pages.resize(0)
            thumbs.resize(0)
            sizes.resize(0)
        }
    }

    private companion object {
        val activeReader = Semaphore(1)
        fun memoryBudget(context: Context): Long {
            val memory = context.getSystemService(ActivityManager::class.java)
            val heap = memory.memoryClass * 1024L * 1024L
            return if (memory.isLowRamDevice) 6L * 1024 * 1024 else (heap / 12).coerceIn(8L shl 20, 24L shl 20)
        }
    }
}
