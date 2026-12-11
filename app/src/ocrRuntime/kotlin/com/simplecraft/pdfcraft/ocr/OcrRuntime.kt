package com.simplecraft.pdfcraft.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import com.googlecode.tesseract.android.TessBaseAPI
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_WORD
import java.io.File
import kotlin.math.roundToInt

internal class OcrRuntime : AutoCloseable {
    private var api: TessBaseAPI? = null
    private var loaded: String? = null

    fun recognize(directory: File, languages: String, image: Bitmap, rotation: Int, contrast: Boolean): OcrRasterResult {
        val engine = engine(directory, languages)
        val prepared = if (!contrast) image else grayscale(image)
        try {
            val angle = if (rotation == -1) selectOrientation(engine, prepared) else rotation
            val corrected = rotate(prepared, angle)
            try {
                engine.setImage(corrected)
                engine.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
                engine.getUTF8Text() ?: error("Recognition failed.")
                val iterator = engine.resultIterator ?: return OcrRasterResult(angle, emptyList())
                try {
                    iterator.begin()
                    val results = ArrayList<OcrWord>()
                    var line = 0
                    do {
                        if (results.isNotEmpty() && iterator.isAtBeginningOf(RIL_TEXTLINE)) line++
                        val token = iterator.getUTF8Text(RIL_WORD)?.trim().orEmpty()
                        val rect = iterator.getBoundingRect(RIL_WORD)
                        if (token.isNotBlank() && rect != null) {
                            check(results.size < OCR_WORDS) { "Page exceeds the word budget." }
                            val score = iterator.confidence(RIL_WORD).takeIf(Float::isFinite)?.roundToInt()?.coerceIn(0, 100) ?: 0
                            bounds(rect, corrected, angle, token, score, line)?.let(results::add)
                        }
                    } while (iterator.next(RIL_WORD))
                    return OcrRasterResult(angle, results)
                } finally { iterator.delete() }
            } finally {
                engine.clear()
                if (corrected !== prepared) corrected.recycle()
            }
        } finally { if (prepared !== image) prepared.recycle() }
    }

    private fun engine(directory: File, languages: String): TessBaseAPI {
        api?.takeIf { loaded == languages }?.let { return it }
        close()
        val engine = TessBaseAPI()
        try {
            check(engine.init(directory.absolutePath, languages, TessBaseAPI.OEM_LSTM_ONLY))
            loaded = languages
            api = engine
            return engine
        } catch (failure: Throwable) {
            engine.recycle()
            throw failure
        }
    }

    private fun selectOrientation(engine: TessBaseAPI, image: Bitmap): Int {
        val scale = minOf(1f, 960f / maxOf(image.width, image.height))
        val thumb = if (scale == 1f) image else image.scale(
            (image.width * scale).toInt().coerceAtLeast(1), (image.height * scale).toInt().coerceAtLeast(1), true)
        fun score(angle: Int): Double {
            val candidate = rotate(thumb, angle)
            try {
                engine.setImage(candidate)
                engine.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
                val text = engine.getUTF8Text().orEmpty()
                val characters = text.count(Char::isLetterOrDigit).coerceAtMost(200)
                return engine.meanConfidence().toDouble() * characters
            } finally {
                engine.clear()
                if (candidate !== thumb) candidate.recycle()
            }
        }
        try {
            var bestAngle = 0
            var bestScore = score(0)
            for (angle in listOf(90, 180, 270)) {
                val candidate = score(angle)
                if (candidate > bestScore * 1.12 + 50) { bestAngle = angle; bestScore = candidate }
            }
            return bestAngle
        } finally { if (thumb !== image) thumb.recycle() }
    }

    private fun rotate(bitmap: Bitmap, degrees: Int): Bitmap = if (degrees == 0) bitmap
        else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height,
            Matrix().apply { setRotate(degrees.toFloat()) }, false)

    private fun grayscale(bitmap: Bitmap): Bitmap {
        val grayscale = ColorMatrix().apply { setSaturation(0f) }
        val contrast = ColorMatrix().apply {
            setScale(1.15f, 1.15f, 1.15f, 1f)
            array[4] = -19f
            array[9] = -19f
            array[14] = -19f
            postConcat(grayscale)
        }
        return createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).apply {
            Canvas(this).drawBitmap(bitmap, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(contrast) })
        }
    }

    private fun bounds(rect: Rect, corrected: Bitmap, angle: Int, text: String, score: Int, line: Int): OcrWord? {
        fun x(value: Int) = (value.toDouble() * OCR_GRID / corrected.width).roundToInt().coerceIn(0, OCR_GRID)
        fun y(value: Int) = (value.toDouble() * OCR_GRID / corrected.height).roundToInt().coerceIn(0, OCR_GRID)
        val a = x(rect.left)
        val b = y(rect.top)
        val c = x(rect.right)
        val d = y(rect.bottom)
        val (l, t, r, bot) = when (angle) {
            90 -> listOf(b, OCR_GRID - c, d, OCR_GRID - a)
            180 -> listOf(OCR_GRID - c, OCR_GRID - d, OCR_GRID - a, OCR_GRID - b)
            270 -> listOf(OCR_GRID - d, a, OCR_GRID - b, c)
            else -> listOf(a, b, c, d)
        }
        return OcrWord(text, l, t, r, bot, score, line).takeIf(OcrWord::valid)
    }

    override fun close() {
        api?.recycle()
        api = null
        loaded = null
    }
}
