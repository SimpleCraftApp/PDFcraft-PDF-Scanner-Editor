package com.simplecraft.pdfcraft.reader

import java.net.URI
import java.text.BreakIterator
import java.text.Normalizer
import java.util.Locale
import kotlin.math.min

internal const val MAX_PAGE_TEXT = 160_000
internal const val TEXT_CHUNK = 8_000
internal const val MAX_QUERY = 160
internal const val MAX_PAGE_MATCHES = 24
internal const val MAX_TEXT_RECTS = 64
internal const val MAX_LINKS = 32
internal const val MAX_POSITIONED_WORDS = 384

internal data class PdfPoint(val x: Float, val y: Float) {
    fun valid(page: PageGeometry) = x.isFinite() && y.isFinite() &&
        x in 0f..page.widthPoints.toFloat() && y in 0f..page.heightPoints.toFloat()
}

internal data class PdfBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun valid(page: PageGeometry) = PdfPoint(left, top).valid(page) && PdfPoint(right, bottom).valid(page) &&
        right > left && bottom > top
}

internal data class PdfBoundary(val point: PdfPoint? = null, val index: Int = -1) {
    fun valid(page: PageGeometry) = if (point == null) index in 0..MAX_PAGE_TEXT else index == -1 && point.valid(page)
}

internal data class PdfSelection(val text: String, val boxes: List<PdfBox>, val start: PdfBoundary,
    val end: PdfBoundary, val partial: Boolean = false)
internal data class PdfTextChunk(val text: String, val next: Int?, val partial: Boolean)
internal data class PdfPageText(val text: String, val partial: Boolean)
internal data class PdfPositionedWord(val text: String, val box: PdfBox)
internal data class TextQuery(val value: String, val matchCase: Boolean = false, val wholeWord: Boolean = false)
internal data class PdfMatch(val boxes: List<PdfBox>)
internal data class PdfSearchBatch(val matches: List<PdfMatch>, val partial: Boolean)
internal data class PdfLink(val boxes: List<PdfBox>, val page: Int? = null, val y: Float? = null, val url: String? = null)
internal data class TextSpan(val start: Int, val end: Int)
internal data class TextMatches(val spans: List<TextSpan>, val partial: Boolean)

internal interface PdfTextAccess {
    suspend fun textChunk(page: Int, offset: Int): PdfTextChunk
    suspend fun find(page: Int, query: TextQuery, geometry: PageGeometry): PdfSearchBatch
    suspend fun select(page: Int, start: PdfBoundary, end: PdfBoundary, geometry: PageGeometry): PdfSelection?
    suspend fun links(page: Int, geometry: PageGeometry): List<PdfLink>
    suspend fun positionedWords(page: Int): List<PdfPositionedWord> = throw PdfException(PdfFailure.TEXT_UNAVAILABLE)
}

internal fun safeUnicode(text: String): String {
    if (text.none { it.isSurrogate() }) return text
    return buildString(text.length) {
        var index = 0
        while (index < text.length) {
            val char = text[index++]
            if (char.isHighSurrogate() && index < text.length && text[index].isLowSurrogate()) {
                append(char)
                append(text[index++])
            } else append(if (char.isSurrogate()) '\uFFFD' else char)
        }
    }
}

internal fun unicodeEnd(text: String, length: Int): Int {
    val end = min(text.length, length)
    return if (end in 1 until text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end - 1
    else end
}

internal fun searchFold(text: String, matchCase: Boolean): String {
    val normalized = Normalizer.normalize(text, Normalizer.Form.NFC)
    return if (matchCase) normalized else Normalizer.normalize(
        normalized.uppercase(Locale.ROOT).lowercase(Locale.ROOT).replace('\u03C2', '\u03C3'), Normalizer.Form.NFC)
}

internal fun textMatches(text: String, query: TextQuery, limit: Int = MAX_PAGE_MATCHES): TextMatches {
    val wanted = searchFold(query.value, query.matchCase)
    if (wanted.isEmpty()) return TextMatches(emptyList(), false)
    if (text.isEmpty()) return TextMatches(emptyList(), false)
    val spans = ArrayList<TextSpan>(limit)
    val words = if (query.wholeWord) BreakIterator.getWordInstance(Locale.ROOT).apply { setText(text) } else null
    fun boundary(start: Int, stop: Int) = words == null || words.isBoundary(start) && words.isBoundary(stop)
    val folded = searchFold(text, query.matchCase)
    if (!folded.contains(wanted)) return TextMatches(emptyList(), false)
    if (text.all { it.code < 128 }) {
        var from = 0
        while (true) {
            val start = folded.indexOf(wanted, from)
            if (start < 0) break
            val stop = start + wanted.length
            if (boundary(start, stop)) {
                if (spans.size == limit) return TextMatches(spans, true)
                spans.add(TextSpan(start, stop))
            }
            from = stop
        }
    } else {
        val clusters = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }
        val normalized = StringBuilder(folded.length)
        // Offsets are populated only at complete cluster boundaries. Partial matches of expansions are omitted.
        val offsets = IntArray((text.length * 3 + 1).coerceAtLeast(folded.length + 1)) { -1 }
        var start = clusters.first()
        var end = clusters.next()
        offsets[0] = 0
        while (end != BreakIterator.DONE) {
            normalized.append(searchFold(text.substring(start, end), query.matchCase))
            if (normalized.length >= offsets.size) return TextMatches(emptyList(), true)
            offsets[normalized.length] = end
            start = end
            end = clusters.next()
        }
        var from = 0
        while (true) {
            val found = normalized.indexOf(wanted, from)
            if (found < 0) break
            val a = offsets[found]
            val b = offsets[found + wanted.length]
            if (a >= 0 && b > a && boundary(a, b)) {
                if (spans.size == limit) return TextMatches(spans, true)
                spans.add(TextSpan(a, b))
            }
            from = if (a >= 0 && b > a) found + wanted.length else found + 1
        }
    }
    return TextMatches(spans, false)
}

internal fun safeWebLink(raw: String): String? {
    if (raw.length !in 1..2048 || raw.any { it.isISOControl() || it.isWhitespace() || it == '\\' }) return null
    val link = try { URI(raw) } catch (_: java.net.URISyntaxException) { return null }
    if (link.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https") || link.isOpaque ||
        link.rawUserInfo != null || link.port !in -1..65535 || link.port == 0
    ) return null
    val host = link.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
    val tld = host.substringAfterLast('.').firstOrNull() ?: return null
    if (host.count { it == '.' } < 1 || host.endsWith(".local") || host.endsWith(".localhost") ||
        host.endsWith(".internal") || tld !in 'a'..'z'
    ) return null
    return link.toASCIIString().takeIf { it.length <= 2048 }
}

internal data class PdfPagePlacement(val x: Float, val y: Float, val width: Float, val height: Float, val page: PageGeometry) {
    fun point(pdf: PdfPoint) = PdfPoint(x + pdf.x * width / page.widthPoints, y + pdf.y * height / page.heightPoints)
    fun hit(local: PdfPoint) = PdfPoint((local.x - x) * page.widthPoints / width,
        (local.y - y) * page.heightPoints / height).takeIf { it.valid(page) }
    fun rect(box: PdfBox): PdfBox {
        val origin = point(PdfPoint(box.left, box.top))
        val end = point(PdfPoint(box.right, box.bottom))
        return PdfBox(origin.x, origin.y, end.x, end.y)
    }
}
