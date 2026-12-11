package com.simplecraft.pdfcraft.conversion

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument as CanvasPdf
import android.os.Build
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import com.simplecraft.pdfcraft.reader.PdfDocument
import com.simplecraft.pdfcraft.reader.RenderRegion
import com.simplecraft.pdfcraft.reader.TILE_EDGE
import com.simplecraft.pdfcraft.structural.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

internal suspend fun rasterPage(reader: PdfDocument<Bitmap>, page: Int, request: ConversionRequest,
    output: File, lowRam: Boolean): Pair<Int, Int> {
    val geometry = reader.geometry(page)
    val (width, height) = rasterSize(geometry.widthPoints, geometry.heightPoints, request.dpi, lowRam)
    reserve(checkNotNull(output.parentFile), width.toLong() * height * 5)
    val bitmap = createBitmap(width, height)
    try {
        val canvas = Canvas(bitmap)
        canvas.drawColor(request.background)
        bitmap.setHasAlpha(false)
        val paint = if (request.gray) grayscalePaint() else null
        for (y in 0 until height step TILE_EDGE) for (x in 0 until width step TILE_EDGE) {
            currentCoroutineContext().ensureActive()
            val tile = reader.renderWithBackground(page,
                RenderRegion(width, height, x, y, minOf(TILE_EDGE, width - x), minOf(TILE_EDGE, height - y)), request.background)
            try { canvas.drawBitmap(tile, x.toFloat(), y.toFloat(), paint) } finally { tile.recycle() }
        }
        writeConvertedBitmap(bitmap, output, request)
    } finally { bitmap.recycle() }
    verifyImage(output, width, height, request.route.output)
    return width to height
}

private fun grayscalePaint() = Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) }

@Suppress("DEPRECATION")
internal fun writeConvertedBitmap(bitmap: Bitmap, file: File, request: ConversionRequest) {
    val format = when (request.route.output) {
        PublicationFormat.JPEG -> Bitmap.CompressFormat.JPEG
        PublicationFormat.PNG -> Bitmap.CompressFormat.PNG
        PublicationFormat.WEBP -> if (Build.VERSION.SDK_INT >= 30) {
            if (request.lossless) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP_LOSSY
        } else Bitmap.CompressFormat.WEBP
        else -> error("Expected an image format")
    }
    val quality = if (request.route.output == PublicationFormat.WEBP && Build.VERSION.SDK_INT < 30 && request.lossless) 100
        else if (request.route.output == PublicationFormat.WEBP && Build.VERSION.SDK_INT < 30) request.quality.coerceAtMost(99)
        else request.quality
    file.outputStream().use { stream ->
        check(bitmap.compress(format, quality, stream)) { "This device could not encode the selected format." }
        stream.fd.sync()
    }
}

internal fun verifyImage(file: File, width: Int, height: Int, output: PublicationFormat) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    check(bounds.outWidth == width && bounds.outHeight == height && bounds.outMimeType == output.mime) { "Image dimensions or format failed verification." }
    val sampleOptions = BitmapFactory.Options().apply {
        inSampleSize = Integer.highestOneBit((maxOf(width, height) / 256).coerceAtLeast(1))
    }
    val sample = checkNotNull(BitmapFactory.decodeFile(file.path, sampleOptions)) { "The generated image could not be decoded." }
    sample.recycle()
}

internal data class StagedConversionInput(val input: ConversionInput, val file: File)

internal suspend fun writeImagesPdf(inputs: List<StagedConversionInput>, output: File, request: ConversionRequest,
    lowRam: Boolean): List<Paper> {
    if (request.grouping == ImageGrouping.CONTACT) return writeContactSheet(inputs, output, request, lowRam)
    val pageSizes = ArrayList<Paper>()
    val edge = minOf(request.edge, if (lowRam) 1500 else 4000)
    writeImageDocument(output, inputs.size) { index ->
        val source = inputs[index]
        fun placement(width: Int, height: Int): ImagePlacement {
            val paper = request.dimensions(width, height)
            pageSizes += paper
            return ImagePlacement(paper, request.margin, if (request.fill) ImageFit.FILL else ImageFit.FIT, request.background)
                .also { require(it.valid()) { "The configured photo placement does not fit the page size." } }
        }
        if (request.lossless && !request.gray && source.input.turns == 0) {
            eligibleJpeg(source.file, edge)?.let { jpeg ->
                verifyImage(source.file, jpeg.width, jpeg.height, PublicationFormat.JPEG)
                return@writeImageDocument PdfImage(jpeg, placement(jpeg.width, jpeg.height))
            }
        }
        val decoded = decodeConversionImage(source, edge)
        val bitmap = if (!request.gray && !request.lossless && decoded.hasAlpha()) {
            try {
                createBitmap(decoded.width, decoded.height).apply {
                    Canvas(this).apply { drawColor(request.background); drawBitmap(decoded, 0f, 0f, null) }
                    setHasAlpha(false)
                }
            } finally { decoded.recycle() }
        } else decoded
        try {
            PdfImage(bitmap, placement(bitmap.width, bitmap.height), when {
                request.gray -> PdfImageEncoding.GRAY
                request.lossless -> PdfImageEncoding.RGB
                else -> PdfImageEncoding.JPEG
            }, request.quality)
        } catch (error: Throwable) {
            bitmap.recycle()
            throw error
        }
    }
    return pageSizes
}

private fun decodeConversionImage(source: StagedConversionInput, edge: Int): Bitmap {
    val bitmap = decodePageImage(source.file, edge, setOf("image/bmp", "image/x-ms-bmp", "image/gif")).bitmap
    if (source.input.turns == 0) return bitmap
    return try {
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height,
            Matrix().apply { setRotate(90f * source.input.turns) }, true)
    } finally { bitmap.recycle() }
}

private suspend fun writeContactSheet(inputs: List<StagedConversionInput>, output: File, request: ConversionRequest,
    lowRam: Boolean): List<Paper> {
    val paper = request.dimensions(595, 842)
    val columns = request.columns
    val rows = request.rows
    val slots = columns * rows
    val width = (paper.width - request.margin * 2f) / columns
    val height = (paper.height - request.margin * 2f) / rows
    require(width >= 24 && height >= 34) { "The contact-sheet grid does not fit the page." }
    val paint = if (request.gray) grayscalePaint() else Paint()
    paint.isFilterBitmap = true
    val caption = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9f
        color = if (request.background == android.graphics.Color.BLACK) android.graphics.Color.WHITE else android.graphics.Color.BLACK
    }
    val pageCount = (inputs.size + slots - 1) / slots
    val document = CanvasPdf()
    try {
        for ((index, group) in inputs.chunked(slots).withIndex()) {
            currentCoroutineContext().ensureActive()
            val page = document.startPage(CanvasPdf.PageInfo.Builder(paper.width, paper.height, index + 1).create())
            val bitmaps = ArrayList<Bitmap>(group.size)
            try {
                val canvas = page.canvas
                canvas.drawColor(request.background)
                for ((slot, source) in group.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    val bitmap = decodeConversionImage(source, minOf(request.edge, if (lowRam) 600 else 900))
                    bitmaps += bitmap
                    val left = request.margin + slot % columns * width + 4f
                    val top = request.margin + slot / columns * height + 4f
                    val captionHeight = if (request.captions) 16f else 0f
                    val box = RectF(left, top, left + width - 8f, top + height - 8f - captionHeight)
                    val factor = (if (request.fill) maxOf(box.width() / bitmap.width, box.height() / bitmap.height)
                        else minOf(box.width() / bitmap.width, box.height() / bitmap.height)) / 2f
                    val halfWidth = bitmap.width * factor
                    val halfHeight = bitmap.height * factor
                    canvas.withClip(box) {
                        drawBitmap(bitmap, null, RectF(box.centerX() - halfWidth, box.centerY() - halfHeight,
                            box.centerX() + halfWidth, box.centerY() + halfHeight), paint)
                    }
                    if (request.captions) {
                        val length = caption.breakText(source.input.name, true, box.width(), null)
                        canvas.drawText(source.input.name.take(length), box.left, box.bottom + 11f, caption)
                    }
                }
            } finally {
                document.finishPage(page)
                bitmaps.forEach(Bitmap::recycle)
            }
        }
        output.outputStream().use { document.writeTo(it); it.fd.sync() }
    } finally { document.close() }
    return List(pageCount) { paper }
}
