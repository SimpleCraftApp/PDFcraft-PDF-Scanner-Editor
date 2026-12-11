package com.simplecraft.pdfcraft.structural

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal const val MAX_EDIT_WIRE = 24_000
internal const val MAX_EDITS = 64
internal const val EDIT_GRID = 10_000

internal enum class EditKind(val label: String) {
    HIGHLIGHT("Highlight area"), UNDERLINE("Underline"), STRIKE("Strike through"), SQUIGGLY("Squiggly underline"),
    INK("Ink"), RECTANGLE("Rectangle"), ELLIPSE("Ellipse"), ARROW("Arrow"), NOTE("Comment"), TEXT("Text box"),
    DRAWN_SIGNATURE("Draw signature"), STAMP("Stamp"), FIELD("Form value"),
}

internal data class EditPoint(val x: Int, val y: Int)

internal data class PdfEdit(
    val kind: EditKind,
    val page: Int,
    val points: List<EditPoint> = emptyList(),
    val color: Int = 0x162c57,
    val width: Int = 2,
    val field: Int = -1,
    val text: String = "",
)

internal data class EditField(val index: Int, val name: String, val value: String, val kind: Int, val options: List<String>)

internal fun editWire(edits: List<PdfEdit>): IntArray {
    if (edits.size !in 1..MAX_EDITS) fail(StructuralError.INVALID_REQUEST)
    val text = edits.map { it.text.encodeToByteArray() }
    val length = 1 + edits.indices.sumOf { 7 + 2 * edits[it].points.size + text[it].size }
    if (length > MAX_EDIT_WIRE) fail(StructuralError.SIZE_LIMIT)
    return IntArray(length).apply {
        var offset = 0
        this[offset++] = edits.size
        edits.forEachIndexed { index, e ->
            val field = e.kind == EditKind.FIELD
            val freehand = e.kind == EditKind.INK || e.kind == EditKind.DRAWN_SIGNATURE
            if (e.page !in 0 until MAX_PAGES || e.color !in 0..0xffffff || e.width !in 1..20 ||
                e.points.size !in (if (field) 0..0 else if (freehand) 2..1024 else 2..2) ||
                e.points.any { it.x !in 0..EDIT_GRID || it.y !in 0..EDIT_GRID } ||
                text[index].size > 512 || '\u0000' in e.text || (field && e.field !in 0 until 100)
            ) fail(StructuralError.INVALID_REQUEST)
            this[offset++] = e.kind.ordinal
            this[offset++] = e.page
            this[offset++] = e.color
            this[offset++] = e.width
            this[offset++] = e.points.size
            this[offset++] = e.field
            this[offset++] = text[index].size
            e.points.forEach {
                this[offset++] = it.x
                this[offset++] = it.y
            }
            text[index].forEach { this[offset++] = it.toInt() and 0xff }
        }
    }
}

internal fun readEditFields(bytes: ByteArray): List<EditField> {
    if (bytes.size !in 2..24_000) fail(StructuralError.VALIDATION_UNAVAILABLE)
    if (bytes.contentEquals(byteArrayOf(48, 58))) return emptyList()
    var offset = 0
    fun read(): String {
        val start = offset
        var length = 0
        while (offset < bytes.size && bytes[offset].toInt() in 48..57 && offset - start < 4) {
            length = length * 10 + bytes[offset++].toInt() - 48
        }
        if (offset == start || offset >= bytes.size || bytes[offset++].toInt() != 58 ||
            length !in 0..1024 || offset > bytes.size - length
        ) fail(StructuralError.WORKER)
        val value = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, offset, length)).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            fail(StructuralError.WORKER)
        }
        offset += length
        return value
    }
    fun bounded(max: Int): Int = read().toIntOrNull()?.takeIf { it in 0..max } ?: fail(StructuralError.WORKER)
    return List(bounded(100)) { index ->
        EditField(index, read(), read(), bounded(2), List(bounded(30)) { read() })
    }.also { if (offset != bytes.size) fail(StructuralError.WORKER) }
}
