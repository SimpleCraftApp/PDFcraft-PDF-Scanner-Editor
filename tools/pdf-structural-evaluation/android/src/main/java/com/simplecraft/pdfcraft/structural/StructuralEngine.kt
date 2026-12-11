package com.simplecraft.pdfcraft.structural

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal interface StructuralEngine : AutoCloseable {
    suspend fun inspect(source: ParcelFileDescriptor, password: ByteArray, seconds: Int): StructuralReport
    suspend fun transform(sources: List<ParcelFileDescriptor>, target: ParcelFileDescriptor, plan: PagePlan,
        password: ByteArray, seconds: Int): StructuralReport
    suspend fun sample(source: ParcelFileDescriptor, pages: IntArray): IntArray
    suspend fun compressionInfo(source: ParcelFileDescriptor, seconds: Int): StructuralReport = fail(StructuralError.VALIDATION_UNAVAILABLE)
    suspend fun rasterSignature(source: ParcelFileDescriptor, pages: IntArray): ByteArray = fail(StructuralError.VALIDATION_UNAVAILABLE)
    suspend fun editingInfo(source: ParcelFileDescriptor, page: Int, seconds: Int): List<EditField> =
        fail(StructuralError.VALIDATION_UNAVAILABLE)
    suspend fun contentInfo(source: ParcelFileDescriptor, page: Int, seconds: Int): ContentPage =
        fail(StructuralError.VALIDATION_UNAVAILABLE)
}

internal class IsolatedStructuralEngine(context: Context) : StructuralEngine {
    private val app = context.applicationContext
    private val ready = CompletableDeferred<IStructuralWorker>()
    private val executor = Executors.newSingleThreadExecutor()
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            val worker = IStructuralWorker.Stub.asInterface(service)
            if (worker == null) ready.completeExceptionally(StructuralException(StructuralError.WORKER))
            else ready.complete(worker)
        }
        override fun onBindingDied(name: ComponentName) { ready.completeExceptionally(StructuralException(StructuralError.WORKER)) }
        override fun onNullBinding(name: ComponentName) { ready.completeExceptionally(StructuralException(StructuralError.WORKER)) }
        override fun onServiceDisconnected(name: ComponentName) { ready.completeExceptionally(StructuralException(StructuralError.WORKER)) }
    }
    private val bound: Boolean = try {
        app.bindIsolatedService(Intent(app, StructuralService::class.java), Context.BIND_AUTO_CREATE,
            "structural_${UUID.randomUUID().toString().replace("-", "")}", app.mainExecutor, connection)
    } catch (_: RuntimeException) { false }

    override suspend fun inspect(source: ParcelFileDescriptor, password: ByteArray, seconds: Int): StructuralReport =
        StructuralReport.read(call(seconds) { it.run(arrayOf(source), null, 0, intArrayOf(), 0, password, seconds) })

    override suspend fun compressionInfo(source: ParcelFileDescriptor, seconds: Int): StructuralReport =
        StructuralReport.read(call(seconds) { it.run(arrayOf(source), null, 5, intArrayOf(), 0, byteArrayOf(), seconds) })

    suspend fun extractImages(source: ParcelFileDescriptor, output: ParcelFileDescriptor, selection: List<Int>,
        minEdge: Int, unique: Boolean, seconds: Int): StructuralReport {
        if (selection.size !in 1..256 || selection.any { it !in 0 until MAX_PAGES } || minEdge !in 1..4096)
            fail(StructuralError.INVALID_REQUEST)
        val settings = IntArray(selection.size * 2 + 2)
        settings[0] = minEdge
        settings[1] = if (unique) 1 else 0
        selection.forEachIndexed { i, page -> settings[2 + 2 * i] = page }
        return StructuralReport.read(call(seconds) { it.run(arrayOf(source), output, 6, settings, 0, byteArrayOf(), seconds) })
    }

    override suspend fun transform(sources: List<ParcelFileDescriptor>, target: ParcelFileDescriptor, plan: PagePlan,
        password: ByteArray, seconds: Int): StructuralReport = StructuralReport.read(call(seconds) {
        it.run(sources.toTypedArray(), target, plan.mode, plan.wire(),
            plan.rotation, password, seconds)
    })

    override suspend fun sample(source: ParcelFileDescriptor, pages: IntArray): IntArray = call(35) {
        it.geometry(source, pages)
    }.takeIf { it.size == pages.size * 2 + 1 && it[0] in 1..MAX_PAGES && it.drop(1).all { side -> side in 1..1_000_000 } }
        ?: fail(StructuralError.VALIDATION_UNAVAILABLE)

    override suspend fun rasterSignature(source: ParcelFileDescriptor, pages: IntArray): ByteArray = call(35) {
        it.rasterSignature(source, pages)
    }.takeIf { it.size == 32 } ?: fail(StructuralError.VALIDATION_UNAVAILABLE)

    override suspend fun editingInfo(source: ParcelFileDescriptor, page: Int, seconds: Int): List<EditField> =
        readEditFields(call(seconds) { it.editingInfo(source, page, seconds) })

    override suspend fun contentInfo(source: ParcelFileDescriptor, page: Int, seconds: Int): ContentPage =
        readContentPage(call(seconds) { it.contentInfo(source, page, seconds) })

    private suspend fun <T : Any> call(seconds: Int, operation: (IStructuralWorker) -> T): T {
        if (!bound) fail(StructuralError.WORKER)
        val worker = withTimeoutOrNull(10_000) { ready.await() } ?: fail(StructuralError.WORKER)
        return withTimeoutOrNull((seconds + 4) * 1000L) {
            suspendCancellableCoroutine { response ->
                executor.execute {
                    if (!response.isActive) return@execute
                    try {
                        val value = operation(worker)
                        if (response.isActive) response.resume(value)
                    } catch (error: Exception) {
                        if (response.isActive) response.resumeWithException(
                            if (error is RemoteException) StructuralException(StructuralError.WORKER) else error)
                    }
                }
                response.invokeOnCancellation {
                    // Oneway cancel goes to a different Binder thread even when the engine call is busy.
                    runCatching { worker.cancel() }
                }
            }
        } ?: fail(StructuralError.DEADLINE)
    }

    override fun close() {
        if (bound) runCatching { app.unbindService(connection) }
        executor.shutdownNow()
    }
}
