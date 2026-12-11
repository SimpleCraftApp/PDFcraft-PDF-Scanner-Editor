package com.simplecraft.pdfcraft.structural

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.os.Process
import com.simplecraft.pdfcraft.reader.isReadOnly
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.security.MessageDigest
import java.nio.ByteBuffer

class StructuralService : Service() {
    private val active = AtomicBoolean()
    private val watchdog = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }

    private val worker = object : IStructuralWorker.Stub() {
        override fun run(sources: Array<out ParcelFileDescriptor>?, output: ParcelFileDescriptor?,
            mode: Int, mapping: IntArray?, angle: Int, password: ByteArray?, deadlineSeconds: Int): IntArray {
            try {
                if (sources == null || sources.size !in 1..MAX_INPUTS || mapping == null ||
                    password == null || deadlineSeconds !in 30..286 ||
                    sources.any { !isReadOnly(it) }) return wire(StructuralError.INVALID_REQUEST)
                return guarded(deadlineSeconds, wire(StructuralError.BUSY), wire(StructuralError.INTERNAL)) {
                    NativeBridge.run(mode, IntArray(sources.size) { sources[it].fd }, output?.fd ?: -1,
                        mapping, angle, password)
                }
            } finally {
                password?.fill(0)
                sources?.forEach { runCatching { it.close() } }
                runCatching { output?.close() }
            }
        }

        override fun geometry(source: ParcelFileDescriptor?, samples: IntArray?): IntArray {
            if (source == null) return intArrayOf()
            return source.use { fd ->
                if (samples == null || samples.size !in 1..6 || !isReadOnly(fd)) return@use intArrayOf()
                guarded(35, intArrayOf(), intArrayOf()) {
                    val duplicate = ParcelFileDescriptor.dup(fd.fileDescriptor)
                    val renderer = try { PdfRenderer(duplicate) }
                    catch (error: Exception) { duplicate.close(); throw error }
                    renderer.use {
                        val count = it.pageCount
                        if (count !in 1..MAX_PAGES || samples.any { page -> page !in 0 until count }) return@use intArrayOf()
                        IntArray(1 + samples.size * 2).apply {
                            this[0] = count
                            samples.forEachIndexed { index, page ->
                                it.openPage(page).use { result ->
                                    this[index * 2 + 1] = result.width
                                    this[index * 2 + 2] = result.height
                                }
                            }
                        }
                    }
                }
            }
        }

        override fun cancel() = stopProcess()

        override fun editingInfo(source: ParcelFileDescriptor?, page: Int, deadlineSeconds: Int): ByteArray {
            return source?.use { fd ->
                if (page !in -1 until MAX_PAGES || deadlineSeconds !in 30..286 || !isReadOnly(fd)) byteArrayOf()
                else guarded(deadlineSeconds, byteArrayOf(), byteArrayOf()) { NativeBridge.editingInfo(fd.fd, page) }
            } ?: byteArrayOf()
        }

        override fun contentInfo(source: ParcelFileDescriptor?, page: Int, deadlineSeconds: Int): ByteArray {
            return source?.use { fd ->
                if (page !in 0 until MAX_PAGES || deadlineSeconds !in 30..286 || !isReadOnly(fd)) byteArrayOf()
                else guarded(deadlineSeconds, byteArrayOf(), byteArrayOf()) { NativeBridge.contentInfo(fd.fd, page) }
            } ?: byteArrayOf()
        }

        override fun rasterSignature(source: ParcelFileDescriptor?, samples: IntArray?): ByteArray {
            if (source == null) return byteArrayOf()
            return source.use { fd ->
                if (samples == null || samples.size !in 1..3 || !isReadOnly(fd)) return@use byteArrayOf()
                try {
                    computeRasterSignature(fd, samples)
                } catch (_: Exception) { byteArrayOf() }
            }
        }
    }

    @android.annotation.SuppressLint("UseKtx") // The shared qualification worker also builds without AndroidX Core.
    private fun computeRasterSignature(fd: ParcelFileDescriptor, samples: IntArray): ByteArray {
        if (!active.compareAndSet(false, true)) return byteArrayOf()
        val finished = AtomicBoolean()
        val deadline = watchdog.schedule({ if (finished.compareAndSet(false, true)) stopProcess() }, 35, TimeUnit.SECONDS)
        try {
            val duplicate = ParcelFileDescriptor.dup(fd.fileDescriptor)
            val renderer = try { PdfRenderer(duplicate) }
            catch (error: Exception) { duplicate.close(); throw error }
            val digest = MessageDigest.getInstance("SHA-256")
            renderer.use {
                if (samples.any { index -> index !in 0 until renderer.pageCount }) return byteArrayOf()
                for (index in samples) renderer.openPage(index).use { page ->
                    val scale = 192f / maxOf(page.width, page.height)
                    val w = (page.width * scale).toInt().coerceIn(1, 192)
                    val h = (page.height * scale).toInt().coerceIn(1, 192)
                    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val pixels = ByteBuffer.allocate(bitmap.byteCount)
                        bitmap.copyPixelsToBuffer(pixels)
                        digest.update(pixels.array())
                    } finally { bitmap.recycle() }
                }
            }
            return digest.digest()
        } finally {
            finished.set(true)
            deadline.cancel(false)
            active.set(false)
        }
    }

    override fun onBind(intent: Intent): IStructuralWorker.Stub? = worker.takeIf { Process.isIsolated() }

    override fun onDestroy() {
        stopProcess()
        watchdog.shutdownNow()
        super.onDestroy()
    }

    private fun stopProcess() {
        if (Process.isIsolated()) Process.killProcess(Process.myPid())
    }

    private fun wire(error: StructuralError) = IntArray(6).also { it[0] = error.ordinal }

    private fun <T> guarded(seconds: Int, busy: T, failure: T, call: () -> T): T {
        if (!active.compareAndSet(false, true)) return busy
        val finished = AtomicBoolean()
        val deadline = watchdog.schedule({ if (finished.compareAndSet(false, true)) stopProcess() }, seconds.toLong(), TimeUnit.SECONDS)
        try {
            return call()
        } catch (_: Exception) {
            return failure
        } catch (_: LinkageError) {
            return failure
        } finally {
            finished.set(true)
            deadline.cancel(false)
            active.set(false)
        }
    }
}
