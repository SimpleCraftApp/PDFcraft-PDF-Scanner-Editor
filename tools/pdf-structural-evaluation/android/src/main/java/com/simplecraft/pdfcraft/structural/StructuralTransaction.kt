package com.simplecraft.pdfcraft.structural

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.system.Os
import com.simplecraft.pdfcraft.reader.PdfException
import com.simplecraft.pdfcraft.reader.PdfFailure
import com.simplecraft.pdfcraft.reader.PdfSourceLease
import com.simplecraft.pdfcraft.reader.SeekablePdfSources
import com.simplecraft.pdfcraft.reader.StagingBudget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.UUID

internal class StructuralInput(
    val open: (CancellationSignal) -> AssetFileDescriptor,
    val authorized: () -> Boolean = { true },
    val uri: Uri? = null,
) {
    companion object {
        fun granted(context: Context, uri: Uri, authorized: () -> Boolean): StructuralInput {
            if (uri.scheme != "content") fail(StructuralError.SOURCE)
            return StructuralInput({ signal -> context.contentResolver.openAssetFileDescriptor(uri, "r", signal)
                ?: fail(StructuralError.SOURCE) }, authorized, uri)
        }
    }
}

internal data class Artifact(val file: File, val fingerprint: Fingerprint)
internal data class Fingerprint(val bytes: Long, val sha256: String)
internal data class CompletedJob(val id: UUID, val outputs: List<Uri>, val reports: List<StructuralReport>)

internal class StructuralTransaction(
    private val context: Context,
    private val engine: () -> StructuralEngine = { IsolatedStructuralEngine(context) },
) {
    private val sourceStaging = SeekablePdfSources(context, StagingBudget(maximum = MAX_BYTES))
    private val work get() = File(context.cacheDir, "pdf-structural-stage")

    suspend fun reapAbandoned() {
        if (!active.tryLock()) return
        try {
            withContext(Dispatchers.IO) {
                work.listFiles()?.filter { it.isDirectory && runCatching { UUID.fromString(it.name) }.isSuccess }
                    ?.forEach { it.deleteRecursively() }
            }
        } finally { active.unlock() }
    }

    suspend fun inspect(input: StructuralInput, password: ByteArray): StructuralReport = try {
        acquire(input).use { lease ->
            val size = withContext(Dispatchers.IO) { Os.fstat(lease.descriptor.fileDescriptor).st_size }
            lease.checkAccess()
            if (size !in 1..MAX_BYTES) fail(StructuralError.SIZE_LIMIT)
            engine().use { it.inspect(lease.descriptor, password, deadlineSeconds(size)) }
        }
    } finally { password.fill(0) }

    suspend fun execute(inputs: List<StructuralInput>, operation: Operation, names: List<String>, password: ByteArray,
        destination: OutputDestination, progress: (Phase) -> Unit = {}): CompletedJob {
        if (!active.tryLock()) {
            password.fill(0)
            fail(StructuralError.BUSY)
        }
        val id = UUID.randomUUID()
        val stage = File(work, id.toString())
        val leases = ArrayList<PdfSourceLease>()
        try {
            if (inputs.size !in 1..MAX_INPUTS || password.size > MAX_PASSWORD || password.any { it == 0.toByte() })
                fail(StructuralError.INVALID_REQUEST)
            validateNames(names)
            progress(Phase.PREPARING)
            withContext(Dispatchers.IO) {
                if (!work.isDirectory && !work.mkdirs()) fail(StructuralError.STORAGE)
                work.listFiles()?.filter { it.isDirectory && runCatching { UUID.fromString(it.name) }.isSuccess }
                    ?.forEach { it.deleteRecursively() }
                if (!stage.mkdir()) fail(StructuralError.STORAGE)
                reserve(stage)
            }
            val fingerprints = ArrayList<Fingerprint>()
            var total = 0L
            for (input in inputs) {
                val lease = acquire(input)
                leases.add(lease)
                val fingerprint = withContext(Dispatchers.IO) { fingerprint(lease.descriptor, MAX_BYTES - total) }
                fingerprints.add(fingerprint)
                total += fingerprint.bytes
            }
            val seconds = deadlineSeconds(total)
            return engine().use { worker ->
                progress(Phase.OPENING)
                val inspections = leases.map { worker.inspect(it.descriptor, password, seconds).requireSuccess() }
                if (inspections.any { it.features and SIGNATURE != 0 }) fail(StructuralError.SIGNED_DOCUMENT)
                val counts = inspections.map { it.pages }
                val plans = operation.plan(counts)
                if (plans.size != names.size) fail(StructuralError.INVALID_REQUEST)
                val encrypted = inspections.any { it.features and ENCRYPTED != 0 }
                if (encrypted && operation !is Operation.Rotate) fail(StructuralError.UNSUPPORTED_SECURITY)
                val artifacts = ArrayList<Artifact>()
                val reports = ArrayList<StructuralReport>()
                var outputBytes = 0L
                for ((index, plan) in plans.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    val local = withContext(Dispatchers.IO) {
                        reserve(stage)
                        File(stage, "output-$index.part").also { if (!it.createNewFile()) fail(StructuralError.STORAGE) }
                    }
                    val report = ParcelFileDescriptor.open(local, ParcelFileDescriptor.MODE_READ_WRITE).use { file ->
                        progress(Phase.PROCESSING)
                        worker.transform(leases.map { it.descriptor }, file, plan, password, seconds).requireSuccess()
                    }
                    val expected = if (plan.rotation == 0) plan.pages.size else counts.single()
                    if (report.pages != expected || (report.features and ENCRYPTED != 0) != encrypted)
                        fail(StructuralError.INVALID_OUTPUT)
                    progress(Phase.VALIDATING)
                    // API-independent geometry validation is required before publication.
                    if (encrypted) fail(StructuralError.VALIDATION_UNAVAILABLE)
                    val hash = privateRead(local) { descriptor ->
                        independentlyCheck(worker, leases, counts, descriptor, plan, expected)
                        withContext(Dispatchers.IO) { fingerprint(descriptor, MAX_BYTES - outputBytes) }
                    }
                    outputBytes += hash.bytes
                    artifacts.add(Artifact(local, hash))
                    reports.add(report)
                }
                withContext(Dispatchers.IO) {
                    leases.forEachIndexed { index, lease ->
                        lease.checkAccess()
                        if (fingerprint(lease.descriptor, MAX_BYTES) != fingerprints[index]) fail(StructuralError.SOURCE_CHANGED)
                        lease.checkAccess()
                    }
                }
                val record = destination.publish(id, names, artifacts, inputs.mapNotNull { it.uri },
                    leases.map { it.descriptor }, progress)
                progress(Phase.COMPLETE)
                CompletedJob(id, record, reports)
            }
        } catch (error: CancellationException) {
            progress(Phase.CANCELLED)
            throw error
        } catch (error: PdfException) {
            progress(Phase.FAILED)
            fail(when (error.failure) {
                PdfFailure.SOURCE_CHANGED -> StructuralError.SOURCE_CHANGED
                PdfFailure.SOURCE_LIMIT -> StructuralError.SIZE_LIMIT
                PdfFailure.STORAGE_LIMIT -> StructuralError.STORAGE
                else -> StructuralError.SOURCE
            })
        } catch (error: Exception) {
            progress(Phase.FAILED)
            if (error is StructuralException) throw error
            fail(StructuralError.OUTPUT)
        } finally {
            try {
                withContext(NonCancellable + Dispatchers.IO) {
                    password.fill(0)
                    leases.asReversed().forEach { runCatching { it.close() } }
                    stage.deleteRecursively()
                }
            } finally { active.unlock() }
        }
    }

    suspend fun acquire(input: StructuralInput): PdfSourceLease = coroutineScope {
        val signal = CancellationSignal()
        var opened: ParcelFileDescriptor? = null
        var transferred = false
        val listener = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { signal.cancel() }
        }
        try {
            withContext(Dispatchers.IO) {
                if (!input.authorized()) fail(StructuralError.SOURCE)
                input.open(signal).use { asset ->
                    signal.setOnCancelListener { runCatching { asset.close() } }
                    try { opened = sourceStaging.acquire(asset, signal) { _, _ -> } }
                    finally { signal.setOnCancelListener(null) }
                }
            }
            PdfSourceLease(opened ?: fail(StructuralError.SOURCE), input.authorized).also { transferred = true }
        } finally {
            listener.cancel()
            if (!transferred) opened?.close()
        }
    }

    private suspend fun independentlyCheck(worker: StructuralEngine, sources: List<PdfSourceLease>, counts: List<Int>,
        output: ParcelFileDescriptor, plan: PagePlan, expected: Int) {
        val sample = listOf(0, expected / 2, expected - 1).distinct()
        val actual = worker.sample(output, sample.toIntArray())
        if (actual[0] != expected) fail(StructuralError.INVALID_OUTPUT)
        val pairs = sample.map { page -> if (plan.rotation == 0) plan.pages[page] else PageRef(0, page) }
        for ((document, group) in pairs.withIndex().groupBy { it.value.document }) {
            val reference = worker.sample(sources[document].descriptor, group.map { it.value.page }.toIntArray())
            if (reference[0] != counts[document]) fail(StructuralError.INVALID_OUTPUT)
            group.forEachIndexed { index, (position, item) ->
                val swapped = plan.rotation in listOf(90, 270) && plan.pages.contains(item)
                val x = reference[1 + index * 2 + if (swapped) 1 else 0]
                val y = reference[1 + index * 2 + if (swapped) 0 else 1]
                if (actual[1 + position * 2] != x || actual[2 + position * 2] != y) fail(StructuralError.INVALID_OUTPUT)
            }
        }
    }

    companion object { private val active = Mutex() }
}

internal suspend fun <T> privateRead(file: File, block: suspend (ParcelFileDescriptor) -> T): T =
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { block(it) }

internal suspend fun fingerprint(source: ParcelFileDescriptor, limit: Long): Fingerprint {
    val initial = Os.fstat(source.fileDescriptor)
    if (initial.st_size !in 1..limit) fail(StructuralError.SIZE_LIMIT)
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (total < initial.st_size) {
        currentCoroutineContext().ensureActive()
        val size = Os.pread(source.fileDescriptor, buffer, 0, minOf(buffer.size.toLong(), initial.st_size - total).toInt(), total)
        if (size <= 0) fail(StructuralError.SOURCE_CHANGED)
        hash.update(buffer, 0, size)
        total += size
    }
    val after = Os.fstat(source.fileDescriptor)
    if (initial.st_size != after.st_size || initial.st_mtim.compareTo(after.st_mtim) != 0) fail(StructuralError.SOURCE_CHANGED)
    return Fingerprint(total, hash.digest().joinToString("") { "%02x".format(it) })
}
