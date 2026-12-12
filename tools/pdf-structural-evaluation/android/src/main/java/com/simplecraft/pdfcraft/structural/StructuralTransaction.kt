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
    val expected: Fingerprint? = null,
    val image: ImagePlacement? = null,
) {
    fun expecting(snapshot: Fingerprint, placement: ImagePlacement? = null) =
        StructuralInput(open, authorized, uri, snapshot, placement)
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
internal data class CompressionOutcome(val sourceBytes: Long, val outputBytes: Long, val attempts: Int,
    val targetBytes: Long?, val selected: CompressionSettings)
internal data class CompletedJob(val id: UUID, val outputs: List<Uri>, val reports: List<StructuralReport>,
    val compression: CompressionOutcome? = null)

internal class StructuralTransaction(
    private val context: Context,
    private val engine: () -> StructuralEngine = { IsolatedStructuralEngine(context) },
) {
    private val sourceStaging = SeekablePdfSources(context, StagingBudget(maximum = MAX_BYTES))
    private val imageStaging = SeekablePdfSources(context, StagingBudget(maximum = MAX_IMAGE_BYTES))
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

    suspend fun snapshot(input: StructuralInput): Pair<Fingerprint, StructuralReport> = acquire(input).use { lease ->
        val before = withContext(Dispatchers.IO) { fingerprint(lease.descriptor, MAX_BYTES) }
        val report = engine().use { it.inspect(lease.descriptor, byteArrayOf(), deadlineSeconds(before.bytes)).requireSuccess() }
        withContext(Dispatchers.IO) {
            lease.checkAccess()
            if (fingerprint(lease.descriptor, MAX_BYTES) != before) fail(StructuralError.SOURCE_CHANGED)
        }
        before to report
    }

    suspend fun editingFields(input: StructuralInput, page: Int, expected: Fingerprint): List<EditField> =
        acquire(input).use { lease ->
            val before = withContext(Dispatchers.IO) { fingerprint(lease.descriptor, MAX_BYTES) }
            if (before != expected) fail(StructuralError.SOURCE_CHANGED)
            val fields = engine().use { it.editingInfo(lease.descriptor, page, deadlineSeconds(before.bytes)) }
            withContext(Dispatchers.IO) {
                lease.checkAccess()
                if (fingerprint(lease.descriptor, MAX_BYTES) != before) fail(StructuralError.SOURCE_CHANGED)
            }
            fields
        }

    suspend fun contentPage(input: StructuralInput, page: Int, expected: Fingerprint): ContentPage =
        acquire(input).use { lease ->
            val before = withContext(Dispatchers.IO) { fingerprint(lease.descriptor, MAX_BYTES) }
            if (before != expected) fail(StructuralError.SOURCE_CHANGED)
            val result = engine().use { it.contentInfo(lease.descriptor, page, deadlineSeconds(before.bytes)) }
            withContext(Dispatchers.IO) {
                lease.checkAccess()
                if (fingerprint(lease.descriptor, MAX_BYTES) != before) fail(StructuralError.SOURCE_CHANGED)
            }
            result
        }

    suspend fun inspectCompression(input: StructuralInput): Pair<Long, StructuralReport> = acquire(input).use { lease ->
        val bytes = withContext(Dispatchers.IO) { Os.fstat(lease.descriptor.fileDescriptor).st_size }
        if (bytes !in 1..MAX_BYTES) fail(StructuralError.SIZE_LIMIT)
        val report = engine().use { it.compressionInfo(lease.descriptor, deadlineSeconds(bytes)) }
        lease.checkAccess()
        bytes to report
    }

    suspend fun execute(inputs: List<StructuralInput>, operation: Operation, names: List<String>, password: ByteArray,
        destination: OutputDestination, progress: (Phase) -> Unit = {}): CompletedJob {
        if (!active.tryLock()) {
            password.fill(0)
            fail(StructuralError.BUSY)
        }
        val id = UUID.randomUUID()
        val stage = File(work, id.toString())
        val leases = ArrayList<PdfSourceLease>()
        val generated = ArrayList<ParcelFileDescriptor>()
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
                val lease = acquire(input, image = input.image != null)
                leases.add(lease)
                val limit = minOf(MAX_BYTES - total, if (input.image == null) MAX_BYTES else MAX_IMAGE_BYTES)
                val fingerprint = withContext(Dispatchers.IO) { fingerprint(lease.descriptor, limit) }
                if (input.expected != null && input.expected != fingerprint) fail(StructuralError.SOURCE_CHANGED)
                fingerprints.add(fingerprint)
                total += fingerprint.bytes
            }
            val descriptors = withContext(Dispatchers.IO) {
                if (inputs.any { it.image != null } && operation !is Operation.Assemble) fail(StructuralError.INVALID_REQUEST)
                inputs.mapIndexed { index, input ->
                    val descriptor = leases[index].descriptor
                    val image = input.image
                    if (image == null) descriptor else {
                        reserve(stage, fingerprints[index].bytes + 16L * 1024 * 1024)
                        val pdf = File(stage, "image-$index.pdf")
                        val data = imageSnapshot(descriptor, File(stage, "source-$index.image"), fingerprints[index])
                        try { writeImagePage(data, pdf, image) } finally { data.delete() }
                        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).also(generated::add)
                    }
                }
            }
            val seconds = deadlineSeconds(total)
            return engine().use { worker ->
                progress(Phase.OPENING)
                val credentials = if (operation is Operation.Security)
                    password.copyOf(password.indexOf(31).takeIf { it >= 0 } ?: fail(StructuralError.INVALID_REQUEST))
                else password
                val inspections = try {
                    descriptors.map { worker.inspect(it, credentials, seconds).requireSuccess() }
                } finally {
                    if (credentials !== password) credentials.fill(0)
                }
                if (inspections.any { it.features and SIGNATURE != 0 }) fail(StructuralError.SIGNED_DOCUMENT)
                val counts = inspections.map { it.pages }
                val plans = operation.plan(counts)
                if (plans.size != names.size) fail(StructuralError.INVALID_REQUEST)
                val encrypted = inspections.any { it.features and ENCRYPTED != 0 }
                if (encrypted && operation !is Operation.Security && operation !is Operation.Rotate) fail(StructuralError.UNSUPPORTED_SECURITY)
                val artifacts = ArrayList<Artifact>()
                val reports = ArrayList<StructuralReport>()
                var outputBytes = 0L
                var compression: CompressionOutcome? = null
                if (operation is Operation.Compress) {
                    if (encrypted) fail(StructuralError.UNSUPPORTED_SECURITY)
                    val selection = compressCandidates(worker, descriptors.single(), counts.single(), stage, total,
                        operation.request, progress)
                    artifacts.add(selection.artifact)
                    reports.add(selection.report)
                    compression = selection.outcome
                } else for ((index, plan) in plans.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    val local = withContext(Dispatchers.IO) {
                        reserve(stage)
                        File(stage, "output-$index.part").also { if (!it.createNewFile()) fail(StructuralError.STORAGE) }
                    }
                    val report = ParcelFileDescriptor.open(local, ParcelFileDescriptor.MODE_READ_WRITE).use { file ->
                        progress(Phase.PROCESSING)
                        worker.transform(descriptors, file, plan, password, seconds).requireSuccess()
                    }
                    val expected = if (plan.rotation == 0) plan.outputCount else counts.single()
                    if (report.pages != expected || (report.features and ENCRYPTED != 0) != (plan.security?.let { it.action != 2 } ?: encrypted))
                        fail(StructuralError.INVALID_OUTPUT)
                    progress(Phase.VALIDATING)
                    // API-independent geometry validation is required before publication.
                    if (encrypted && plan.security == null) fail(StructuralError.VALIDATION_UNAVAILABLE)
                    val hash = privateRead(local) { descriptor ->
                        if (plan.security == null) independentlyCheck(worker, descriptors, counts, descriptor, plan, expected)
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
                CompletedJob(id, record, reports, compression)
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
                    generated.asReversed().forEach { runCatching { it.close() } }
                    leases.asReversed().forEach { runCatching { it.close() } }
                    stage.deleteRecursively()
                }
            } finally { active.unlock() }
        }
    }

    private data class CompressionChoice(val artifact: Artifact, val report: StructuralReport, val outcome: CompressionOutcome)

    private suspend fun compressCandidates(worker: StructuralEngine, input: ParcelFileDescriptor, count: Int,
        stage: File, sourceBytes: Long, request: CompressionRequest, progress: (Phase) -> Unit): CompressionChoice {
        val samples = listOf(0, count / 2, count - 1).distinct().toIntArray()
        progress(Phase.VALIDATING)
        val sourceGeometry = worker.sample(input, samples)
        if (sourceGeometry.first() != count) fail(StructuralError.INVALID_OUTPUT)
        val sourceRaster = worker.rasterSignature(input, samples)
        var retained: CompressionChoice? = null
        var attempts = 0
        val target = request.target?.bytes
        for ((index, settings) in request.candidates().withIndex()) {
            currentCoroutineContext().ensureActive()
            attempts++
            val candidate = withContext(Dispatchers.IO) {
                reserve(stage, minOf(sourceBytes, MAX_BYTES))
                File(stage, "compression-$index.part").also { if (!it.createNewFile()) fail(StructuralError.STORAGE) }
            }
            var keep = false
            try {
                progress(Phase.PROCESSING)
                val plan = PagePlan(emptyList(), compression = settings)
                val report = ParcelFileDescriptor.open(candidate, ParcelFileDescriptor.MODE_READ_WRITE).use { output ->
                    worker.transform(listOf(input), output, plan, byteArrayOf(), deadlineSeconds(sourceBytes)).requireSuccess()
                }
                if (report.pages != count || report.features and ENCRYPTED != 0) fail(StructuralError.INVALID_OUTPUT)
                val size = withContext(Dispatchers.IO) { candidate.length() }
                if (size >= sourceBytes || size <= 0 || (retained?.artifact?.fingerprint?.bytes ?: Long.MAX_VALUE) <= size)
                    continue
                progress(Phase.VALIDATING)
                val result = privateRead(candidate) { descriptor ->
                    if (!worker.sample(descriptor, samples).contentEquals(sourceGeometry)) fail(StructuralError.INVALID_OUTPUT)
                    val rendered = worker.rasterSignature(descriptor, samples)
                    if (settings.lossless && !rendered.contentEquals(sourceRaster)) fail(StructuralError.INVALID_OUTPUT)
                    withContext(Dispatchers.IO) { fingerprint(descriptor, MAX_BYTES) }
                }
                retained?.let { old -> withContext(Dispatchers.IO) { old.artifact.file.delete() } }
                retained = CompressionChoice(Artifact(candidate, result), report,
                    CompressionOutcome(sourceBytes, result.bytes, attempts, target, settings))
                keep = true
                if (target == null || result.bytes <= target) break
            } finally {
                if (!keep) withContext(NonCancellable + Dispatchers.IO) { candidate.delete() }
            }
        }
        val choice = retained ?: fail(StructuralError.NOT_SMALLER)
        return choice.copy(outcome = choice.outcome.copy(attempts = attempts))
    }

    suspend fun acquire(input: StructuralInput, image: Boolean = false): PdfSourceLease = coroutineScope {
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
                    val staging = if (image) imageStaging else sourceStaging
                    try { opened = staging.acquire(asset, signal, requirePdf = !image) { _, _ -> } }
                    finally { signal.setOnCancelListener(null) }
                }
            }
            PdfSourceLease(opened ?: fail(StructuralError.SOURCE), input.authorized).also { transferred = true }
        } finally {
            listener.cancel()
            if (!transferred) opened?.close()
        }
    }

    private suspend fun independentlyCheck(worker: StructuralEngine, sources: List<ParcelFileDescriptor>, counts: List<Int>,
        output: ParcelFileDescriptor, plan: PagePlan, expected: Int) {
        val sample = listOf(0, expected / 2, expected - 1).distinct()
        val actual = worker.sample(output, sample.toIntArray())
        if (actual[0] != expected) fail(StructuralError.INVALID_OUTPUT)
        val assembly = plan.assembly
        if (assembly != null) {
            val pages = sample.map(assembly::get)
            val sizes = arrayOfNulls<Paper>(pages.size)
            pages.withIndex().filter { it.value.ref != null }.groupBy { it.value.ref!!.document }.forEach { (doc, group) ->
                val geometry = worker.sample(sources[doc], group.map { it.value.ref!!.page }.toIntArray())
                if (geometry[0] != counts[doc]) fail(StructuralError.INVALID_OUTPUT)
                group.forEachIndexed { index, (position, _) ->
                    sizes[position] = Paper(geometry[1 + index * 2], geometry[2 + index * 2])
                }
            }
            pages.forEachIndexed { index, page ->
                val expectedSize = page.resize?.paper ?: page.crop.visible(
                    (page.blank ?: sizes[index] ?: fail(StructuralError.INVALID_OUTPUT)).rotated(page.rotation))
                val tolerance = if (page.resize == null && page.ref != null && page.crop != PageCrop()) 1 else 0
                if (kotlin.math.abs(actual[1 + index * 2] - expectedSize.width) > tolerance ||
                    kotlin.math.abs(actual[2 + index * 2] - expectedSize.height) > tolerance) fail(StructuralError.INVALID_OUTPUT)
            }
            return
        }
        val pairs = sample.map { page -> if (plan.rotation == 0) plan.pages[page] else PageRef(0, page) }
        for ((document, group) in pairs.withIndex().groupBy { it.value.document }) {
            val reference = worker.sample(sources[document], group.map { it.value.page }.toIntArray())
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
