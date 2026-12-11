package com.simplecraft.pdfcraft.ocr

import com.simplecraft.pdfcraft.reader.PdfBox
import com.simplecraft.pdfcraft.reader.PdfPositionedWord
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

internal const val OCR_EDGE = 2048
internal const val OCR_WORDS = 1_000
internal const val OCR_PAGES = 16
internal const val OCR_WIRE = 192 * 1024
internal const val OCR_GRID = 10_000
internal val OCR_ORIENTATIONS = intArrayOf(-1, 0, 90, 180, 270)

internal data class OcrWord(
    val text: String,
    val left: Int, val top: Int, val right: Int, val bottom: Int,
    val confidence: Int, val line: Int,
) {
    fun valid() = text.isNotBlank() && text.length <= 160 && text.none { it.isISOControl() } &&
        left in 0 until right && top in 0 until bottom && right <= OCR_GRID && bottom <= OCR_GRID &&
        confidence in 0..100 && line in 0 until OCR_WORDS

    fun positioned() = PdfPositionedWord(text, PdfBox(left / 18f, top / 18f, right / 18f, bottom / 18f))
}

internal data class OcrRasterResult(val rotation: Int, val words: List<OcrWord>) {
    val text get() = words.groupBy(OcrWord::line).values.joinToString("\n") { line -> line.joinToString(" ", transform = OcrWord::text) }
}

internal data class OcrPage(val index: Int, val recognized: OcrRasterResult, val existingText: Boolean = false)

internal fun encodeOcr(result: OcrRasterResult): ByteArray {
    require(result.rotation in listOf(0, 90, 180, 270) && result.words.size <= OCR_WORDS)
    return ByteArrayOutputStream().apply {
        DataOutputStream(this).use { data ->
            data.writeShort(result.rotation)
            data.writeShort(result.words.size)
            result.words.forEach { word ->
                require(word.valid())
                data.writeShort(word.left)
                data.writeShort(word.top)
                data.writeShort(word.right)
                data.writeShort(word.bottom)
                data.writeByte(word.confidence)
                data.writeShort(word.line)
                data.writeUTF(word.text)
            }
        }
    }.toByteArray().also { require(it.size <= OCR_WIRE) }
}

internal fun decodeOcr(bytes: ByteArray): OcrRasterResult {
    require(bytes.size in 4..OCR_WIRE) { "The OCR worker could not process this page." }
    return DataInputStream(ByteArrayInputStream(bytes)).use { data ->
        val rotation = data.readUnsignedShort()
        require(rotation in listOf(0, 90, 180, 270))
        val count = data.readUnsignedShort()
        require(count <= OCR_WORDS)
        val words = List(count) {
            val l = data.readUnsignedShort()
            val t = data.readUnsignedShort()
            val r = data.readUnsignedShort()
            val b = data.readUnsignedShort()
            val confidence = data.readUnsignedByte()
            val line = data.readUnsignedShort()
            OcrWord(data.readUTF(), l, t, r, b, confidence, line).also { require(it.valid()) }
        }
        require(data.read() == -1 && words.zipWithNext().all { (a, b) -> a.line <= b.line })
        OcrRasterResult(rotation, words)
    }
}
