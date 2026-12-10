package com.simplecraft.pdfcraft.scanner

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import com.simplecraft.pdfcraft.documents.DocumentRepository
import com.simplecraft.pdfcraft.documents.Origin
import com.simplecraft.pdfcraft.reader.IsolatedPdfEngine
import com.simplecraft.pdfcraft.reader.PdfSourceLease
import com.simplecraft.pdfcraft.reader.RenderRegion
import com.simplecraft.pdfcraft.structural.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

internal data class VerifiedScan(val output: ToolOutput, val pages: Int)

internal class ScanPdf(private val context: Context, private val repository: DocumentRepository,
    private val store: ScanDraftStore, private val results: File = File(context.filesDir, "documents/Scanned")) {
    private val temporary = File(context.cacheDir, "scan-export")
    private val lowMemory = context.getSystemService(android.app.ActivityManager::class.java).isLowRamDevice

    fun reap() {
        temporary.listFiles()?.filter { it.isDirectory && runCatching { UUID.fromString(it.name) }.isSuccess }
            ?.forEach { it.deleteRecursively() }
    }

    suspend fun generate(draft: ScanDraft, progress: (String) -> Unit): VerifiedScan = withContext(Dispatchers.IO) {
        require(draft.pages.isNotEmpty() && draft.pages.size <= MAX_SCAN_PAGES)
        val id = checkNotNull(draft.output)
        val name = checkNotNull(draft.outputName)
        validateNames(listOf(name))
        if (!temporary.isDirectory && !temporary.mkdirs()) fail(StructuralError.STORAGE)
        val stage = File(temporary, id.toString())
        if (!stage.mkdir()) fail(StructuralError.STORAGE)
        try {
            val source = draft.pages.distinctBy(ScanPage::source).associate { page ->
                page.source to privateRead(store.original(page)) { fingerprint(it, MAX_IMAGE_BYTES) }
            }
            if (source.values.sumOf(Fingerprint::bytes) > SCAN_INPUT_BUDGET) fail(StructuralError.SIZE_LIMIT)
            val output = File(stage, "scan.pdf")
            val sizes = mutableListOf<Paper>()
            val groups = draft.groups()
            writeImageDocument(output, groups.size) { index ->
                val group = groups[index]
                val page = group.first()
                progress("Processing page ${index + 1} of ${groups.size}")
                if (group.size == 2) {
                    val settings = (page.placement ?: draft.placement).let {
                        if (it.paper == ScanPaper.AUTO) it.copy(paper = ScanPaper.A4) else it
                    }
                    val paper = settings.size(595, 842)
                    val image = pairCards(group, draft.quality, paper, settings)
                    sizes.add(paper)
                    return@writeImageDocument image
                }
                val original = store.original(page)
                val settings = page.placement ?: draft.placement
                fun placement(width: Int, height: Int): ImagePlacement {
                    val paper = settings.size(width, height)
                    sizes.add(paper)
                    return ImagePlacement(paper, settings.margin, ImageFit.FIT, if (settings.black) Color.BLACK else Color.WHITE)
                }
                val jpeg = if (canCopyScanJpeg(page, draft.quality) && !lowMemory) eligibleJpeg(original, draft.quality.edge) else null
                if (jpeg != null) return@writeImageDocument PdfImage(jpeg, placement(jpeg.width, jpeg.height))
                val bitmap = processScan(original, page, draft.quality.edge, lowMemory)
                try {
                    val mode = scanEncoding(page.enhancement, draft.quality)
                    PdfImage(bitmap, placement(bitmap.width, bitmap.height), mode, draft.quality.jpeg)
                } catch (error: Throwable) {
                    bitmap.recycle()
                    throw error
                }
            }
            progress("Verifying page geometry and rendering")
            verify(output, sizes)
            for (page in draft.pages.distinctBy(ScanPage::source)) {
                if (privateRead(store.original(page)) { fingerprint(it, MAX_IMAGE_BYTES) } != source[page.source])
                    fail(StructuralError.SOURCE_CHANGED)
            }
            val artifact = Artifact(output, privateRead(output) { fingerprint(it, MAX_BYTES) })
            PrivateDestination(context, results, "SCAN").publish(id, listOf(name), listOf(artifact), emptyList(), emptyList()) {
                progress(if (it == Phase.VERIFYING) "Checking saved bytes" else "Saving a new PDF")
            }
            withContext(NonCancellable) { recover(draft) ?: fail(StructuralError.INVALID_OUTPUT) }
        } finally { stage.deleteRecursively() }
    }

    suspend fun recover(draft: ScanDraft): VerifiedScan? = withContext(Dispatchers.IO) {
        val id = draft.output ?: return@withContext null
        val name = draft.outputName ?: return@withContext null
        validateNames(listOf(name))
        val folder = File(results, id.toString())
        val manifest = File(folder, "result.json")
        if (!manifest.isFile || manifest.length() !in 1..2048) return@withContext null
        val manifestData = JSONObject(manifest.readText())
        if (manifestData.optString("operation") != "SCAN") return@withContext null
        val entry = manifestData.getJSONArray("outputs").getJSONObject(0)
        val pdf = File(folder, name)
        if (entry.getString("name") != name) fail(StructuralError.INVALID_OUTPUT)
        val expected = Fingerprint(entry.getLong("bytes"), entry.getString("sha256"))
        if (privateRead(pdf) { fingerprint(it, MAX_BYTES) } != expected) fail(StructuralError.INVALID_OUTPUT)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.documents", pdf)
        val imported = repository.import(listOf(uri.toString()), Origin.PRIVATE, requestPersistence = false, recordOpen = false)
        VerifiedScan(ToolOutput(name, expected.bytes, uri, imported.documentId, pdf), draft.groups().size)
    }

    private suspend fun pairCards(group: List<ScanPage>, quality: ScanQuality, paper: Paper, settings: ScanPlacement): PdfImage {
        require(paper.valid() && minOf(paper.width, paper.height) >= settings.margin * 2 + 12)
        val scale = minOf(quality.edge, if (lowMemory) 1000 else 1800).toFloat() / maxOf(paper.width, paper.height)
        val width = (paper.width * scale).roundToInt().coerceAtLeast(1)
        val height = (paper.height * scale).roundToInt().coerceAtLeast(1)
        val bitmap = createBitmap(width, height).apply { setHasAlpha(false) }
        try {
            val canvas = Canvas(bitmap)
            val color = if (settings.black) Color.BLACK else Color.WHITE
            canvas.drawColor(color)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            val margin = settings.margin * scale
            val half = (height - 2 * margin) / 2
            val gap = minOf(half / 12, 6 * scale)
            group.forEachIndexed { index, page ->
                val card = processScan(store.original(page), page, minOf(quality.edge, width), lowMemory)
                try {
                    val slot = RectF(margin, margin + index * half + gap, width - margin, margin + (index + 1) * half - gap)
                    val fit = minOf(slot.width() / card.width, slot.height() / card.height)
                    val radiusX = card.width * fit / 2
                    val radiusY = card.height * fit / 2
                    canvas.drawBitmap(card, null, RectF(slot.centerX() - radiusX, slot.centerY() - radiusY,
                        slot.centerX() + radiusX, slot.centerY() + radiusY), paint)
                } finally { card.recycle() }
            }
            return PdfImage(bitmap, ImagePlacement(paper, 0, ImageFit.FIT, color),
                scanEncoding(Enhancement.COLOR, quality), quality.jpeg)
        } catch (error: Throwable) {
            bitmap.recycle()
            throw error
        }
    }

    private suspend fun verify(file: File, sizes: List<Paper>) {
        val parcel = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        PdfSourceLease(parcel).use { lease ->
            val reader = IsolatedPdfEngine(context).open(lease, null)
            try {
                if (reader.pageCount != sizes.size) fail(StructuralError.INVALID_OUTPUT)
                for ((index, expected) in sizes.withIndex()) {
                    val actual = reader.geometry(index)
                    if (actual.widthPoints != expected.width || actual.heightPoints != expected.height)
                        fail(StructuralError.INVALID_OUTPUT)
                    if (index in listOf(0, sizes.size / 2, sizes.lastIndex)) {
                        val region = RenderRegion.fit(actual, 144, 144)
                        val sample = reader.render(index, region)
                        try {
                            if (sample.width != region.width || sample.height != region.height) fail(StructuralError.INVALID_OUTPUT)
                        } finally { sample.recycle() }
                    }
                }
            } finally { withContext(NonCancellable) { reader.close() } }
        }
    }
}

internal fun scanEncoding(enhancement: Enhancement, quality: ScanQuality) = when {
    enhancement == Enhancement.BINARY -> PdfImageEncoding.BINARY
    enhancement == Enhancement.GRAY -> PdfImageEncoding.GRAY
    quality == ScanQuality.MAXIMUM -> PdfImageEncoding.RGB
    else -> PdfImageEncoding.JPEG
}

internal fun canCopyScanJpeg(page: ScanPage, quality: ScanQuality): Boolean = quality == ScanQuality.MAXIMUM &&
    page.turns == 0 && page.crop == Quad.Full && page.tuning == Tuning() &&
    page.enhancement in setOf(Enhancement.ORIGINAL, Enhancement.PHOTO)
