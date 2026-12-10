package com.simplecraft.pdfcraft.scanner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import com.simplecraft.pdfcraft.structural.Paper
import com.simplecraft.pdfcraft.structural.decodePageImage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

internal enum class ScanPaper(val label: String, val size: Paper?) {
    AUTO("Image aspect", null), A4("A4", Paper(595, 842)), A5("A5", Paper(420, 595)),
    LETTER("Letter", Paper(612, 792)), LEGAL("Legal", Paper(612, 1008)), CUSTOM("Custom", null)
}
internal enum class PaperDirection { AUTO, PORTRAIT, LANDSCAPE }
internal data class ScanPlacement(val paper: ScanPaper = ScanPaper.AUTO, val direction: PaperDirection = PaperDirection.AUTO,
    val margin: Int = 12, val custom: Paper = Paper(595, 842), val black: Boolean = false) {
    fun size(width: Int, height: Int): Paper {
        require(width > 0 && height > 0 && margin in 0..100)
        val ratio = 842.0 / maxOf(width, height)
        val size = when (paper) {
            ScanPaper.AUTO -> Paper((width * ratio).roundToInt().coerceAtLeast(2 * margin + 12),
                (height * ratio).roundToInt().coerceAtLeast(2 * margin + 12))
            ScanPaper.CUSTOM -> custom
            else -> checkNotNull(paper.size)
        }
        val portrait = when (direction) {
            PaperDirection.AUTO -> width <= height
            PaperDirection.PORTRAIT -> true
            PaperDirection.LANDSCAPE -> false
        }
        return if ((size.width <= size.height) == portrait) size else size.rotated(90)
    }
}

internal fun Bitmap.luminance(longSide: Int = 160): LumaFrame {
    val w = (width.toLong() * longSide / maxOf(width, height)).toInt().coerceAtLeast(8)
    val h = (height.toLong() * longSide / maxOf(width, height)).toInt().coerceAtLeast(8)
    val data = ByteArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        val color = this[(x * width / w).coerceAtMost(width - 1), (y * height / h).coerceAtMost(height - 1)]
        data[y * w + x] = luma(color).toByte()
    }
    return LumaFrame(w, h, data)
}

private fun luma(color: Int): Int = (77 * Color.red(color) + 150 * Color.green(color) + 29 * Color.blue(color)) shr 8

internal fun perspective(input: Bitmap, quad: Quad, turns: Int, maxSide: Int, maxPixels: Int): Bitmap {
    require(quad.valid() && turns in 0..3)
    val (w, h) = quad.dimensions(input.width, input.height, maxSide, maxPixels)
    require(w >= 8 && h >= 8)
    if (quad == Quad.Full && turns == 0 && w == input.width && h == input.height) return input
    val width = if (turns % 2 == 0) w else h
    val height = if (turns % 2 == 0) h else w
    val vertices = listOf(Corner(0f, 0f), Corner(width.toFloat(), 0f),
        Corner(width.toFloat(), height.toFloat()), Corner(0f, height.toFloat()))
    val source = quad.points.flatMap { listOf(it.x * input.width, it.y * input.height) }.toFloatArray()
    val target = List(4) { vertices[(it + turns) % 4] }.flatMap { listOf(it.x, it.y) }.toFloatArray()
    val matrix = Matrix()
    require(matrix.setPolyToPoly(source, 0, target, 0, 4) && matrix.invert(Matrix()))
    val checked = source.copyOf().apply { matrix.mapPoints(this) }
    require(checked.indices.all { checked[it].isFinite() && kotlin.math.abs(checked[it] - target[it]) < 1f })
    val output = createBitmap(width, height)
    output.setHasAlpha(false)
    Canvas(output).apply {
        drawColor(Color.WHITE)
        drawBitmap(input, matrix, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    }
    return output
}

internal suspend fun processScan(file: File, page: ScanPage, edge: Int, lowMemory: Boolean = false): Bitmap {
    val decodeLimit = minOf(edge, if (lowMemory) 1450 else 2800)
    val decoded = decodePageImage(file, decodeLimit).bitmap
    var processed = decoded
    try {
        processed = perspective(decoded, page.crop, page.turns, decodeLimit, if (lowMemory) 2_000_000 else 4_000_000)
        currentCoroutineContext().ensureActive()
        if (!processed.isMutable || processed.hasAlpha()) {
            val opaque = createBitmap(processed.width, processed.height)
            Canvas(opaque).apply {
                drawColor(Color.WHITE)
                drawBitmap(processed, 0f, 0f, null)
            }
            if (processed !== decoded) processed.recycle()
            processed = opaque
        }
        processed.setHasAlpha(false)
        enhance(processed, page.enhancement, page.tuning)
        return processed
    } catch (failure: Throwable) {
        processed.recycle()
        throw failure
    } finally {
        if (processed !== decoded) decoded.recycle()
    }
}

private suspend fun enhance(bitmap: Bitmap, mode: Enhancement, tuning: Tuning) {
    require(tuning.valid())
    if ((mode == Enhancement.ORIGINAL || mode == Enhancement.PHOTO) && tuning == Tuning()) return
    val width = bitmap.width
    val height = bitmap.height
    val shadow = tuning.shadows && mode in setOf(Enhancement.AUTO, Enhancement.CONTRAST, Enhancement.BINARY, Enhancement.GRAY)
    val lighting = if (shadow || mode == Enhancement.BINARY) estimateLighting(bitmap) else null
    val gain = (1f + tuning.contrast / 100f) * when (mode) {
        Enhancement.CONTRAST -> 1.27f
        Enhancement.AUTO, Enhancement.COLOR -> 1.08f
        else -> 1f
    }
    val exposure = exp(tuning.exposure / 70.0).toFloat()
    val saturation = (1f + tuning.saturation / 80f) * if (mode == Enhancement.COLOR) 1.07f else 1f
    val grey = mode == Enhancement.GRAY || mode == Enhancement.BINARY
    val row = IntArray(width)
    val output = IntArray(width)
    var prior = IntArray(width)
    for (y in 0 until height) {
        currentCoroutineContext().ensureActive()
        bitmap.getPixels(row, 0, width, 0, y, width, 1)
        if (y == 0) row.copyInto(prior)
        for (x in 0 until width) {
            val rgb = row[x]
            val value = luma(rgb)
            val local = lighting?.at(x, y, width, height) ?: 235f
            val lift = if (shadow) ((240f - local) * .65f).coerceIn(-8f, 66f) else 0f
            val neighbour = (luma(row[(x - 1).coerceAtLeast(0)]) + luma(row[(x + 1).coerceAtMost(width - 1)]) +
                luma(prior[x])) / 3f
            val adjusted = ((value + lift) * exposure - 128f) * gain + 128f + tuning.brightness * 1.35f +
                (value - neighbour) * tuning.sharpness / 70f
            output[x] = if (mode == Enhancement.BINARY) {
                if (adjusted >= (local + lift - 34f + tuning.threshold).coerceIn(65f, 244f)) Color.WHITE else Color.BLACK
            } else {
                fun channel(original: Int) = (adjusted + if (grey) 0f else (original - value) * saturation)
                    .roundToInt().coerceIn(0, 255)
                Color.rgb(channel(Color.red(rgb)), channel(Color.green(rgb)), channel(Color.blue(rgb)))
            }
        }
        bitmap.setPixels(output, 0, width, 0, y, width, 1)
        row.copyInto(prior)
    }
}

private class Lighting(private val tiles: FloatArray) {
    fun at(x: Int, y: Int, width: Int, height: Int): Float {
        val a = (x * 8f / width - .5f).coerceIn(0f, 7f)
        val b = (y * 8f / height - .5f).coerceIn(0f, 7f)
        val i = floor(a).toInt(); val j = floor(b).toInt()
        val u = (i + 1).coerceAtMost(7); val v = (j + 1).coerceAtMost(7)
        val top = tiles[j * 8 + i] + (tiles[j * 8 + u] - tiles[j * 8 + i]) * (a - i)
        val bottom = tiles[v * 8 + i] + (tiles[v * 8 + u] - tiles[v * 8 + i]) * (a - i)
        return top + (bottom - top) * (b - j)
    }
}

private fun estimateLighting(bitmap: Bitmap): Lighting {
    val sample = bitmap.luminance(160)
    val tiles = FloatArray(64) { 230f }
    for (j in 0..7) for (i in 0..7) {
        val bins = IntArray(16)
        var count = 0
        for (y in j * sample.height / 8 until (j + 1) * sample.height / 8)
            for (x in i * sample.width / 8 until (i + 1) * sample.width / 8) {
                bins[sample.value(y * sample.width + x) shr 4]++
                count++
            }
        var mass = 0
        val bin = bins.indices.first { mass += bins[it]; mass * 4 >= count * 3 }
        tiles[j * 8 + i] = bin * 16f + 8f
    }
    return Lighting(tiles)
}
