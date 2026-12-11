package com.simplecraft.pdfcraft.ocr

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class OcrConnection(context: Context) : AutoCloseable {
    private val app = context.applicationContext
    private val ready = CompletableDeferred<IOcrWorker>()
    private val executor = Executors.newSingleThreadExecutor()
    private val listener = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            val worker = IOcrWorker.Stub.asInterface(service)
            if (worker == null) disconnected() else ready.complete(worker)
        }

        override fun onServiceDisconnected(name: ComponentName) = disconnected()
        override fun onBindingDied(name: ComponentName) = disconnected()
        override fun onNullBinding(name: ComponentName) = disconnected()
        private fun disconnected() { ready.completeExceptionally(IllegalStateException("OCR worker unavailable.")) }
    }
    private val bound = app.bindService(Intent(app, OcrService::class.java), listener, Context.BIND_AUTO_CREATE)

    suspend fun recognize(image: ParcelFileDescriptor, languages: String, orientation: Int, contrast: Boolean): OcrRasterResult {
        check(bound) { "The OCR worker is unavailable." }
        val worker = withTimeout(10_000) { ready.await() }
        val answer = withTimeout(50_000) {
            suspendCancellableCoroutine { continuation ->
                executor.execute {
                    if (!continuation.isActive) return@execute
                    try {
                        val bytes = worker.recognize(image, languages, orientation, contrast)
                        if (continuation.isActive) continuation.resume(bytes)
                    } catch (failure: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(failure)
                    }
                }
                continuation.invokeOnCancellation { runCatching { worker.cancel() } }
            }
        }
        return decodeOcr(answer)
    }

    override fun close() {
        if (bound) runCatching { app.unbindService(listener) }
        executor.shutdownNow()
    }
}
