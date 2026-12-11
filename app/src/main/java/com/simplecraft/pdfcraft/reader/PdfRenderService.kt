package com.simplecraft.pdfcraft.reader

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SharedMemory
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.core.graphics.createBitmap
import java.io.IOException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock

/** Only the reader passes us descriptors. This process has no app UID, provider credentials or permissions. */
class PdfRenderService : Service() {
    private val access = ReentrantLock()
    private val watchdog = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
    private var document: PlatformPdf? = null
    private val textCache = RenderCache<Int, PdfPageText>(640_000) { it.text.length * 2 + 32 }
    private val trimText = AtomicBoolean(false)
    @Volatile private var destroyed = false

    private val binder = object : IPdfWorker.Stub() {
        override fun openDocument(source: ParcelFileDescriptor, password: String?): Bundle {
            var transferred = false
            try {
                return guarded(30, PdfFailure.UNSUPPORTED_OR_DAMAGED) {
                    if (document != null || (password?.length ?: 0) > MAX_PASSWORD_LENGTH) {
                        throw PdfException(PdfFailure.UNSUPPORTED_OR_DAMAGED)
                    }
                    if (!isReadOnly(source)) {
                        throw PdfException(PdfFailure.ACCESS_REVOKED)
                    }
                    val stat = Os.fstat(source.fileDescriptor)
                    if (!OsConstants.S_ISREG(stat.st_mode)) throw PdfException(PdfFailure.SOURCE_UNAVAILABLE)
                    if (stat.st_size !in 1..MAX_SOURCE_BYTES) throw PdfException(PdfFailure.SOURCE_LIMIT)
                    Os.lseek(source.fileDescriptor, 0, OsConstants.SEEK_CUR)
                    val path = currentPlatformPath()
                    val opened = try {
                        openPlatformPdf(path, source, password)
                    } catch (_: SecurityException) {
                        throw PdfException(when {
                            path == PlatformPath.CLASSIC -> PdfFailure.PASSWORD_UNAVAILABLE
                            password == null -> PdfFailure.PASSWORD_REQUIRED_OR_UNSUPPORTED
                            else -> PdfFailure.PASSWORD_REJECTED_OR_UNSUPPORTED
                        })
                    }
                    transferred = true
                    try {
                        val count = opened.pageCount
                        if (count !in 1..MAX_PAGE_COUNT) throw PdfException(PdfFailure.SOURCE_LIMIT)
                        document = opened
                        Bundle().apply {
                            putInt("count", count)
                            putString("path", path.name)
                        }
                    } finally {
                        if (document !== opened) opened.close()
                    }
                }
            } finally {
                if (!transferred) runCatching { source.close() }
            }
        }

        override fun geometry(page: Int): Bundle = guarded(15, PdfFailure.RENDER_FAILED) {
            val geometry = pageOwner(page).geometry(page)
            if (!geometry.valid) throw PdfException(PdfFailure.INVALID_PAGE)
            Bundle().apply {
                putInt("width", geometry.widthPoints)
                putInt("height", geometry.heightPoints)
            }
        }

        override fun render(
            page: Int, fullWidth: Int, fullHeight: Int, left: Int, top: Int,
            width: Int, height: Int, background: Int, output: SharedMemory,
        ): Bundle = output.use { memory ->
            guarded(15, PdfFailure.RENDER_FAILED) {
                val region = RenderRegion(fullWidth, fullHeight, left, top, width, height)
                if (!region.valid || memory.size != region.bytes || Color.alpha(background) != 255)
                    throw PdfException(PdfFailure.RENDER_FAILED)
                val renderer = pageOwner(page)
                val bitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    if (bitmap.byteCount != region.bytes) throw PdfException(PdfFailure.RENDER_FAILED)
                    bitmap.eraseColor(background)
                    renderer.draw(page, bitmap, region)
                    val pixels = memory.mapReadWrite()
                    try { bitmap.copyPixelsToBuffer(pixels) } finally { SharedMemory.unmap(pixels) }
                } finally {
                    bitmap.recycle()
                }
                Bundle()
            }
        }

        override fun closeDocument(): Bundle = guarded(10, PdfFailure.WORKER_FAILED) {
            release()
            Bundle()
        }

        override fun textChunk(page: Int, offset: Int): Bundle = guarded(8, PdfFailure.TEXT_UNAVAILABLE) {
            val owner = pageOwner(page)
            val text = textCache[page] ?: owner.withTextPage(page) { it.text() }.also { textCache.put(page, it) }
            if (offset !in 0..text.text.length ||
                (offset in 1 until text.text.length && text.text[offset].isLowSurrogate() && text.text[offset - 1].isHighSurrogate())
            ) throw PdfException(PdfFailure.INVALID_PAGE)
            val end = unicodeEnd(text.text, offset + TEXT_CHUNK)
            PdfTextChunk(text.text.substring(offset, end), end.takeIf { it < text.text.length }, text.partial).toWire()
        }

        override fun find(page: Int, query: String, matchCase: Boolean, wholeWord: Boolean): Bundle =
            guarded(8, PdfFailure.TEXT_UNAVAILABLE) {
                if (query.length !in 1..MAX_QUERY || query.isBlank() || safeUnicode(query) != query) {
                    throw PdfException(PdfFailure.TEXT_UNAVAILABLE)
                }
                pageOwner(page).withTextPage(page) {
                    val text = textCache[page] ?: it.text().also { value -> textCache.put(page, value) }
                    it.find(text, TextQuery(query, matchCase, wholeWord)).toWire()
                }
            }

        override fun select(page: Int, start: Bundle, end: Bundle): Bundle = guarded(8, PdfFailure.TEXT_UNAVAILABLE) {
            pageOwner(page).withTextPage(page) {
                it.select(checkedBoundary(start, it.geometry), checkedBoundary(end, it.geometry)).toWire()
            }
        }

        override fun links(page: Int): Bundle = guarded(8, PdfFailure.TEXT_UNAVAILABLE) {
            val owner = pageOwner(page)
            owner.withTextPage(page) { it.links(owner.pageCount).linksToWire() }
        }

        override fun positionedWords(page: Int): Bundle = guarded(15, PdfFailure.TEXT_UNAVAILABLE) {
            pageOwner(page).withTextPage(page) { it.positionedWords().positionedWordsToWire(it.geometry) }
        }
    }

    override fun onBind(intent: Intent): IPdfWorker.Stub? = binder.takeIf { Process.isIsolated() }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        trimText.set(true)
        if (access.tryLock()) {
            try { trimTextCache() } finally { access.unlock() }
        }
    }

    override fun onDestroy() {
        destroyed = true
        super.onDestroy()
        // This instance has one owner. Kernel teardown also handles a cancelled or stalled call.
        if (Process.isIsolated()) Process.killProcess(Process.myPid())
        watchdog.shutdown()
    }

    private fun pageOwner(page: Int): PlatformPdf {
        val current = document ?: throw PdfException(PdfFailure.WORKER_FAILED)
        if (page !in 0 until current.pageCount) throw PdfException(PdfFailure.INVALID_PAGE)
        return current
    }

    private fun release() {
        val current = document
        document = null
        textCache.resize(0)
        current?.close()
    }

    private fun trimTextCache() {
        if (trimText.getAndSet(false)) textCache.resize(0)
    }

    private inline fun guarded(seconds: Long, fallback: PdfFailure, block: () -> Bundle): Bundle {
        if (!access.tryLock()) return error(PdfFailure.WORKER_FAILED)
        try {
            if (destroyed) return error(PdfFailure.WORKER_FAILED)
            val finished = AtomicBoolean(false)
            val deadline = watchdog.schedule({
                if (finished.compareAndSet(false, true) && Process.isIsolated()) Process.killProcess(Process.myPid())
            }, seconds, TimeUnit.SECONDS)
            return try {
                block()
            } catch (e: PdfException) {
                error(e.failure)
            } catch (_: OutOfMemoryError) {
                error(PdfFailure.MEMORY_LIMIT)
            } catch (_: IOException) {
                error(fallback)
            } catch (_: ErrnoException) {
                error(fallback)
            } catch (_: RuntimeException) {
                error(fallback)
            } catch (_: LinkageError) {
                error(PdfFailure.WORKER_FAILED)
            } finally {
                finished.set(true)
                deadline.cancel(false)
            }
        } finally {
            trimTextCache()
            access.unlock()
        }
    }

    private fun error(failure: PdfFailure) = Bundle().apply { putString("failure", failure.name) }
}
