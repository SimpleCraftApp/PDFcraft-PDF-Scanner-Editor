package com.simplecraft.pdfcraft.reader

import android.annotation.SuppressLint
import android.graphics.Point
import android.graphics.RectF
import android.graphics.pdf.content.PdfPageGotoLinkContent
import android.graphics.pdf.content.PdfPageLinkContent
import android.graphics.pdf.content.PdfPageTextContent
import android.graphics.pdf.models.PageMatchBounds
import android.graphics.pdf.models.selection.PageSelection
import android.graphics.pdf.models.selection.SelectionBoundary
import kotlin.math.roundToInt

/** Instantiated only inside the enhanced or extension renderer while its page handle is open. */
@SuppressLint("NewApi")
internal class FrameworkTextPage(
    val geometry: PageGeometry,
    private val contents: () -> List<PdfPageTextContent>,
    private val selection: (SelectionBoundary, SelectionBoundary) -> PageSelection?,
    private val matches: (String) -> List<PageMatchBounds>,
    private val external: () -> List<PdfPageLinkContent>,
    private val destinations: () -> List<PdfPageGotoLinkContent>,
) {
    fun text(): PdfPageText = collect(contents(), MAX_PAGE_TEXT)

    fun positionedWords(): List<PdfPositionedWord> {
        val source = contents()
        val text = collect(source, MAX_PAGE_TEXT)
        if (text.partial) throw PdfException(PdfFailure.TEXT_LIMIT)
        val tokens = Regex("[^\\s\\p{Z}]+").findAll(text.text).take(MAX_POSITIONED_WORDS + 1).toList()
        if (tokens.size > MAX_POSITIONED_WORDS || tokens.any { it.value.length > 256 }) throw PdfException(PdfFailure.TEXT_LIMIT)
        val runs = source.asSequence().filter { it.text.isNotBlank() }.take(MAX_POSITIONED_WORDS + 1).toList()
        if (runs.size == tokens.size && runs.map { it.text.trim() } == tokens.map { it.value }) {
            val direct = runs.mapNotNull { part -> part.bounds.singleOrNull()?.let(::box)?.let { PdfPositionedWord(part.text.trim(), it) } }
            if (direct.size == tokens.size) return direct
        }
        return tokens.map { token ->
            val result = select(PdfBoundary(index = token.range.first), PdfBoundary(index = token.range.last + 1))
                ?: throw PdfException(PdfFailure.TEXT_UNAVAILABLE)
            if (result.partial || result.text.trim() != token.value || result.boxes.isEmpty()) throw PdfException(PdfFailure.TEXT_UNAVAILABLE)
            val rects = result.boxes
            val joined = PdfBox(rects.minOf(PdfBox::left), rects.minOf(PdfBox::top), rects.maxOf(PdfBox::right), rects.maxOf(PdfBox::bottom))
            PdfPositionedWord(token.value, joined)
        }
    }

    fun select(start: PdfBoundary, end: PdfBoundary): PdfSelection? {
        if (!start.valid(geometry) || !end.valid(geometry)) throw PdfException(PdfFailure.INVALID_PAGE)
        val selected = selection(start.native(), end.native()) ?: return null
        val contents = selected.selectedTextContents
        val text = collect(contents, TEXT_CHUNK)
        val boxes = contents.asSequence().flatMap { it.bounds.asSequence() }.map(::box)
            .take(MAX_TEXT_RECTS + 1).toList()
        val visible = boxes.take(MAX_TEXT_RECTS).filterNotNull()
        val first = boundary(selected.start) ?: return null
        val last = boundary(selected.stop) ?: return null
        return if (text.text.isEmpty() || visible.isEmpty()) null
        else PdfSelection(text.text, visible, first, last, text.partial || boxes.size > MAX_TEXT_RECTS || null in boxes)
    }

    fun find(text: PdfPageText, query: TextQuery): PdfSearchBatch {
        val candidates = textMatches(text.text, query)
        val normalized = searchFold(query.value, query.matchCase)
        val output = ArrayList<PdfMatch>(candidates.spans.size)
        var partial = text.partial || candidates.partial
        // The platform's native matches offer an additional exact range for ordinary queries.
        // Option-filtered or canonically equivalent matches use validated selection geometry.
        var direct: Map<Int, List<PdfBox>>? = null
        for (span in candidates.spans) {
            val selected = try { select(PdfBoundary(index = span.start), PdfBoundary(index = span.end)) }
            catch (_: IllegalArgumentException) { null }
            val exact = selected?.takeIf { !it.partial && searchFold(it.text, query.matchCase) == normalized }
            if (exact != null) {
                output.add(PdfMatch(exact.boxes))
            } else if (!query.matchCase && !query.wholeWord) {
                if (direct == null) direct = matches(query.value).asSequence().take(4 * MAX_PAGE_MATCHES)
                    .filter { it.bounds.size in 1..MAX_TEXT_RECTS }
                    .mapNotNull { hit ->
                        val boxes = hit.bounds.mapNotNull(::box)
                        if (boxes.size == hit.bounds.size) hit.textStartIndex to boxes else null
                    }.toMap()
                val native = direct[span.start]
                if (!native.isNullOrEmpty()) output.add(PdfMatch(native)) else partial = true
            } else partial = true
        }
        return PdfSearchBatch(output, partial)
    }

    fun links(count: Int): List<PdfLink> = buildList {
        for (link in destinations().take(MAX_LINKS)) {
            val destination = link.destination
            val boxes = link.bounds.asSequence().mapNotNull(::box).take(MAX_TEXT_RECTS).toList()
            if (boxes.isNotEmpty() && destination.pageNumber in 0 until count) {
                add(PdfLink(boxes, page = destination.pageNumber,
                    y = destination.yCoordinate.takeIf { it.isFinite() && it in 0f..1_000_000f }))
            }
        }
        for (link in external().take(MAX_LINKS - size)) {
            val url = safeWebLink(link.uri.toString()) ?: continue
            val boxes = link.bounds.asSequence().mapNotNull(::box).take(MAX_TEXT_RECTS).toList()
            if (boxes.isNotEmpty()) add(PdfLink(boxes, url = url))
        }
    }

    private fun collect(contents: List<PdfPageTextContent>, max: Int): PdfPageText {
        val output = StringBuilder()
        var partial = false
        for (part in contents) {
            val text = part.text
            val left = max - output.length
            if (left == 0) { partial = true; break }
            val length = unicodeEnd(text, left)
            output.append(text, 0, length)
            if (length < text.length) { partial = true; break }
        }
        val raw = output.toString()
        val safe = safeUnicode(raw)
        return PdfPageText(safe, partial || raw != safe)
    }

    private fun PdfBoundary.native(): SelectionBoundary = point?.let {
        SelectionBoundary(Point(it.x.roundToInt(), it.y.roundToInt()))
    } ?: SelectionBoundary(index)

    private fun boundary(boundary: SelectionBoundary): PdfBoundary? {
        val point = boundary.point?.let { PdfPoint(it.x.toFloat(), it.y.toFloat()) }
        // Keep the native handle position. Some renderers only report the character index.
        val index = boundary.index
        if (point != null && point.valid(geometry)) return PdfBoundary(point)
        return PdfBoundary(index = index).takeIf { it.valid(geometry) }
    }

    private fun box(rect: RectF): PdfBox? {
        if (!geometry.valid || !rect.left.isFinite() || !rect.top.isFinite() ||
            !rect.right.isFinite() || !rect.bottom.isFinite()) return null
        val w = geometry.widthPoints.toFloat()
        val h = geometry.heightPoints.toFloat()
        // Only trim page-edge rounding. Do not turn out-of-range geometry into a plausible hit.
        if (rect.left < -1f || rect.top < -1f || rect.right > w + 1f || rect.bottom > h + 1f) return null
        return PdfBox(rect.left.coerceIn(0f, w), rect.top.coerceIn(0f, h),
            rect.right.coerceIn(0f, w), rect.bottom.coerceIn(0f, h)).takeIf { it.valid(geometry) }
    }
}
