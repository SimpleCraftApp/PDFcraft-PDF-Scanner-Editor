package com.simplecraft.pdfcraft.conversion

import android.content.Context
import androidx.core.content.FileProvider
import com.simplecraft.pdfcraft.reader.PlatformPath
import com.simplecraft.pdfcraft.reader.currentPlatformPath
import com.simplecraft.pdfcraft.structural.MAX_BYTES
import com.simplecraft.pdfcraft.structural.fingerprint
import com.simplecraft.pdfcraft.structural.privateRead
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.UUID
import kotlin.system.measureTimeMillis

internal suspend fun verifyOffice(context: Context, fixtures: Context, retain: Boolean): String = withTimeout(180_000) {
    val root = File(context.filesDir, "documents")
    val sourceDir = File(root, "office-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
    val published = ArrayList<ConversionResult>()
    val reviewed = File(context.cacheDir, "office-independent")
    if (retain) {
        if (!reviewed.isDirectory) check(reviewed.mkdirs())
        for (name in listOf("word.pdf", "sheet.pdf", "deck.pdf", "csv.pdf", "csv.xlsx", "sheet.csv", "visual.pptx",
            "editable.docx", "table.xlsx", "table.csv", "reviewed.xlsx")) File(reviewed, name).delete()
    }
    val transaction = ConversionTransaction(context)
    val metrics = ArrayList<String>()
    fun source(file: File) = ConversionInput(FileProvider.getUriForFile(context, "${context.packageName}.documents", file), file.name)
    suspend fun run(name: String, outputName: String, request: ConversionRequest): ConversionResult {
        val input = File(sourceDir, name)
        val before = privateRead(input) { fingerprint(it, MAX_BYTES) }
        lateinit var result: ConversionResult
        val elapsed = measureTimeMillis { result = transaction.execute(listOf(source(input)), request) {} }
        val output = result.files.single()
        published += result
        check(output.format == request.route.output)
        check(privateRead(output.file) { fingerprint(it, MAX_BYTES) } == output.hash)
        check(privateRead(input) { fingerprint(it, MAX_BYTES) } == before)
        if (retain) output.file.copyTo(File(reviewed, outputName))
        metrics += "$outputName=${output.hash.bytes}B/${elapsed}ms"
        return result
    }
    try {
        for (name in listOf("notes.docx", "totals.xlsx", "values.csv", "deck.pptx", "table.pdf")) {
            fixtures.assets.open("office/$name").use { input -> File(sourceDir, name).outputStream().use { input.copyTo(it) } }
        }
        run("notes.docx", "word.pdf", ConversionRequest(ConversionRoute.WORD_PDF))
        check(transaction.inspectOffice(source(File(sourceDir, "notes.docx")), ConversionRequest(ConversionRoute.WORD_PDF)).startsWith("DOCX"))
        val sheet = run("totals.xlsx", "sheet.pdf", ConversionRequest(ConversionRoute.SHEET_PDF, officeHeaders = true))
        check(sheet.note.orEmpty().contains("cached values"))
        run("deck.pptx", "deck.pdf", ConversionRequest(ConversionRoute.SLIDES_PDF))
        run("values.csv", "csv.pdf", ConversionRequest(ConversionRoute.CSV_PDF))
        run("values.csv", "csv.xlsx", ConversionRequest(ConversionRoute.CSV_SHEET))
        run("totals.xlsx", "sheet.csv", ConversionRequest(ConversionRoute.SHEET_CSV))
        run("table.pdf", "visual.pptx", ConversionRequest(ConversionRoute.PDF_SLIDES, dpi = 72))
        if (currentPlatformPath() != PlatformPath.CLASSIC) {
            run("table.pdf", "editable.docx", ConversionRequest(ConversionRoute.PDF_WORD))
            val range = ConversionRequest(ConversionRoute.PDF_SHEET, pageMode = SelectionMode.RANGE, ranges = "1")
            run("table.pdf", "table.xlsx", range)
            run("table.pdf", "table.csv", range.copy(route = ConversionRoute.PDF_CSV))
            val pdf = source(File(sourceDir, "table.pdf"))
            val review = transaction.reviewTables(pdf, range) {}
            val edited = review.tables.single().let { table ->
                table.copy(rows = table.rows.dropLast(1).mapIndexed { index, row ->
                    if (index == 1) listOf(OfficeCell("Pune reviewed")) + row.drop(1) else row
                })
            }
            val editedResult = transaction.execute(listOf(pdf), range, review.copy(tables = listOf(edited))) {}
            published += editedResult
            check(editedResult.files.single().previewText.orEmpty().contains("Pune reviewed"))
            if (retain) editedResult.files.single().file.copyTo(File(reviewed, "reviewed.xlsx"))
            val ambiguous = runCatching {
                transaction.execute(listOf(source(File(sourceDir, "table.pdf"))), range.copy(ranges = "2")) {}
            }
            check(ambiguous.exceptionOrNull() is IllegalArgumentException)
        }
        val wrongType = runCatching {
            transaction.execute(listOf(source(File(sourceDir, "deck.pptx"))), ConversionRequest(ConversionRoute.WORD_PDF)) {}
        }
        check(wrongType.exceptionOrNull() is IllegalArgumentException)
        val cancelled = runCatching {
            transaction.execute(listOf(source(File(sourceDir, "notes.docx"))), ConversionRequest(ConversionRoute.WORD_PDF)) {
                if (it.startsWith("Rechecking")) throw CancellationException("Cancel before publication")
            }
        }
        check(cancelled.exceptionOrNull() is CancellationException)
        "${metrics.joinToString(" ")} | Wrong-format and cancellation checks passed."
    } finally {
        published.forEach { it.files.single().file.parentFile?.deleteRecursively() }
        sourceDir.deleteRecursively()
    }
}
