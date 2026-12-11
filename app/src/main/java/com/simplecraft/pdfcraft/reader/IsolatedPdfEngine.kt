package com.simplecraft.pdfcraft.reader

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.os.Bundle
import android.os.IBinder
import android.os.RemoteException
import android.os.SharedMemory
import android.system.ErrnoException
import android.system.OsConstants
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal class IsolatedPdfEngine(context: Context) : PdfEngine<PdfSourceLease, Bitmap> {
    private val app = context.applicationContext

    override suspend fun open(source: PdfSourceLease, password: String?): PdfDocument<Bitmap> {
        if ((password?.length ?: 0) > MAX_PASSWORD_LENGTH) throw PdfException(PdfFailure.PASSWORD_REJECTED_OR_UNSUPPORTED)
        permits.acquire()
        val connection = PdfConnection(app)
        var transferred = false
        try {
            val worker = connection.connect()
            val info = withContext(Dispatchers.IO) {
                source.checkAccess()
                if (!isReadOnly(source.descriptor)) throw PdfException(PdfFailure.ACCESS_REVOKED)
                checked { worker.openDocument(source.descriptor, password) }
            }
            val count = info.getInt("count")
            if (count !in 1..MAX_PAGE_COUNT) throw PdfException(PdfFailure.WORKER_FAILED)
            val path = PlatformPath.entries.firstOrNull { it.name == info.getString("path") }
                ?: throw PdfException(PdfFailure.WORKER_FAILED)
            return RemotePdf(worker, connection, count, PdfCapabilities(path)).also { transferred = true }
        } finally {
            if (!transferred) {
                connection.close()
                permits.release()
            }
        }
    }

    private class RemotePdf(
        private val worker: IPdfWorker,
        private val connection: PdfConnection,
        override val pageCount: Int,
        override val capabilities: PdfCapabilities,
    ) : PdfDocument<Bitmap> {
        override val disconnected get() = connection.disconnected
        private val serial = Mutex()
        override val textAccess: PdfTextAccess? = if (!capabilities.textInteraction) null else object : PdfTextAccess {
            override suspend fun textChunk(page: Int, offset: Int): PdfTextChunk = operation(page) {
                if (offset !in 0..MAX_PAGE_TEXT) throw PdfException(PdfFailure.INVALID_PAGE)
                checked { worker.textChunk(page, offset) }.readChunk(offset)
            }

            override suspend fun positionedWords(page: Int): List<PdfPositionedWord> = operation(page) {
                checked { worker.positionedWords(page) }.readPositionedWords()
            }

            override suspend fun find(page: Int, query: TextQuery, geometry: PageGeometry): PdfSearchBatch = operation(page) {
                if (query.value.length !in 1..MAX_QUERY) throw PdfException(PdfFailure.TEXT_UNAVAILABLE)
                checked { worker.find(page, query.value, query.matchCase, query.wholeWord) }.readMatches(geometry)
            }

            override suspend fun select(page: Int, start: PdfBoundary, end: PdfBoundary, geometry: PageGeometry): PdfSelection? =
                operation(page) {
                    if (!start.valid(geometry) || !end.valid(geometry)) throw PdfException(PdfFailure.INVALID_PAGE)
                    checked { worker.select(page, start.toWire(), end.toWire()) }.readSelection(geometry)
                }

            override suspend fun links(page: Int, geometry: PageGeometry): List<PdfLink> = operation(page) {
                checked { worker.links(page) }.readLinks(geometry, pageCount)
            }
        }
        private var closed = false

        override suspend fun geometry(page: Int): PageGeometry = operation(page) {
            val result = checked { worker.geometry(page) }
            val size = PageGeometry(result.getInt("width"), result.getInt("height"))
            if (!size.valid) throw PdfException(PdfFailure.INVALID_PAGE)
            size
        }

        override suspend fun render(page: Int, region: RenderRegion): Bitmap = renderWithBackground(page, region, android.graphics.Color.WHITE)

        override suspend fun renderWithBackground(page: Int, region: RenderRegion, background: Int): Bitmap = operation(page) {
            if (!region.valid) throw PdfException(PdfFailure.MEMORY_LIMIT)
            try {
                SharedMemory.create("pdfcraft-pixels", region.bytes).use { memory ->
                    checked {
                        worker.render(page, region.fullWidth, region.fullHeight, region.left, region.top,
                            region.width, region.height, background, memory)
                    }
                    if (!memory.setProtect(OsConstants.PROT_READ)) throw PdfException(PdfFailure.RENDER_FAILED)
                    val pixels = memory.mapReadOnly()
                    try {
                        val bitmap = createBitmap(region.width, region.height, Bitmap.Config.ARGB_8888)
                        try {
                            if (bitmap.byteCount != region.bytes) throw PdfException(PdfFailure.RENDER_FAILED)
                            bitmap.copyPixelsFromBuffer(pixels)
                            bitmap
                        } catch (failure: Throwable) {
                            bitmap.recycle()
                            throw failure
                        }
                    } finally { SharedMemory.unmap(pixels) }
                }
            } catch (_: ErrnoException) {
                throw PdfException(PdfFailure.MEMORY_LIMIT)
            } catch (_: OutOfMemoryError) {
                throw PdfException(PdfFailure.MEMORY_LIMIT)
            }
        }

        private suspend fun <T> operation(page: Int, call: () -> T): T = serial.withLock {
            if (closed || disconnected.isCompleted) throw PdfException(PdfFailure.WORKER_FAILED)
            if (page !in 0 until pageCount) throw PdfException(PdfFailure.INVALID_PAGE)
            withContext(Dispatchers.IO) { call() }
        }

        override suspend fun close() = withContext(NonCancellable) {
            serial.withLock {
                if (closed) return@withLock
                closed = true
                try {
                    if (!disconnected.isCompleted) withContext(Dispatchers.IO) {
                        runCatching { checked { worker.closeDocument() } }
                    }
                } finally {
                    connection.close()
                    permits.release()
                }
            }
        }
    }

    private companion object {
        val permits = Semaphore(1)
    }
}

private class PdfConnection(private val app: Context) : ServiceConnection, AutoCloseable {
    private val ready = CompletableDeferred<IPdfWorker>()
    val disconnected = CompletableDeferred<Unit>()
    private val binding = AtomicBoolean(false)

    suspend fun connect(): IPdfWorker {
        binding.set(true)
        val started = try {
            app.bindIsolatedService(Intent(app, PdfRenderService::class.java),
                Context.BIND_AUTO_CREATE, UUID.randomUUID().toString().replace("-", ""), app.mainExecutor, this)
        } catch (_: RuntimeException) { false }
        if (!started) throw PdfException(PdfFailure.WORKER_FAILED)
        return withTimeoutOrNull(10_000) { ready.await() } ?: throw PdfException(PdfFailure.WORKER_FAILED)
    }

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        ready.complete(IPdfWorker.Stub.asInterface(service))
    }

    override fun onServiceDisconnected(name: ComponentName) = lost()
    override fun onBindingDied(name: ComponentName) = lost()
    override fun onNullBinding(name: ComponentName) = lost()

    private fun lost() {
        disconnected.complete(Unit)
        ready.completeExceptionally(PdfException(PdfFailure.WORKER_FAILED))
    }

    override fun close() {
        if (binding.compareAndSet(true, false)) runCatching { app.unbindService(this) }
        lost()
    }
}

private inline fun checked(call: () -> Bundle): Bundle {
    val result = try { call() } catch (_: RemoteException) { throw PdfException(PdfFailure.WORKER_FAILED) }
    val failure = result.getString("failure") ?: return result
    throw PdfException(PdfFailure.entries.firstOrNull { it.name == failure } ?: PdfFailure.WORKER_FAILED)
}
