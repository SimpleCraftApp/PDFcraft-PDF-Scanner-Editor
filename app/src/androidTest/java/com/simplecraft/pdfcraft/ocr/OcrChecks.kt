package com.simplecraft.pdfcraft.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import com.simplecraft.pdfcraft.BuildConfig
import com.simplecraft.pdfcraft.conversion.SelectionMode
import com.simplecraft.pdfcraft.conversion.readCsv
import com.simplecraft.pdfcraft.reader.IsolatedPdfEngine
import com.simplecraft.pdfcraft.reader.PdfSourceLease
import com.simplecraft.pdfcraft.structural.PrivateDestination
import com.simplecraft.pdfcraft.structural.StructuralException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.system.measureTimeMillis

internal suspend fun verifyOcr(context: Context, fixtures: Context, retain: Boolean): String = withTimeout(220_000) {
    check(BuildConfig.OCR_TOOLS)
    val root = File(context.filesDir, "documents/ocr-test-" + UUID.randomUUID()).apply { check(mkdirs()) }
    val output = File(context.cacheDir, "ocr-test-" + UUID.randomUUID())
    val evidence = JSONObject()
    val metrics = JSONArray()
    val models = OcrModels(context)
    val existingModels = withContext(Dispatchers.IO) { ocrModels.filter(models::installed).map(OcrModel::id) }
    val job = OcrJobs(context)
    fun placed(name: String) = File(root, name).apply {
        fixtures.assets.open("ocr/" + name).use { from -> outputStream().use { from.copyTo(it) } }
    }
    fun uri(file: File): Uri = FileProvider.getUriForFile(context, context.packageName + ".documents", file)
    fun source(file: File) = OcrSource(uri(file), file.name, file.extension == "pdf")
    val english = "The quick brown fox jumps over the lazy dog.\nOffline recognition preserves your document.\nInvoice 1042 is due on 15 June."
    val french = "Les élèves préparent le déjeuner.\nLe café coûte cinq euros.\nBonjour à tous les voyageurs."
    val hindi = "यह एक परीक्षण दस्तावेज है।\nकृपया अपना नाम लिखें।\nभारत में आपका स्वागत है।"
    try {
        withContext(Dispatchers.IO) {
            models.bundled()
            for (model in ocrModels.drop(1)) {
                val file = placed(model.id + ".traineddata")
                models.import(model, uri(file))
                check(models.installed(model))
            }
            val bad = File(root, "invalid.traineddata").apply { writeText("test") }
            check(runCatching { models.import(ocrModels[1], uri(bad)) }.isFailure && models.installed(ocrModels[1]))
        }
        suspend fun recognize(label: String, file: File, expected: String, options: OcrOptions, maximum: Double): OcrResult {
            lateinit var result: OcrResult
            val elapsed = measureTimeMillis { result = job.recognize(listOf(source(file)), options) {}.single() }
            val page = result.pages.first()
            val actual = page.recognized.text
            val cer = distance(expected.toList(), actual.toList()).toDouble() / expected.length
            val words = expected.split(Regex("\\s+"))
            val wer = distance(words, actual.split(Regex("\\s+"))).toDouble() / words.size
            check(page.recognized.words.isNotEmpty() && page.recognized.words.all(OcrWord::valid)) { label + " has invalid word geometry" }
            check(cer <= maximum) { label + " CER " + cer + ", actual: " + actual }
            metrics.put(JSONObject().put("fixture", label).put("elapsedMs", elapsed).put("cer", cer).put("wer", wer)
                .put("boxes", page.recognized.words.size).put("orientation", page.recognized.rotation)
                .put("actual", actual))
            return result
        }

        recognize("English raster", placed("english.png"), english, OcrOptions("eng"), .10)
        val rotated = recognize("Rotated English", placed("rotated.png"), english, OcrOptions("eng", -1), .15)
        check(rotated.pages.single().recognized.rotation == 90)
        recognize("French raster", placed("french.png"), french, OcrOptions("fra", contrast = true), .18)
        val hindiFile = File(root, "hindi.png")
        drawHindi(hindiFile, hindi)
        recognize("Hindi raster", hindiFile, hindi, OcrOptions("hin+eng"), .30)
        val mixedFile = File(root, "mixed.png")
        val mixed = "Reference number 1042.\n" + hindi.lines().first() + "\nInvoice payable in June."
        drawHindi(mixedFile, mixed)
        recognize("Mixed Hindi and English", mixedFile, mixed, OcrOptions("eng+hin"), .30)
        val sourcePdf = placed("scan.pdf")
        val before = sourcePdf.readBytes()
        val result = recognize("Scanned PDF page", sourcePdf, english, OcrOptions("eng", selection = SelectionMode.RANGE, ranges = "1"), .10)
        val pdf = PrivateDestination(context, output)
        val pages = result.pages.single()
        val words = pages.recognized.words
        check(words.any { it.text.equals("quick", true) && it.top in 900..2200 && it.left in 1000..3200 })
        var exported: List<Uri> = emptyList()
        val exportMs = measureTimeMillis {
            exported = job.export(result, emptyMap(), OcrExport.SEARCHABLE, "searchable", pdf)
        }
        val copy = File(checkNotNull(exported.single().path))
        check(copy.isFile && sourcePdf.readBytes().contentEquals(before))
        val searchablePage = PdfSourceLease(android.os.ParcelFileDescriptor.open(copy,
            android.os.ParcelFileDescriptor.MODE_READ_ONLY))
        searchablePage.use { lease ->
            val reader = IsolatedPdfEngine(context).open(lease, null)
            try {
                check(reader.pageCount == 2)
                val text = reader.textAccess?.textChunk(0, 0)?.text
                if (text != null) check("quick" in text.lowercase()) { "Framework text extraction failed. " + text }
                evidence.put("platformText", text ?: JSONObject.NULL)
            } finally { reader.close() }
        }
        val revised = pages.recognized.text.replace("Invoice", "Receipt")
        val corrected = mapOf(0 to revised)
        fun publisher(format: OcrExport) = PrivateDestination(context, output, format = format.format)
        val word = job.export(result, corrected, OcrExport.WORD, "revised", publisher(OcrExport.WORD))
        check(File(checkNotNull(word.single().path)).length() > 100)
        val plain = job.export(result, corrected, OcrExport.TEXT, "revised-text", publisher(OcrExport.TEXT))
        check(File(checkNotNull(plain.single().path)).readText().contains("Receipt"))
        for (format in listOf(OcrExport.HTML, OcrExport.MARKDOWN)) {
            val saved = job.export(result, corrected, format, "revised", publisher(format)).single()
            check(File(checkNotNull(saved.path)).readText().contains("Receipt"))
        }
        val tableFile = placed("table.png")
        val table = recognize("Aligned table", tableFile, "ITEM COUNT CODE\nPAPER 018 B30\nLABEL 021 C42\nTONER 014 D18",
            OcrOptions("eng"), .25)
        val csv = job.export(table, emptyMap(), OcrExport.TABLE_CSV, "ocr-table", publisher(OcrExport.TABLE_CSV))
        val csvValues = readCsv(File(checkNotNull(csv.single().path)).readText(), ',').map { row -> row.map { it.text } }
        check(csvValues == listOf(
            listOf("ITEM", "COUNT", "CODE"), listOf("PAPER", "018", "B30"),
            listOf("LABEL", "021", "C42"), listOf("TONER", "014", "D18"),
        )) { csvValues.toString() }
        val xlsx = job.export(table, emptyMap(), OcrExport.TABLE_XLSX, "ocr-table", publisher(OcrExport.TABLE_XLSX))
        check(File(checkNotNull(xlsx.single().path)).length() > 100)
        val imagePdf = job.export(table, emptyMap(), OcrExport.SEARCHABLE, "image-layer", pdf)
        check(File(checkNotNull(imagePdf.single().path)).length() > 100)
        check(runCatching {
            job.export(result, mapOf(0 to "Reflowed"), OcrExport.SEARCHABLE, "invalid", pdf)
        }.isFailure)
        val existing = result.copy(pages = listOf(pages.copy(index = 1)))
        check(runCatching { job.export(existing, emptyMap(), OcrExport.SEARCHABLE, "duplicate", pdf) }
            .exceptionOrNull() is StructuralException)
        if (retain) {
            copy.copyTo(File(context.cacheDir, "stage8-searchable.pdf"), overwrite = true)
            File(checkNotNull(xlsx.single().path)).copyTo(File(context.cacheDir, "stage8-table.xlsx"), overwrite = true)
        }
        evidence.put("recognition", metrics).put("exportMs", exportMs).put("bytes", copy.length())
            .put("sourcePreserved", true).put("duplicateRejected", true).put("editableExport", true)
            .put("tableExport", true).put("imageSearchable", true).toString()
    } finally {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            ocrModels.drop(1).filterNot { it.id in existingModels }.forEach { models.remove(it) }
            output.deleteRecursively()
            root.deleteRecursively()
        }
    }
}

private fun drawHindi(file: File, text: String) {
    val bitmap = createBitmap(1160, 650, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 54f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        text.lines().forEachIndexed { index, line -> canvas.drawText(line, 95f, 160f + 98 * index, paint) }
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    } finally { bitmap.recycle() }
}

private fun <T> distance(reference: List<T>, candidate: List<T>): Int {
    var previous = IntArray(candidate.size + 1) { it }
    for ((row, item) in reference.withIndex()) {
        val current = IntArray(candidate.size + 1)
        current[0] = row + 1
        candidate.forEachIndexed { col, actual ->
            current[col + 1] = minOf(previous[col + 1] + 1, current[col] + 1,
                previous[col] + if (item != actual) 1 else 0)
        }
        previous = current
    }
    return previous.last()
}
