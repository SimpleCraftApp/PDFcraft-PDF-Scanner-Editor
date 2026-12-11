package com.simplecraft.pdfcraft.structural

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal const val CONTENT_GRID = 10_000
internal const val MAX_CONTENT_WIRE = 9_000

internal enum class ContentKind(val label: String) { TEXT("Text"), IMAGE("Image"), RECTANGLE("Rectangle"), OCR_WORD("OCR word") }

internal enum class ContentAction {
    DELETE, WRITE_TEXT, TRANSFORM_IMAGE, DUPLICATE_IMAGE, INSERT_TEXT, INSERT_IMAGE, REPLACE_IMAGE,
    TRANSFORM_RECTANGLE, CORRECT_OCR, INSERT_RECTANGLE, REORDER,
}

internal data class ContentObject(
    val id: Int, val kind: ContentKind, val text: String, val details: String,
    val x: Int, val y: Int, val width: Int, val height: Int, val fontSize: Int, val color: Int,
    val rotation: Int, val reflected: Boolean,
) {
    val top: Int get() = if (kind == ContentKind.TEXT) (y - height).coerceAtLeast(0) else y
}

internal data class ContentPage(val objects: List<ContentObject>, val insertable: Boolean, val canReorder: Boolean)

internal data class ContentChange(
    val action: ContentAction, val page: Int, val id: Int = -1, val replacementId: Int = -1,
    val x: Int = 0, val y: Int = 0, val width: Int = 0, val height: Int = 0,
    val rotation: Int = 0, val color: Int = 0, val style: Int = 0, val text: String = "",
)

internal fun contentWire(changes: List<ContentChange>): IntArray {
    if (changes.size !in 1..48 || changes.distinctBy(ContentChange::page).size > 8)
        fail(StructuralError.INVALID_REQUEST)
    if (changes.any {
            it.page !in 0 until MAX_PAGES || it.id !in -1..999 || it.replacementId !in -1..127 ||
                listOf(it.x, it.y, it.width, it.height).any { value -> value !in 0..CONTENT_GRID } ||
                it.rotation !in listOf(0, 90, 180, 270) || it.color !in 0..0xffffff ||
                it.style !in 0..4 || it.text.length > 160 ||
                if (it.action == ContentAction.CORRECT_OCR) !validOcrCorrection(it.text)
                else it.text.any { char -> char !in ' '..'~' }
        }) fail(StructuralError.INVALID_REQUEST)
    val size = 1 + changes.sumOf { 12 + it.text.length }
    if (size > MAX_CONTENT_WIRE) fail(StructuralError.SIZE_LIMIT)
    return IntArray(size).apply {
        var offset = 0
        this[offset++] = changes.size
        for (change in changes) {
            val values = intArrayOf(change.action.ordinal, change.page, change.id, change.replacementId,
                change.x, change.y, change.width, change.height, change.rotation, change.color, change.style, change.text.length)
            values.copyInto(this, offset)
            offset += values.size
            change.text.forEach { this[offset++] = it.code }
        }
    }
}

private fun validOcrCorrection(text: String): Boolean {
    var offset = 0
    while (offset < text.length) {
        val unit = text[offset++]
        if (unit.isISOControl() || unit.code > 65533 || unit.isLowSurrogate()) return false
        if (unit.isHighSurrogate() && (offset == text.length || !text[offset++].isLowSurrogate())) return false
    }
    return text.isNotBlank()
}

internal fun readContentPage(bytes: ByteArray): ContentPage {
    if (bytes.isEmpty()) fail(StructuralError.PRESERVATION)
    if (bytes.size > 512 * 1024) fail(StructuralError.WORKER)
    var offset = 0
    fun string(): String {
        val start = offset
        var length = 0
        while (offset < bytes.size && bytes[offset].toInt() in 48..57 && offset - start < 4) {
            length = length * 10 + bytes[offset++].toInt() - 48
        }
        if (offset == start || offset >= bytes.size || bytes[offset++].toInt() != 58 ||
            length !in 0..1024 || offset > bytes.size - length) fail(StructuralError.WORKER)
        val value = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, offset, length)).toString()
        } catch (_: java.nio.charset.CharacterCodingException) { fail(StructuralError.WORKER) }
        offset += length
        return value
    }
    fun number(max: Int) = string().toIntOrNull()?.takeIf { it in 0..max } ?: fail(StructuralError.WORKER)
    val count = number(1000)
    val insertable = number(1) == 1
    val canReorder = number(1) == 1
    val objects = List(count) { id ->
        ContentObject(id, ContentKind.entries[number(ContentKind.entries.lastIndex)], string(), string(),
            number(CONTENT_GRID), number(CONTENT_GRID), number(CONTENT_GRID), number(CONTENT_GRID), number(96),
            number(0xffffff), number(270), number(1) == 1)
    }
    if (offset != bytes.size) fail(StructuralError.WORKER)
    return ContentPage(objects, insertable, canReorder)
}
