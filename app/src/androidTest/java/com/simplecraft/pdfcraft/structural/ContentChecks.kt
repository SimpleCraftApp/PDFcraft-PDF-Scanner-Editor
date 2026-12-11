package com.simplecraft.pdfcraft.structural

import android.content.Context
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.system.measureTimeMillis

internal suspend fun verifyContent(context: Context, fixtures: Context, retain: Boolean): String = withTimeout(150_000) {
    val root = File(context.filesDir, "documents/content-test-" + UUID.randomUUID()).apply { check(mkdirs()) }
    val results = File(context.cacheDir, "content-test-" + UUID.randomUUID())
    val jobs = ContentJobs(context)
    val transaction = StructuralTransaction(context)
    val destination = PrivateDestination(context, results)
    fun uri(file: File) = FileProvider.getUriForFile(context, context.packageName + ".documents", file)
    fun input(file: File) = StructuralInput.granted(context, uri(file)) { true }
    fun copy(asset: String) = File(root, asset.substringAfterLast('/')).apply {
        fixtures.assets.open(asset).use { source -> outputStream().use { source.copyTo(it) } }
    }
    fun completed(result: CompletedJob) = File(checkNotNull(result.outputs.single().path))
    try {
        val original = copy("content/content.pdf")
        val picture = copy("content/replacement.png")
        val source = uri(original)
        val (before, report) = jobs.inspect(source)
        check(report.pages == 2)
        val inspected = jobs.inspectPage(source, 0, before)
        check(inspected.insertable && inspected.canReorder && inspected.objects.map { it.kind } ==
            listOf(ContentKind.TEXT, ContentKind.IMAGE, ContentKind.IMAGE, ContentKind.RECTANGLE, ContentKind.TEXT))
        val changes = listOf(
            ContentChange(ContentAction.WRITE_TEXT, 0, 0, x = 1200, y = 1000, width = 20,
                text = "Revised title", style = 1, color = 0x172c58),
            ContentChange(ContentAction.REPLACE_IMAGE, 0, 1, x = 950, y = 3900, width = 1800,
                height = 1300, rotation = 90, style = 1),
            ContentChange(ContentAction.DELETE, 0, 4),
            ContentChange(ContentAction.INSERT_TEXT, 0, x = 1200, y = 7700, width = 15, text = "Inserted text"),
        )
        val donor = jobs.selectImage(uri(picture))
        val previewMs = measureTimeMillis {
            val baseline = jobs.previewSource(source, 0, before)
            try {
                val draft = jobs.previewDraft(source, 0, before, changes, donor)
                try { check(!draft.sameAs(baseline)) } finally { draft.recycle() }
            } finally { baseline.recycle() }
        }
        lateinit var saved: CompletedJob
        val saveMs = measureTimeMillis { saved = jobs.save(source, before, changes, donor, "edited.pdf", destination) }
        val edited = completed(saved)
        check(saved.reports.single().pages == 2 && jobs.inspect(source).first == before)
        val reopened = File(root, "reopened.pdf").apply { edited.copyTo(this) }
        val reopenedUri = uri(reopened)
        val new = jobs.inspectPage(reopenedUri, 0, jobs.inspect(reopenedUri).first)
        check(new.objects.filter { it.kind == ContentKind.TEXT }.map { it.text } == listOf("Revised title", "Inserted text"))
        check(new.objects[1].rotation == 90 && new.objects[1].reflected)
        val protected = input(copy("editing/protected.pdf"))
        val basicEdit = Operation.EditContent(listOf(changes.last()))
        check(runCatching {
            transaction.execute(listOf(protected), basicEdit, listOf("protected.pdf"), byteArrayOf(), destination)
        }.exceptionOrNull().let { it is StructuralException && it.error == StructuralError.SIGNED_DOCUMENT })
        check(runCatching {
            transaction.execute(listOf(input(original)), basicEdit, listOf("cancelled.pdf"), byteArrayOf(), destination) {
                if (it == Phase.VALIDATING) throw CancellationException("Cancelled before publication")
            }
        }.exceptionOrNull() is CancellationException)
        check(results.listFiles()?.size == 1)
        picture.appendBytes(byteArrayOf(0))
        check(runCatching {
            jobs.save(source, before, changes, donor, "changed-image.pdf", destination)
        }.exceptionOrNull().let { it is StructuralException && it.error == StructuralError.SOURCE_CHANGED })
        original.appendBytes(byteArrayOf(0))
        check(runCatching { jobs.inspectPage(source, 0, before) }
            .exceptionOrNull().let { it is StructuralException && it.error == StructuralError.SOURCE_CHANGED })

        val raster = copy("content/raster.pdf")
        val layer = Operation.AddOcrLayer(listOf(OcrLayer(0, 0, listOf(
            OcrLayerWord(1400, 2500, 4400, 3000, "Helo"),
            OcrLayerWord(4500, 2500, 6100, 3000, "World"),
        ))))
        val searchable = File(root, "searchable.pdf")
        completed(transaction.execute(listOf(input(raster)), layer, listOf("layer.pdf"), byteArrayOf(), destination))
            .copyTo(searchable)
        val searchableUri = uri(searchable)
        val searchableHash = jobs.inspect(searchableUri).first
        val ocr = jobs.inspectPage(searchableUri, 0, searchableHash)
        check(!ocr.insertable && ocr.objects.all { it.kind == ContentKind.OCR_WORD })
        check(ocr.objects.map { it.text } == listOf("Helo", "World"))
        val word = "café हि"
        val correction = listOf(ContentChange(ContentAction.CORRECT_OCR, 0, 0, text = word))
        lateinit var corrected: File
        val ocrMs = measureTimeMillis {
            corrected = completed(jobs.save(searchableUri, searchableHash, correction, null, "corrected.pdf", destination))
        }
        val correctionCopy = File(root, "corrected.pdf").apply { corrected.copyTo(this) }
        val correctedUri = uri(correctionCopy)
        val correctedHash = jobs.inspect(correctedUri).first
        check(jobs.inspectPage(correctedUri, 0, correctedHash).objects.map { it.text } == listOf(word, "World"))
        val scan = jobs.previewSource(searchableUri, 0, searchableHash)
        try {
            val after = jobs.previewSource(correctedUri, 0, correctedHash)
            try { check(after.sameAs(scan)) } finally { after.recycle() }
        } finally { scan.recycle() }
        if (retain) {
            edited.copyTo(File(context.cacheDir, "stage9-edited.pdf"), overwrite = true)
            corrected.copyTo(File(context.cacheDir, "stage9-corrected.pdf"), overwrite = true)
        }
        val native = saved.reports.single()
        JSONObject().put("passes", 12).put("saveMs", saveMs).put("previewPairMs", previewMs)
            .put("nativeWriteMs", native.writeMs).put("nativeReopenMs", native.validateMs)
            .put("ocrCorrectionMs", ocrMs).put("scanPixelsIdentical", true).put("editedBytes", edited.length()).toString()
    } finally {
        withContext(NonCancellable + Dispatchers.IO) {
            results.deleteRecursively()
            root.deleteRecursively()
        }
    }
}
