package com.simplecraft.pdfcraft.conversion

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import com.simplecraft.pdfcraft.reader.PlatformPath
import com.simplecraft.pdfcraft.reader.currentPlatformPath
import com.simplecraft.pdfcraft.structural.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.UUID
import kotlin.system.measureTimeMillis

internal suspend fun verifyConversion(context: Context, fixtures: Context): String = withTimeout(180_000) {
    val root = File(context.filesDir, "documents")
    val sourceDir = File(root, "conversion-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
    val results = ArrayList<ConversionResult>()
    val converter = ConversionTransaction(context)
    fun input(file: File) = ConversionInput(FileProvider.getUriForFile(context, "${context.packageName}.documents", file), file.name)
    val metrics = ArrayList<String>()
    suspend fun run(files: List<File>, settings: ConversionRequest): ConversionResult {
        val start = files.map { privateRead(it) { fd -> fingerprint(fd, MAX_BYTES) } }
        lateinit var result: ConversionResult
        val milliseconds = measureTimeMillis { result = converter.execute(files.map(::input), settings) {} }
        results += result
        check(files.map { privateRead(it) { fd -> fingerprint(fd, MAX_BYTES) } } == start)
        for (file in result.files) check(privateRead(file.file) { fingerprint(it, MAX_BYTES) } == file.hash)
        metrics += "${settings.route}=${result.files.sumOf { it.hash.bytes }}B/${milliseconds}ms"
        return result
    }
    try {
        val first = File(sourceDir, "Red.png")
        val other = File(sourceDir, "Blue.jpg")
        fun photo(file: File, color: Int, format: Bitmap.CompressFormat) {
            val bitmap = createBitmap(120, 100).apply { eraseColor(color) }
            try { file.outputStream().use { check(bitmap.compress(format, 91, it)) } } finally { bitmap.recycle() }
        }
        photo(first, Color.RED, Bitmap.CompressFormat.PNG)
        photo(other, Color.BLUE, Bitmap.CompressFormat.JPEG)
        val imageRequest = ConversionRequest(ConversionRoute.IMAGES, margin = 0)
        val combined = run(listOf(first, other), imageRequest.copy(lossless = true)).files.single()
        check(combined.pages == 2)
        val separate = run(listOf(first, other), imageRequest.copy(grouping = ImageGrouping.SEPARATE))
        check(separate.files.size == 2 && separate.files.all { it.pages == 1 })
        val contact = run(listOf(first, other), imageRequest.copy(grouping = ImageGrouping.CONTACT, columns = 2, rows = 1,
            captions = true, paper = ConvertPaper.A4)).files.single()
        check(contact.pages == 1)
        for (route in listOf(ConversionRoute.PDF_JPEG, ConversionRoute.PDF_PNG, ConversionRoute.PDF_WEBP)) {
            val raster = run(listOf(combined.file), ConversionRequest(route, SelectionMode.RANGE,
                "2, 1", dpi = 144, lossless = true)).files
            check(raster.map { it.sourcePage } == listOf(2, 1) && raster.all { it.dimensions == 240 to 200 })
        }
        val baseline = File(sourceDir, "Embedded.pdf")
        fixtures.assets.open("conversion/baseline-jpeg.pdf").use { buffer -> baseline.outputStream().use { buffer.copyTo(it) } }
        val images = run(listOf(baseline), ConversionRequest(ConversionRoute.EMBEDDED)).files
        check(images.single().dimensions == 180 to 120)
        check(images.single().hash.sha256 == "3615fa9a098d7b165a3e8fc7bb5c5e77c41091c62d488cc344e57a93a3345bad")
        for (route in listOf(ConversionRoute.EMBEDDED_PNG, ConversionRoute.EMBEDDED_WEBP)) {
            val imagesConverted = run(listOf(baseline), ConversionRequest(route, lossless = true)).files
            check(imagesConverted.single().dimensions == 180 to 120)
        }
        val text = File(sourceDir, "Search.txt").apply { writeText("Searchable conversion text\nOffice qualification") }
        val plain = run(listOf(text), ConversionRequest(ConversionRoute.TXT)).files.single()
        check(plain.pages == 1)
        val markdown = File(sourceDir, "Terms.md").apply { writeText("# Heading\n\nA **bold** phrase.") }
        val html = File(sourceDir, "Notes.html").apply { writeText("<p>Local HTML paragraph</p><img src='ignored.png'>") }
        run(listOf(markdown), ConversionRequest(ConversionRoute.MARKDOWN))
        run(listOf(html), ConversionRequest(ConversionRoute.HTML))
        if (currentPlatformPath() != PlatformPath.CLASSIC) {
            for (route in listOf(ConversionRoute.PDF_TXT, ConversionRoute.PDF_MD, ConversionRoute.PDF_HTML)) {
                val exported = run(listOf(plain.file), ConversionRequest(route)).files.single()
                val writtenText = exported.file.readText()
                check("Searchable conversion text" in writtenText && "Office qualification" in writtenText)
            }
        }
        val active = File(root, "Converted").listFiles()?.size
        try {
            converter.execute(listOf(input(combined.file)), ConversionRequest(ConversionRoute.PDF_PNG)) { phase ->
                if (phase.startsWith("Rendering")) throw CancellationException("Cancel before the first page")
            }
            error("Expected cancellation")
        } catch (_: CancellationException) { check(File(root, "Converted").listFiles()?.size == active) }
        metrics.joinToString(" ")
    } finally {
        results.forEach { result -> result.files.first().file.parentFile?.deleteRecursively() }
        sourceDir.deleteRecursively()
    }
}
