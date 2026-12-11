package com.simplecraft.pdfcraft.ocr

import android.app.Service
import android.app.Application
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import android.os.Process
import com.simplecraft.pdfcraft.BuildConfig
import com.simplecraft.pdfcraft.reader.isReadOnly
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class OcrService : Service() {
    private val active = AtomicBoolean()
    private val watchdog = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
    private val runtime = OcrRuntime()
    private fun isWorker() = BuildConfig.OCR_TOOLS && Application.getProcessName() == packageName + ":ocr"
    private fun stopWorker() { if (isWorker()) Process.killProcess(Process.myPid()) }
    private val binder = object : IOcrWorker.Stub() {
        override fun recognize(image: ParcelFileDescriptor?, languages: String?, orientation: Int, contrast: Boolean): ByteArray =
            image?.use { file ->
                if (!isWorker() || !isReadOnly(file) || file.statSize !in 1..(20L * 1024 * 1024) ||
                    languages == null || orientation !in OCR_ORIENTATIONS || !active.compareAndSet(false, true)
                ) return@use byteArrayOf()
                val finished = AtomicBoolean()
                val alarm = watchdog.schedule({ if (finished.compareAndSet(false, true)) stopWorker() }, 45, TimeUnit.SECONDS)
                try {
                    val models = OcrModels(this@OcrService)
                    if (!models.qualifiedLanguages(languages)) return@use byteArrayOf()
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFileDescriptor(file.fileDescriptor, null, bounds)
                    if (bounds.outWidth !in 1..OCR_EDGE || bounds.outHeight !in 1..OCR_EDGE || bounds.outMimeType != "image/png")
                        return@use byteArrayOf()
                    val bitmap = BitmapFactory.decodeFileDescriptor(file.fileDescriptor) ?: return@use byteArrayOf()
                    try { encodeOcr(runtime.recognize(models.root, languages, bitmap, orientation, contrast)) }
                    finally { bitmap.recycle() }
                } catch (_: Exception) {
                    byteArrayOf()
                } catch (_: LinkageError) {
                    byteArrayOf()
                } finally {
                    finished.set(true)
                    alarm.cancel(false)
                    active.set(false)
                }
            } ?: byteArrayOf()

        override fun cancel() = stopWorker()
    }

    override fun onBind(intent: Intent) = binder.takeIf { isWorker() }

    override fun onDestroy() {
        if (active.get()) stopWorker()
        else runtime.close()
        watchdog.shutdownNow()
        super.onDestroy()
    }
}
