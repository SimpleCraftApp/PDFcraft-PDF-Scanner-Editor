package com.simplecraft.pdfcraft.ocr

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import com.simplecraft.pdfcraft.conversion.ConversionRequest
import com.simplecraft.pdfcraft.conversion.ConversionRoute
import com.simplecraft.pdfcraft.conversion.OfficeFormat
import com.simplecraft.pdfcraft.conversion.OfficePackage
import com.simplecraft.pdfcraft.conversion.OfficeSheet
import com.simplecraft.pdfcraft.conversion.SelectionMode
import com.simplecraft.pdfcraft.conversion.extractAlignedTable
import com.simplecraft.pdfcraft.conversion.csvCellValue
import com.simplecraft.pdfcraft.conversion.readCsv
import com.simplecraft.pdfcraft.conversion.readWorkbook
import com.simplecraft.pdfcraft.conversion.readWord
import com.simplecraft.pdfcraft.conversion.writeCsv
import com.simplecraft.pdfcraft.conversion.writeEditableWord
import com.simplecraft.pdfcraft.conversion.writeEditableWorkbook
import com.simplecraft.pdfcraft.reader.IsolatedPdfEngine
import com.simplecraft.pdfcraft.reader.PdfSourceLease
import com.simplecraft.pdfcraft.reader.RenderRegion
import com.simplecraft.pdfcraft.structural.Artifact
import com.simplecraft.pdfcraft.structural.ENCRYPTED
import com.simplecraft.pdfcraft.structural.Fingerprint
import com.simplecraft.pdfcraft.structural.ImageFit
import com.simplecraft.pdfcraft.structural.ImagePlacement
import com.simplecraft.pdfcraft.structural.MAX_BYTES
import com.simplecraft.pdfcraft.structural.MAX_IMAGE_BYTES
import com.simplecraft.pdfcraft.structural.OcrLayer
import com.simplecraft.pdfcraft.structural.OcrLayerWord
import com.simplecraft.pdfcraft.structural.Operation
import com.simplecraft.pdfcraft.structural.OutputDestination
import com.simplecraft.pdfcraft.structural.Paper
import com.simplecraft.pdfcraft.structural.PdfImage
import com.simplecraft.pdfcraft.structural.PublicationFormat
import com.simplecraft.pdfcraft.structural.SIGNATURE
import com.simplecraft.pdfcraft.structural.StructuralInput
import com.simplecraft.pdfcraft.structural.StructuralTransaction
import com.simplecraft.pdfcraft.structural.decodePageImage
import com.simplecraft.pdfcraft.structural.fingerprint
import com.simplecraft.pdfcraft.structural.imageSnapshot
import com.simplecraft.pdfcraft.structural.privateRead
import com.simplecraft.pdfcraft.structural.reserve
import com.simplecraft.pdfcraft.structural.writeImageDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal data class OcrSource(val uri: Uri, val name: String, val pdf: Boolean)
internal data class OcrResult(val source: OcrSource, val hash: Fingerprint, val pages: List<OcrPage>, val restricted: Boolean)
internal data class OcrOptions(val languages: String, val orientation: Int = 0, val contrast: Boolean = false,
    val selection: SelectionMode = SelectionMode.ALL, val ranges: String = "", val skipExisting: Boolean = true)
internal enum class OcrExport(val label: String, val format: PublicationFormat) {
    SEARCHABLE("Searchable PDF", PublicationFormat.PDF), TEXT("Plain text", PublicationFormat.TEXT),
    MARKDOWN("Markdown", PublicationFormat.MARKDOWN), HTML("HTML", PublicationFormat.HTML),
    WORD("Editable DOCX", PublicationFormat.DOCX), TABLE_XLSX("Aligned tables in XLSX", PublicationFormat.XLSX),
    TABLE_CSV("Aligned table in CSV", PublicationFormat.CSV),
}

internal class OcrJobs(private val context: Context) {
    private val transaction = StructuralTransaction(context)
    private val models = OcrModels(context)
    private fun authorized(uri: Uri) = uri.authority == context.packageName + ".documents" ||
        context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
    private fun input(source: OcrSource) = StructuralInput.granted(context, source.uri) { authorized(source.uri) }

    suspend fun recognize(sources: List<OcrSource>, options: OcrOptions, progress: (String) -> Unit): List<OcrResult> = inStage { directory ->
        require(sources.size in 1..4 && sources.distinctBy(OcrSource::uri).size == sources.size)
        require(options.orientation in OCR_ORIENTATIONS)
        models.bundled()
        require(models.qualifiedLanguages(options.languages)) { "Install or select a qualified language model." }
        var budget = OCR_PAGES
        OcrConnection(context).use { connection ->
            sources.mapIndexed { document, source ->
                val original = input(source)
                if (source.pdf) {
                    val (hash, report) = transaction.snapshot(original)
                    require(report.features and ENCRYPTED == 0) { "Encrypted PDFs are unavailable for OCR." }
                    val selected = ConversionRequest(ConversionRoute.PDF_TXT, pageMode = options.selection,
                        ranges = options.ranges).pages(report.pages, false)
                    require(selected.size <= budget) { "Select up to 16 pages across the batch." }
                    budget -= selected.size
                    val results = transaction.acquire(original).use { lease ->
                        require(fingerprint(lease.descriptor, MAX_BYTES) == hash) { "The source changed." }
                        val reader = IsolatedPdfEngine(context).open(lease, null)
                        try {
                            selected.map { index ->
                                progress("Document " + (document + 1) + " · page " + (index + 1))
                                currentCoroutineContext().ensureActive()
                                val text = reader.textAccess?.textChunk(index, 0)?.text
                                val existing = text?.any(Char::isLetterOrDigit) == true
                                if (options.skipExisting && existing) OcrPage(index, OcrRasterResult(0, emptyList()), true)
                                else {
                                    val page = reader.geometry(index)
                                    val width = (page.widthPoints * 200L / 72).coerceIn(1, OCR_EDGE.toLong()).toInt()
                                    val height = (page.heightPoints * 200L / 72).coerceIn(1, OCR_EDGE.toLong()).toInt()
                                    val bitmap = reader.render(index, RenderRegion.fit(page, width, height))
                                    OcrPage(index, recognizeRaster(connection, bitmap, directory, options), existing)
                                }
                            }
                        } finally { withContext(NonCancellable) { reader.close() } }.also {
                            lease.checkAccess()
                            require(fingerprint(lease.descriptor, MAX_BYTES) == hash) { "The source changed." }
                        }
                    }
                    OcrResult(source, hash, results, report.features and SIGNATURE != 0)
                } else {
                    require(budget-- > 0) { "Select up to 16 pages across the batch." }
                    progress("Image " + (document + 1))
                    transaction.acquire(original, image = true).use { lease ->
                        val hash = fingerprint(lease.descriptor, MAX_IMAGE_BYTES)
                        val file = imageSnapshot(lease.descriptor, File(directory, "source.image"), hash)
                        val result = try { recognizeRaster(connection, decodePageImage(file, OCR_EDGE).bitmap, directory, options) }
                        finally { file.delete() }
                        lease.checkAccess()
                        require(fingerprint(lease.descriptor, MAX_IMAGE_BYTES) == hash) { "The source image changed." }
                        OcrResult(source, hash, listOf(OcrPage(0, result)), false)
                    }
                }
            }
        }
    }

    suspend fun export(result: OcrResult, corrections: Map<Int, String>, export: OcrExport, name: String,
        destination: OutputDestination): List<Uri> = inStage { directory ->
        val original = input(result.source)
        verifySource(result)
        val recognized = result.pages.map { page -> page to (corrections[page.index] ?: page.recognized.text) }
        val paragraphs = recognized.flatMap { (_, text) -> text.lines().filter(String::isNotBlank) }
        require(paragraphs.isNotEmpty()) { "There is no recognised text to export." }
        require(paragraphs.sumOf(String::length) <= 200_000) { "Text exceeds the export budget." }
        val filename = name + export.format.extension
        if (export == OcrExport.SEARCHABLE) {
            require(!result.restricted) { "Signed PDFs are unavailable for searchable-copy export." }
            val layers = recognized.filter { (p, _) -> !p.existingText && p.recognized.words.isNotEmpty() }.map { (p, text) ->
                val words = correctedWords(p, text)
                OcrLayer(p.index, p.recognized.rotation, words.mapIndexed { index, word ->
                    val boundary = if (words.getOrNull(index + 1)?.line == word.line && word.text.length < 160) " " else ""
                    OcrLayerWord(word.left, word.top, word.right, word.bottom, word.text + boundary)
                })
            }
            require(layers.isNotEmpty()) { "No image-only pages with recognised text were selected." }
            val prepared = if (result.source.pdf) original.expecting(result.hash)
            else {
                val imagePdf = File(directory, "image.pdf")
                transaction.acquire(original, image = true).use { lease ->
                    val source = imageSnapshot(lease.descriptor, File(directory, "source.image"), result.hash)
                    writeImageDocument(imagePdf, 1) {
                        val bitmap = decodePageImage(source, OCR_EDGE).bitmap
                        val paper = Paper(bitmap.width, bitmap.height)
                        if (!paper.valid()) {
                            bitmap.recycle()
                            error("The source image is too small for a searchable copy.")
                        }
                        PdfImage(bitmap, ImagePlacement(paper, 0, ImageFit.FIT))
                    }
                    lease.checkAccess()
                }
                StructuralInput({ AssetFileDescriptor(ParcelFileDescriptor.open(imagePdf, ParcelFileDescriptor.MODE_READ_ONLY),
                    0, imagePdf.length()) }, { authorized(result.source.uri) })
            }
            val checked = object : OutputDestination {
                override suspend fun publish(id: UUID, names: List<String>, artifacts: List<Artifact>, inputUris: List<Uri>,
                    sources: List<ParcelFileDescriptor>, phase: (com.simplecraft.pdfcraft.structural.Phase) -> Unit): List<Uri> {
                    verifyLayer(artifacts.single().file, layers)
                    verifySource(result)
                    return destination.publish(id, names, artifacts, listOf(result.source.uri), sources, phase)
                }
            }
            transaction.execute(listOf(prepared), Operation.AddOcrLayer(layers), listOf(filename), byteArrayOf(), checked).outputs
        } else {
            val file = File(directory, "result.part")
            when (export) {
                OcrExport.TEXT -> file.writeText(recognized.filter { it.second.isNotBlank() }.joinToString("\n\n") { it.second })
                OcrExport.MARKDOWN -> file.writeText(recognized.filter { it.second.isNotBlank() }.joinToString("\n\n") {
                    "## Page " + (it.first.index + 1) + "\n\n" + escapeMarkdown(it.second)
                })
                OcrExport.HTML -> file.writeText("<!doctype html>\n<meta charset=\"utf-8\">\n<title>Recognised text</title>\n" +
                    recognized.filter { it.second.isNotBlank() }.joinToString("\n") {
                        "<section><h2>Page " + (it.first.index + 1) + "</h2><pre>" + html(it.second) + "</pre></section>"
                    })
                OcrExport.WORD -> {
                    writeEditableWord(file, paragraphs)
                    require(readWord(OfficePackage.read(file, OfficeFormat.DOCX)).paragraphs == paragraphs)
                }
                OcrExport.TABLE_XLSX, OcrExport.TABLE_CSV -> {
                    val sheets = recognized.mapNotNull { (page, text) ->
                        if (page.recognized.words.isEmpty() || page.recognized.rotation != 0) null else {
                            // Raster word boxes vary with glyph silhouettes even on a shared baseline.
                            val table = extractAlignedTable(correctedWords(page, text).map(OcrWord::positioned),
                                lineTolerance = 6f, columnTolerance = 8f, rowGap = 46f)
                            table?.let { OfficeSheet("Page " + (page.index + 1), it) }
                        }
                    }
                    require(sheets.isNotEmpty()) { "No confidently aligned text table was found." }
                    if (export == OcrExport.TABLE_XLSX) {
                        writeEditableWorkbook(file, sheets)
                        require(readWorkbook(OfficePackage.read(file, OfficeFormat.XLSX)).sheets == sheets)
                    } else {
                        require(sheets.size == 1) { "Choose a single table page for CSV or export XLSX." }
                        writeCsv(file, sheets.single().rows, ',')
                        require(readCsv(file.readText(), ',').map { row -> row.map { it.text } } ==
                            sheets.single().rows.map { row -> row.map { csvCellValue(it).first } })
                    }
                }
                OcrExport.SEARCHABLE -> error("Searchable PDF uses the structural writer.")
            }
            file.outputStreamAppendSync()
            val artifact = privateRead(file) { Artifact(file, fingerprint(it, 16L * 1024 * 1024)) }
            transaction.acquire(original, image = !result.source.pdf).use { lease ->
                lease.checkAccess()
                require(fingerprint(lease.descriptor, if (result.source.pdf) MAX_BYTES else MAX_IMAGE_BYTES) == result.hash) {
                    "The source changed after recognition."
                }
                destination.publish(UUID.randomUUID(), listOf(filename), listOf(artifact), listOf(result.source.uri), listOf(lease.descriptor)) {}
            }
        }
    }

    private suspend fun verifySource(result: OcrResult) {
        transaction.acquire(input(result.source), image = !result.source.pdf).use { lease ->
            lease.checkAccess()
            require(fingerprint(lease.descriptor, if (result.source.pdf) MAX_BYTES else MAX_IMAGE_BYTES) == result.hash) {
                "The source changed after recognition."
            }
        }
    }

    suspend fun preview(result: OcrResult, page: Int): Bitmap = inStage { directory ->
        val source = input(result.source)
        transaction.acquire(source, image = !result.source.pdf).use { lease ->
            val maxBytes = if (result.source.pdf) MAX_BYTES else MAX_IMAGE_BYTES
            require(fingerprint(lease.descriptor, maxBytes) == result.hash) { "The source changed after recognition." }
            if (result.source.pdf) {
                val pdf = IsolatedPdfEngine(context).open(lease, null)
                try { pdf.render(page, RenderRegion.fit(pdf.geometry(page), 760, 760)) }
                finally { withContext(NonCancellable) { pdf.close() } }
            } else {
                val image = imageSnapshot(lease.descriptor, File(directory, "preview.image"), result.hash)
                decodePageImage(image, 760).bitmap
            }
        }
    }

    private suspend fun verifyLayer(file: File, layers: List<OcrLayer>) {
        PdfSourceLease(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { lease ->
            val reader = IsolatedPdfEngine(context).open(lease, null)
            try {
                val text = reader.textAccess ?: return
                for (layer in layers) {
                    val extracted = text.textChunk(layer.page, 0).text
                    val expected = layer.words.take(4).map { it.text.trim() }
                    require(expected.any(extracted::contains)) { "The platform reader could not reopen the OCR text layer." }
                }
            } finally { withContext(NonCancellable) { reader.close() } }
        }
    }

    private suspend fun recognizeRaster(worker: OcrConnection, bitmap: Bitmap, directory: File,
        options: OcrOptions): OcrRasterResult {
        val staged = File(directory, "raster.png")
        try {
            staged.outputStream().use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
            }
        } finally { bitmap.recycle() }
        try {
            return privateRead(staged) { worker.recognize(it, options.languages, options.orientation, options.contrast) }
        } finally { staged.delete() }
    }

    private suspend fun <T> inStage(work: suspend (File) -> T): T {
        active.lock()
        val root = File(context.cacheDir, "ocr-stage")
        val stage = File(root, UUID.randomUUID().toString())
        try {
            return withContext(Dispatchers.IO) {
                check(root.isDirectory || root.mkdirs())
                reserve(root)
                root.listFiles()?.filter {
                    it.isDirectory && it.lastModified() < System.currentTimeMillis() - 86_400_000L &&
                        runCatching { UUID.fromString(it.name) }.isSuccess
                }?.forEach(File::deleteRecursively)
                check(stage.mkdir())
                work(stage)
            }
        } finally {
            try { withContext(NonCancellable + Dispatchers.IO) { stage.deleteRecursively() } }
            finally { active.unlock() }
        }
    }

    companion object { private val active = Mutex() }
}

internal fun correctedWords(page: OcrPage, text: String): List<OcrWord> {
    if (page.recognized.text == text) return page.recognized.words
    val tokens = text.trim().split(Regex("[\\s\\p{Z}]+")).filter(String::isNotEmpty)
    require(tokens.size == page.recognized.words.size) {
        "Searchable PDF and table export need one corrected word per recognised box. Use text or DOCX for reflowed edits."
    }
    return page.recognized.words.zip(tokens) { word, token -> word.copy(text = token).also { require(it.valid()) } }
}

private fun File.outputStreamAppendSync() = java.io.FileOutputStream(this, true).use { it.fd.sync() }

private fun escapeMarkdown(value: String) = buildString {
    value.forEach { character ->
        if (character in "\\`*_{}[]<>()#+-.!|>") append('\\')
        append(character)
    }
}

private fun html(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
