package com.simplecraft.pdfcraft.reader

import android.os.Bundle

internal fun PdfBoundary.toWire() = Bundle().apply {
    putInt("index", index)
    point?.let { putFloatArray("point", floatArrayOf(it.x, it.y)) }
}

internal fun checkedBoundary(bundle: Bundle?, page: PageGeometry): PdfBoundary {
    bundle ?: wireFailure()
    val point = bundle.getFloatArray("point")?.let { if (it.size != 2) wireFailure() else PdfPoint(it[0], it[1]) }
    return PdfBoundary(point, bundle.getInt("index", -1)).takeIf { it.valid(page) } ?: wireFailure()
}

internal fun PdfTextChunk.toWire() = Bundle().apply {
    putString("text", text)
    putInt("next", next ?: -1)
    putBoolean("partial", partial)
}

internal fun Bundle.readChunk(offset: Int): PdfTextChunk {
    val text = checkedText()
    val next = getInt("next", -1)
    if (next != -1 && (next !in 1..MAX_PAGE_TEXT || next != offset + text.length || text.isEmpty())) wireFailure()
    return PdfTextChunk(text, next.takeIf { it != -1 }, getBoolean("partial"))
}

internal fun PdfSearchBatch.toWire() = Bundle().apply {
    putBoolean("partial", partial)
    putInt("count", matches.size)
    matches.forEachIndexed { index, match -> putFloatArray("m$index", match.boxes.flatten()) }
}

internal fun Bundle.readMatches(page: PageGeometry): PdfSearchBatch {
    val count = checkedCount(MAX_PAGE_MATCHES)
    return PdfSearchBatch(List(count) { PdfMatch(readBoxes("m$it", page)) }, getBoolean("partial"))
}

internal fun PdfSelection?.toWire() = Bundle().apply {
    if (this@toWire != null) {
        putString("text", text)
        putFloatArray("boxes", boxes.flatten())
        putBundle("start", start.toWire())
        putBundle("stop", end.toWire())
        putBoolean("partial", partial)
    }
}

internal fun Bundle.readSelection(page: PageGeometry): PdfSelection? {
    if (!containsKey("text")) return null
    return PdfSelection(checkedText(), readBoxes("boxes", page),
        checkedBoundary(getBundle("start"), page), checkedBoundary(getBundle("stop"), page), getBoolean("partial"))
}

internal fun List<PdfLink>.linksToWire() = Bundle().apply {
    putInt("count", size)
    forEachIndexed { index, link ->
        putBundle("l$index", Bundle().apply {
            putFloatArray("boxes", link.boxes.flatten())
            link.url?.let { putString("url", it) }
            link.page?.let { putInt("page", it) }
            link.y?.let { putFloat("y", it) }
        })
    }
}

internal fun Bundle.readLinks(geometry: PageGeometry, pageCount: Int): List<PdfLink> =
    List(checkedCount(MAX_LINKS)) { index ->
        val item = getBundle("l$index") ?: wireFailure()
        val boxes = item.readBoxes("boxes", geometry)
        val page = item.getInt("page", -1)
        val url = item.getString("url")
        if (url != null) {
            if (page != -1) wireFailure()
            PdfLink(boxes, url = safeWebLink(url) ?: wireFailure())
        } else {
            if (page !in 0 until pageCount) wireFailure()
            val y = item.getFloat("y", Float.NaN).takeIf { it.isFinite() && it in 0f..1_000_000f }
            PdfLink(boxes, page = page, y = y)
        }
    }

private fun Bundle.checkedText(): String {
    val value = getString("text") ?: wireFailure()
    if (value.length > TEXT_CHUNK || safeUnicode(value) != value) wireFailure()
    return value
}

private fun Bundle.checkedCount(max: Int): Int = getInt("count", -1).takeIf { it in 0..max } ?: wireFailure()

private fun Bundle.readBoxes(key: String, page: PageGeometry): List<PdfBox> {
    val coordinates = getFloatArray(key) ?: wireFailure()
    if (coordinates.size !in 4..(MAX_TEXT_RECTS * 4) || coordinates.size % 4 != 0) wireFailure()
    return List(coordinates.size / 4) {
        val start = it * 4
        PdfBox(coordinates[start], coordinates[start + 1], coordinates[start + 2], coordinates[start + 3])
            .takeIf { rect -> rect.valid(page) } ?: wireFailure()
    }
}

private fun List<PdfBox>.flatten() = FloatArray(size * 4).also { array ->
    forEachIndexed { index, box ->
        val start = index * 4
        array[start] = box.left
        array[start + 1] = box.top
        array[start + 2] = box.right
        array[start + 3] = box.bottom
    }
}

private fun wireFailure(): Nothing = throw PdfException(PdfFailure.TEXT_UNAVAILABLE)

internal fun List<PdfPositionedWord>.positionedWordsToWire(page: PageGeometry) = Bundle().apply {
    putStringArrayList("words", ArrayList(map(PdfPositionedWord::text)))
    putFloatArray("coords", map(PdfPositionedWord::box).flatten())
    putInt("width", page.widthPoints)
    putInt("height", page.heightPoints)
}

internal fun Bundle.readPositionedWords(): List<PdfPositionedWord> {
    val words = getStringArrayList("words") ?: wireFailure()
    val coordinates = getFloatArray("coords") ?: wireFailure()
    val page = PageGeometry(getInt("width"), getInt("height"))
    if (!page.valid || words.size > MAX_POSITIONED_WORDS || coordinates.size != words.size * 4) wireFailure()
    return words.mapIndexed { index, word ->
        val start = index * 4
        val box = PdfBox(coordinates[start], coordinates[start + 1], coordinates[start + 2], coordinates[start + 3])
        if (!box.valid(page) || word.length !in 1..256 || safeUnicode(word) != word) wireFailure()
        PdfPositionedWord(word, box)
    }
}
