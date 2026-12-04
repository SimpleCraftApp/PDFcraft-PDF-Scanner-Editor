package com.simplecraft.pdfcraft.structural

import android.app.Service
import android.content.Intent
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.os.Process
import com.simplecraft.pdfcraft.reader.isReadOnly
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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

    private fun guarded(seconds: Int, busy: IntArray, failure: IntArray, call: () -> IntArray): IntArray {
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
