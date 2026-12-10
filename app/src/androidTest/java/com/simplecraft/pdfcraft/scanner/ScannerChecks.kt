package com.simplecraft.pdfcraft.scanner

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.core.content.FileProvider
import com.simplecraft.pdfcraft.documents.AndroidDocumentProviders
import com.simplecraft.pdfcraft.documents.DocumentRepository
import com.simplecraft.pdfcraft.documents.SqliteDocumentStore
import com.simplecraft.pdfcraft.structural.Paper
import com.simplecraft.pdfcraft.structural.decodePageImage
import com.simplecraft.pdfcraft.structural.eligibleJpeg
import com.simplecraft.pdfcraft.structural.ImageFit
import com.simplecraft.pdfcraft.structural.ImagePlacement
import com.simplecraft.pdfcraft.structural.PublicationFormat
import com.simplecraft.pdfcraft.structural.TreeDestination
import com.simplecraft.pdfcraft.structural.Artifact
import com.simplecraft.pdfcraft.structural.fingerprint
import com.simplecraft.pdfcraft.structural.MAX_IMAGE_BYTES
import com.simplecraft.pdfcraft.structural.privateRead
import com.simplecraft.pdfcraft.structural.writeImagePage
import kotlinx.coroutines.*
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.security.MessageDigest
import java.util.UUID

internal suspend fun verifyScanner(context: Context): String = withTimeout(100_000) {
    withContext(Dispatchers.IO) {
        val id = UUID.randomUUID()
        val private = File(context.filesDir, "documents/scanner-test-$id").apply { check(mkdirs()) }
        val stage = File(context.noBackupFilesDir, "scanner-check-$id").apply { check(mkdir()) }
        val db = "scanner-check-$id.db"
        try {
            val chosen = chooseStreams(listOf(android.util.Size(640, 480)), listOf(android.util.Size(320, 240)),
                listOf(android.util.Size(640, 480), android.util.Size(1600, 1200), android.util.Size(8000, 6000)))
            check(chosen?.jpeg == android.util.Size(1600, 1200))
            check(chooseStreams(emptyList(), emptyList(), emptyList()) == null)
            fun hash(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).toList()
            val src = fixture(File(private, "generated.png"), Bitmap.CompressFormat.PNG)
            val jpeg = fixture(File(private, "generated.jpg"), Bitmap.CompressFormat.JPEG)
            val exif = orientedJpeg(jpeg, File(private, "oriented.jpg"))
            val rotated = decodePageImage(exif, 256)
            try { check(rotated.dimensions == Paper(320, 480)) } finally { rotated.bitmap.recycle() }
            check(eligibleJpeg(exif, 1000) == null)
            val jpegStream = eligibleJpeg(jpeg, 1000)
            check(jpegStream == null || (jpegStream.width == 480 && jpegStream.height == 320))
            fun uri(file: File) = FileProvider.getUriForFile(context, "${context.packageName}.documents", file)
            check(incomingImages(Intent(Intent.ACTION_SEND).apply { type = "image/png"; putExtra(Intent.EXTRA_STREAM, uri(src)) }) == emptyList<android.net.Uri>())
            val validIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"; putExtra(Intent.EXTRA_STREAM, uri(src)); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            check(incomingImages(validIntent) == listOf(uri(src)))
            val original = hash(src)
            val store = ScanDraftStore(context, stage)
            val added = store.import(ScanDraft(), uri(src), ScanMode.DOCUMENT)
            val page = added.pages.single()
            val detected = checkNotNull(page.detected)
            check(detected.tl.distance(Corner(86f / 480, 54f / 320)) < .065f)
            val manual = Quad(Corner(.17f, .18f), Corner(.81f, .12f), Corner(.87f, .85f), Corner(.20f, .88f))
            val modified = page.copy(crop = manual, turns = 1, enhancement = Enhancement.GRAY)
            val previewStarted = SystemClock.elapsedRealtimeNanos()
            val processed = processScan(store.original(page), modified, 500)
            val previewMs = (SystemClock.elapsedRealtimeNanos() - previewStarted) / 1_000_000
            try {
                check(processed.height > processed.width)
                val pixel = processed.getPixel(10, 10)
                check(Color.red(pixel) == Color.green(pixel) && Color.green(pixel) == Color.blue(pixel))
            } finally { processed.recycle() }
            val order = listOf(modified.duplicate().copy(enhancement = Enhancement.BINARY), modified)
            val paper = ScanPlacement(ScanPaper.A5, PaperDirection.PORTRAIT, 12)
            val mixed = added.edited(order).copy(placement = paper)
            val journalled = ScanPage(UUID.randomUUID(), UUID.randomUUID(), ScanMode.PHOTO, null)
            store.save(mixed.copy(pending = journalled))
            store.original(journalled).writeBytes(jpeg.readBytes())
            val recovered = checkNotNull(store.load())
            check(recovered.pages == order + journalled)
            check(hash(store.original(page)) == original && hash(src) == original)
            val oversized = File(private, "oversized.img")
            java.io.RandomAccessFile(oversized, "rw").use { it.setLength(33L * 1024 * 1024) }
            check(runCatching { store.import(recovered, uri(oversized), ScanMode.DOCUMENT) }.isFailure)
            SqliteDocumentStore(context, db).use { index ->
                val repository = DocumentRepository(index, AndroidDocumentProviders(context))
                val generator = ScanPdf(context, repository, store, File(private, "results"))
                val draft = recovered.copy(output = UUID.randomUUID(), outputName = "Verified scan.pdf", quality = ScanQuality.MAXIMUM)
                store.save(draft)
                val jobStarted = SystemClock.elapsedRealtimeNanos()
                val phases = ArrayList<String>()
                val result = generator.generate(draft, phases::add)
                val outputMs = (SystemClock.elapsedRealtimeNanos() - jobStarted) / 1_000_000
                check(result.pages == 3 && result.output.indexId != null)
                check(generator.recover(checkNotNull(store.load()))?.output?.bytes == result.output.bytes)
                PdfRenderer(ParcelFileDescriptor.open(result.output.file, ParcelFileDescriptor.MODE_READ_ONLY)).use { reader ->
                    check(reader.pageCount == 3)
                    reader.openPage(0).use { check(it.width == 420 && it.height == 595) }
                }
                coroutineScope {
                    launch {
                        try {
                            generator.generate(draft.copy(output = UUID.randomUUID(), outputName = "Cancelled.pdf")) {
                                if (it.startsWith("Processing page")) cancel()
                            }
                            error("Cancelled scan was published")
                        } catch (_: CancellationException) { }
                    }.join()
                }
                check(File(private, "results").listFiles()?.count { it.isDirectory } == 1)
                val pair = generator.generate(draft.copy(pages = draft.pages.take(2).map { it.copy(mode = ScanMode.CARD) },
                    pairCards = true, output = UUID.randomUUID(), outputName = "ID pairing.pdf")) {}
                check(pair.pages == 1)
                PdfRenderer(ParcelFileDescriptor.open(pair.output.file, ParcelFileDescriptor.MODE_READ_ONLY)).use {
                    check(it.pageCount == 1)
                }
                val badDestination = TreeDestination(context, uri(src), format = PublicationFormat.PNG)
                privateRead(src) { descriptor ->
                    val expected = fingerprint(descriptor, MAX_IMAGE_BYTES)
                    check(runCatching { badDestination.publish(UUID.randomUUID(), listOf("Scan.png"),
                        listOf(Artifact(src, expected)), listOf(uri(src)), listOf(descriptor)) {} }.isFailure)
                }
                check(hash(store.original(page)) == original && hash(src) == original)
                val evidence = JSONObject().put("previewMs", previewMs).put("threePageVerifiedSaveMs", outputMs)
                    .put("verifiedPdfBytes", result.output.bytes).put("fixtureJpegPassthrough", jpegStream != null)
                store.discard()
                check(!store.original(page).exists() && result.output.file.isFile)
                return@withContext evidence.toString()
            }
        } finally {
            private.deleteRecursively()
            stage.deleteRecursively()
            context.deleteDatabase(db)
        }
    }
}

internal suspend fun evaluateScannerCorpus(context: Context): String = withContext(Dispatchers.IO) {
    val directory = File(context.cacheDir, "stage5-corpus")
    val manifestFile = File(directory, "manifest.json")
    require(manifestFile.length() in 1..20_000)
    val fixtureSet = JSONArray(manifestFile.readText())
    val cases = JSONArray()
    var eligibleCount = 0
    for (index in 0 until fixtureSet.length()) {
        val entry = fixtureSet.getJSONObject(index)
        val name = entry.getString("file")
        require(name.matches(Regex("[a-z-]+\\.jpg")))
        val file = File(directory, name)
        val orientation = ScanMode.valueOf(entry.getString("mode"))
        val estimated = decodePageImage(file, 320)
        val frame = try { estimated.bitmap.luminance() } finally { estimated.bitmap.recycle() }
        val start = SystemClock.elapsedRealtimeNanos()
        val candidate = if (orientation == ScanMode.PHOTO) null else DocumentDetection.find(frame, orientation)
        val elapsed = (SystemClock.elapsedRealtimeNanos() - start) / 1000
        val labels = entry.getJSONArray("corners")
        val truth = List(4) { point ->
            val pair = labels.getJSONArray(point)
            Corner(pair.getDouble(0).toFloat(), pair.getDouble(1).toFloat())
        }
        val distance = candidate?.points?.let { points ->
            (0..3).minOf { shift -> points.indices.map { point ->
                points[point].distance(truth[(point + shift) % 4])
            }.average() }
        }
        val eligible = eligibleJpeg(file, 2500) != null
        if (eligible) eligibleCount++
        cases.put(JSONObject().put("file", name).put("detected", candidate != null).put("elapsedMicros", elapsed)
            .put("meanNormalisedCornerDistance", distance).put("requestedPhotoMode", orientation == ScanMode.PHOTO)
            .put("wholeDocument", entry.getBoolean("whole_document")))
    }
    val source = File(directory, "printed.jpg")
    check(eligibleJpeg(source, 2500) != null)
    val output = File(directory, "passthrough-check.pdf")
    try {
        writeImagePage(source, output, ImagePlacement(Paper(595, 842), 0, ImageFit.FIT))
        val original = source.readBytes()
        val pdf = output.readBytes()
        val identical = (0..pdf.size - original.size).any { start ->
            pdf[start] == original[0] && original.indices.all { pdf[start + it] == original[it] }
        }
        check(identical)
        JSONObject().put("cases", cases).put("eligibleJpegFixtures", eligibleCount)
            .put("sourceJpegBytesPreserved", identical).toString()
    } finally { output.delete() }
}

private fun fixture(file: File, format: Bitmap.CompressFormat): File {
    val bitmap = Bitmap.createBitmap(480, 320, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(46, 46, 49))
        val shape = Path().apply { moveTo(86f, 54f); lineTo(392f, 38f); lineTo(415f, 271f); lineTo(98f, 282f); close() }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(236, 229, 217) }
        canvas.drawPath(shape, paint)
        paint.color = Color.rgb(38, 48, 65)
        paint.textSize = 19f
        canvas.drawText("SYNTHETIC SCAN", 116f, 99f, paint)
        for (row in 0..6) canvas.drawRect(121f, 113f + row * 18f, 340f - row * 3, 116f + row * 18f, paint)
        paint.color = Color.rgb(171, 30, 69)
        canvas.drawRect(196f, 243f, 272f, 260f, paint)
        file.outputStream().use { check(bitmap.compress(format, 92, it)) }
    } finally { bitmap.recycle() }
    return file
}

private fun orientedJpeg(input: File, file: File): File {
    val raw = input.readBytes()
    val exif = intArrayOf(
        0xff, 0xe1, 0, 34, 69, 120, 105, 102, 0, 0, 73, 73, 42, 0, 8, 0, 0, 0,
        1, 0, 18, 1, 3, 0, 1, 0, 0, 0, 6, 0, 0, 0, 0, 0, 0, 0,
    ).map(Int::toByte).toByteArray()
    file.outputStream().use {
        it.write(raw, 0, 2)
        it.write(exif)
        it.write(raw, 2, raw.size - 2)
    }
    return file
}
