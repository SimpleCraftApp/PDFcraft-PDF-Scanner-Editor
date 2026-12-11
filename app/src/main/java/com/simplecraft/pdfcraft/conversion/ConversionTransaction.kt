package com.simplecraft.pdfcraft.conversion

import android.app.ActivityManager
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.simplecraft.pdfcraft.reader.IsolatedPdfEngine
import com.simplecraft.pdfcraft.reader.PdfSourceLease
import com.simplecraft.pdfcraft.reader.RenderRegion
import com.simplecraft.pdfcraft.structural.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.DataInputStream
import java.io.File
import java.io.InputStreamReader
import java.util.UUID

private const val MAX_RESULT_BYTES = 128L * 1024 * 1024
private const val MAX_BATCH_BYTES = 256L * 1024 * 1024
private const val MAX_TEXT_RESULT = 8 * 1024 * 1024
internal const val MAX_CONVERSION_INPUTS = 16

internal data class ConvertedFile(val name: String, val format: PublicationFormat, val file: File, val hash: Fingerprint,
    val dimensions: Pair<Int, Int>? = null, val pages: Int? = null, val sourcePage: Int? = null, val indexId: String? = null,
    val previewText: String? = null)
internal data class ConversionResult(val id: UUID, val files: List<ConvertedFile>, val note: String?)
internal data class PdfTableReview(val input: ConversionInput, val hash: Fingerprint, val request: ConversionRequest,
    val selectedPages: Int, val tables: List<OfficeSheet>)

internal class ConversionTransaction(private val context: Context) {
    private val structural = StructuralTransaction(context)
    private val stages = File(context.cacheDir, "conversion-stage")
    private val resultRoot = File(context.filesDir, "documents/Converted")
    private val lowRam = context.getSystemService(ActivityManager::class.java).isLowRamDevice

    private class Work(val stage: File) {
        val files = ArrayList<ConvertedFile>()
        var note: String? = null
        var bytes = 0L
        fun temp() = File(stage, "output-${files.size}.part")

        suspend fun add(name: String, format: PublicationFormat, dimensions: Pair<Int, Int>? = null,
            pages: Int? = null, sourcePage: Int? = null, preview: String? = null) {
            val temp = temp()
            val hash = privateRead(temp) { fingerprint(it, MAX_RESULT_BYTES - bytes) }
            bytes += hash.bytes
            files += ConvertedFile(name, format, temp, hash, dimensions, pages, sourcePage, previewText = preview)
        }
    }

    suspend fun execute(inputs: List<ConversionInput>, request: ConversionRequest, reviewed: PdfTableReview? = null,
        progress: (String) -> Unit): ConversionResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            request.validate()
            require(inputs.size in 1..(if (lowRam) 8 else MAX_CONVERSION_INPUTS)) { "Too many files in this conversion." }
            require(request.route.source == ConvertSource.IMAGE || inputs.size == 1)
            require(inputs.all { it.uri.scheme == "content" && it.turns in 0..3 }) { "Choose files from an Android document provider." }
            if (!stages.isDirectory && !stages.mkdirs()) fail(StructuralError.STORAGE)
            // The process-wide mutex makes any pre-existing stage a previous interrupted transaction.
            stages.listFiles()?.filter { it.isDirectory && runCatching { UUID.fromString(it.name) }.isSuccess }
                ?.forEach { it.deleteRecursively() }
            val id = UUID.randomUUID()
            val stage = File(stages, id.toString())
            if (!stage.mkdir()) fail(StructuralError.STORAGE)
            try {
                val work = Work(stage)
                val fingerprints = LinkedHashMap<Uri, Fingerprint>()
                val isPdf = request.route.source == ConvertSource.PDF
                val limit = when (request.route.source) {
                    ConvertSource.PDF -> minOf(MAX_BYTES, if (lowRam) MAX_BATCH_BYTES / 2 else MAX_BATCH_BYTES)
                    ConvertSource.IMAGE -> MAX_IMAGE_BYTES
                    ConvertSource.DOCX, ConvertSource.XLSX, ConvertSource.PPTX -> OFFICE_INPUT_BYTES
                    else -> MAX_CONVERSION_TEXT
                }
                progress("Preparing read-only sources")
                if (isPdf) acquire(inputs.single().uri, false).use { lease ->
                    val source = fingerprint(lease.descriptor, limit)
                    fingerprints[inputs.single().uri] = source
                    if (reviewed != null) {
                        require(request.route.engine == ConvertEngine.PDF_TABLE && reviewed.input.uri == inputs.single().uri &&
                            reviewed.request.pageMode == request.pageMode && reviewed.request.ranges == request.ranges)
                        if (reviewed.hash != source) fail(StructuralError.SOURCE_CHANGED)
                        progress("Verifying the reviewed table output")
                        val output = writeReviewedTables(work.temp(), reviewed.tables, reviewed.selectedPages, request)
                        work.add(request.name(inputs.single().name), request.route.output, preview = output.preview)
                        work.note = output.note
                    } else pdfOutputs(work, lease, inputs.single().name, source.bytes, request, progress)
                    lease.checkAccess()
                } else {
                    val files = HashMap<Uri, File>()
                    var total = 0L
                    for (input in inputs.distinctBy(ConversionInput::uri)) acquire(input.uri, true).use { lease ->
                        val mark = fingerprint(lease.descriptor, limit)
                        total += mark.bytes
                        require(total <= if (lowRam) MAX_BATCH_BYTES / 4 else MAX_BATCH_BYTES) { "The input set exceeds the storage budget." }
                        reserve(stage, mark.bytes)
                        files[input.uri] = imageSnapshot(lease.descriptor, File(stage, "input-${files.size}"), mark)
                        fingerprints[input.uri] = mark
                    }
                    val staged = inputs.map { StagedConversionInput(it, checkNotNull(files[it.uri])) }
                    val separate = request.route.source == ConvertSource.IMAGE && request.grouping == ImageGrouping.SEPARATE
                    for ((index, group) in (if (separate) staged.map { listOf(it) } else listOf(staged)).withIndex()) {
                        val temp = work.temp()
                        reserve(stage, 16L * 1024 * 1024)
                        when (request.route.engine) {
                            ConvertEngine.OFFICE -> {
                                progress("Reading and converting Office content")
                                val output = convertOffice(group.single().file, temp, request)
                                output.pages?.let { progress("Verifying generated PDF"); verifyPdf(temp, it) }
                                work.add(request.name(group.single().input.name), request.route.output,
                                    pages = output.pages?.size, preview = output.preview)
                                work.note = output.note
                            }
                            else -> {
                                progress(if (request.route.engine == ConvertEngine.IMAGE_PDF) "Generating PDF ${index + 1}" else "Laying out text")
                                val pages = if (request.route.engine == ConvertEngine.IMAGE_PDF) writeImagesPdf(group, temp, request, lowRam)
                                    else writeTextPdf(group.single().file, temp, request)
                                progress("Verifying generated PDF")
                                verifyPdf(temp, pages)
                                val name = request.name(group.first().input.name, if (separate) index + 1 else null)
                                work.add(name, PublicationFormat.PDF, pages = pages.size)
                            }
                        }
                    }
                }
                require(work.files.isNotEmpty()) { "No supported output was generated." }
                progress("Rechecking source fingerprints")
                for ((uri, mark) in fingerprints) acquire(uri, !isPdf).use { lease ->
                    if (fingerprint(lease.descriptor, limit) != mark) fail(StructuralError.SOURCE_CHANGED)
                }
                val names = work.files.map(ConvertedFile::name)
                val published = PrivateDestination(context, resultRoot, "CONVERSION", request.route.output)
                    .publish(id, names, work.files.map { Artifact(it.file, it.hash) }, fingerprints.keys.toList(), emptyList()) {
                        progress(if (it == Phase.VERIFYING) "Checking saved bytes" else "Saving verified results")
                    }
                ConversionResult(id, work.files.zip(published).map { (file, uri) -> file.copy(file = File(checkNotNull(uri.path))) }, work.note)
            } finally { stage.deleteRecursively() }
        }
    }

    private suspend fun acquire(uri: Uri, image: Boolean) = structural.acquire(StructuralInput.granted(context, uri) { true }, image)

    suspend fun inspectOffice(input: ConversionInput, request: ConversionRequest): String = mutex.withLock {
        withContext(Dispatchers.IO) {
            require(request.route.engine == ConvertEngine.OFFICE)
            if (!stages.isDirectory && !stages.mkdirs()) fail(StructuralError.STORAGE)
            val directory = File(stages, UUID.randomUUID().toString())
            if (!directory.mkdir()) fail(StructuralError.STORAGE)
            try {
                acquire(input.uri, true).use { lease ->
                    val max = if (request.route.source == ConvertSource.CSV) MAX_CONVERSION_TEXT else OFFICE_INPUT_BYTES
                    val mark = fingerprint(lease.descriptor, max)
                    reserve(directory, mark.bytes)
                    val snapshot = imageSnapshot(lease.descriptor, File(directory, "preflight"), mark)
                    inspectOfficeContent(snapshot, request).also { lease.checkAccess() }
                }
            } finally { directory.deleteRecursively() }
        }
    }

    suspend fun reviewTables(input: ConversionInput, request: ConversionRequest, progress: (String) -> Unit): PdfTableReview =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                request.validate()
                require(request.route.engine == ConvertEngine.PDF_TABLE)
                progress("Preparing the PDF table review")
                acquire(input.uri, false).use { lease ->
                    val mark = fingerprint(lease.descriptor, if (lowRam) MAX_BATCH_BYTES / 2 else MAX_BATCH_BYTES)
                    val report = checkPdfAccess(lease, mark.bytes)
                    val doc = IsolatedPdfEngine(context).open(lease, null)
                    try {
                        check(doc.pageCount == report.pages)
                        val pages = request.pages(doc.pageCount, false)
                        val access = requireNotNull(doc.textAccess) { "The Android PDF renderer on this device cannot extract text." }
                        val tables = readTableCandidates(access, pages, progress)
                        lease.checkAccess()
                        PdfTableReview(input, mark, request, pages.size, tables)
                    } finally { withContext(NonCancellable) { doc.close() } }
                }
            }
        }

    private suspend fun pdfOutputs(work: Work, lease: PdfSourceLease, name: String, size: Long,
        request: ConversionRequest, progress: (String) -> Unit) {
        progress("Checking PDF access and geometry")
        val preflight = checkPdfAccess(lease, size)
        if (request.route.engine in setOf(ConvertEngine.RASTER, ConvertEngine.PDF_SLIDES) && preflight.hasNonstandardUserUnit)
            throw IllegalArgumentException("Raster export requires the standard PDF page unit for reliable DPI.")
        if (request.route.engine == ConvertEngine.EMBEDDED) {
            progress("Inspecting embedded images")
            embeddedOutputs(work, lease, name, size, request, preflight.pages)
            return
        }
        progress("Opening the PDF in the isolated renderer")
        val pdf = IsolatedPdfEngine(context).open(lease, null)
        try {
            check(pdf.pageCount == preflight.pages) { "The PDF engines disagree on the page count." }
            val raster = request.route.engine == ConvertEngine.RASTER
            val pages = request.pages(pdf.pageCount, raster || request.route.engine == ConvertEngine.PDF_SLIDES)
            if (request.route.engine == ConvertEngine.PDF_SLIDES) {
                writeVisualPresentation(pdf, pages, request, work.temp(), work.stage, lowRam, progress)
                val summary = "${pages.size} image-based slides · ${request.dpi} DPI · ${pages.joinToString(", ") { (it + 1).toString() }}"
                work.add(request.name(name), request.route.output, preview = summary)
                work.note = "Visual slides preserve page images. Page text and vector objects are flattened into each picture."
                return
            }
            if (raster) for ((index, page) in pages.withIndex()) {
                progress("Rendering and encoding page ${index + 1} of ${pages.size}")
                val dimensions = rasterPage(pdf, page, request, work.temp(), lowRam)
                work.add(request.name(name, if (request.originalNumber) page + 1 else index + 1), request.route.output,
                    dimensions, sourcePage = page + 1)
            } else {
                val access = requireNotNull(pdf.textAccess) { "The Android PDF renderer on this device cannot extract text." }
                if (request.route.engine in setOf(ConvertEngine.PDF_WORD, ConvertEngine.PDF_TABLE)) {
                    val converted = reconstructOffice(access, pages, work.temp(), request, progress)
                    work.add(request.name(name), request.route.output, preview = converted.preview)
                    work.note = converted.note
                    return
                }
                val temp = work.temp()
                var count = 0L
                var meaningful = false
                val html = request.route.output == PublicationFormat.HTML
                reserve(work.stage, MAX_TEXT_RESULT.toLong())
                temp.outputStream().use { file ->
                    fun write(text: String) {
                        val encoded = text.toByteArray(Charsets.UTF_8)
                        count += encoded.size
                        require(count <= MAX_TEXT_RESULT) { "The text output exceeds 8 MiB. Select fewer pages." }
                        file.write(encoded)
                    }
                    if (html) write("<!doctype html><html><head><meta charset=\"utf-8\"><meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'\"><title>PDF text</title></head><body>\n")
                    for ((index, page) in pages.withIndex()) {
                        progress("Extracting text from page ${index + 1} of ${pages.size}")
                        val text = collectPageText(access, page)
                        meaningful = meaningful || text.isNotBlank()
                        when (request.route.output) {
                            PublicationFormat.HTML -> write("<section${if (request.separators) " aria-label=\"Page ${page + 1}\"" else ""}><pre>${escapeHtml(text)}</pre></section>\n")
                            PublicationFormat.MARKDOWN -> {
                                if (request.separators && index != 0) write("\n\n---\n\n")
                                write(markdownLiteral(text) + "\n")
                            }
                            else -> {
                                if (index != 0) write(if (request.separators) "\n\u000c\n" else "\n\n")
                                write(text)
                            }
                        }
                    }
                    if (html) write("</body></html>\n")
                    file.fd.sync()
                }
                require(meaningful) { "No selectable text was found. Image-only pages require OCR." }
                // Reopen the complete artifact using a strict UTF-8 decoder.
                InputStreamReader(temp.inputStream(), Charsets.UTF_8.newDecoder()).use { reader ->
                    val buffer = CharArray(16_384)
                    while (reader.read(buffer) != -1) currentCoroutineContext().ensureActive()
                }
                work.add(request.name(name), request.route.output, pages = pages.size)
                work.note = "Basic text only. Reading order, tables and visual layout can differ from the PDF."
            }
        } finally { withContext(NonCancellable) { pdf.close() } }
    }

    private suspend fun checkPdfAccess(lease: PdfSourceLease, size: Long): StructuralReport =
        IsolatedStructuralEngine(context).use { engine ->
            engine.inspect(lease.descriptor, byteArrayOf(), deadlineSeconds(size)).requireSuccess().also {
                if (it.features and ENCRYPTED != 0) fail(StructuralError.UNSUPPORTED_SECURITY)
            }
        }

    private suspend fun embeddedOutputs(work: Work, lease: PdfSourceLease, name: String, sourceBytes: Long,
        request: ConversionRequest, pageCount: Int) {
        val bundle = File(work.stage, "embedded.part").also { check(it.createNewFile()) }
        reserve(work.stage, MAX_RESULT_BYTES)
        val report = IsolatedStructuralEngine(context).use { engine ->
            val pages = request.pages(pageCount, false)
            ParcelFileDescriptor.open(bundle, ParcelFileDescriptor.MODE_READ_WRITE).use { target ->
                engine.extractImages(lease.descriptor, target, pages, request.minImageEdge, request.uniqueImages,
                    deadlineSeconds(sourceBytes)).requireSuccess()
            }
        }
        require(bundle.length() in 8..MAX_RESULT_BYTES)
        val count = checkNotNull(report.images).images
        require(count in 1..MAX_OUTPUTS) { "No supported standalone JPEGs were found in the selected pages." }
        DataInputStream(bundle.inputStream().buffered()).use { stream ->
            check(stream.readInt() == 0x50444349)
            for (index in 0 until count) {
                currentCoroutineContext().ensureActive()
                var length = stream.readInt()
                val page = stream.readInt() + 1
                val width = stream.readInt()
                val height = stream.readInt()
                check(length in 4..16_777_216 && width in 1..12_000 && height in 1..12_000 && page in 1..report.pages)
                val reencode = request.route.output != PublicationFormat.JPEG
                val file = if (reencode) File(work.stage, "embedded-source.part") else work.temp()
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (length > 0) {
                        currentCoroutineContext().ensureActive()
                        val chunk = minOf(length, buffer.size)
                        stream.readFully(buffer, 0, chunk)
                        output.write(buffer, 0, chunk)
                        length -= chunk
                    }
                    output.fd.sync()
                }
                verifyImage(file, width, height, PublicationFormat.JPEG)
                if (reencode) {
                    require(width.toLong() * height <= if (lowRam) 4_000_000 else 12_000_000) {
                        "An embedded image exceeds the re-encoding memory budget. Try original JPEG extraction."
                    }
                    val bitmap = checkNotNull(BitmapFactory.decodeFile(file.path))
                    try { writeConvertedBitmap(bitmap, work.temp(), request) } finally { bitmap.recycle(); file.delete() }
                    verifyImage(work.temp(), width, height, request.route.output)
                }
                work.add(request.name(name, index + 1), request.route.output, width to height, sourcePage = page)
            }
            check(stream.readInt() == 0 && stream.read() == -1)
        }
        val info = checkNotNull(report.images)
        val format = if (request.route.output == PublicationFormat.JPEG) "Original JPEG bytes." else "Re-encoded supported embedded JPEGs."
        work.note = "$format Skipped ${info.skipped} unsupported resources or pages and ${info.deduplicated} repeats."
    }

    private suspend fun verifyPdf(file: File, expected: List<Paper>) = privateRead(file) { descriptor ->
        val pdf = IsolatedPdfEngine(context).open(PdfSourceLease(descriptor), null)
        try {
            check(pdf.pageCount == expected.size)
            for ((index, paper) in expected.withIndex()) {
                val actual = pdf.geometry(index)
                check(actual.widthPoints == paper.width && actual.heightPoints == paper.height)
                if (index == 0 || index == expected.size / 2 || index == expected.lastIndex) {
                    val bitmap = pdf.render(index, RenderRegion.fit(actual, 128, 128))
                    bitmap.recycle()
                }
            }
        } finally { withContext(NonCancellable) { pdf.close() } }
    }

    companion object { private val mutex = Mutex() }
}
