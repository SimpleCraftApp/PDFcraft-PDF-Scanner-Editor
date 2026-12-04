package com.simplecraft.pdfcraft.reader

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal enum class ReadingMode(val label: String) { VERTICAL("Continuous"), HORIZONTAL("Horizontal"), SINGLE("Single page") }
internal enum class PageFit(val label: String) { PAGE("Fit page"), WIDTH("Fit width") }
internal enum class ReaderCanvas(val label: String) { SYSTEM("Follow theme"), DARK("Dark"), BLACK("AMOLED") }
internal enum class ReaderOrientation(val label: String) { SYSTEM("Follow system"), PORTRAIT("Portrait"), LANDSCAPE("Landscape") }
internal enum class PageTone(val label: String) { ORIGINAL("Original"), NIGHT("Night reading") }

internal data class ReadingPosition(
    val page: Int = 0,
    val fraction: Float = 0f,
    val mode: ReadingMode = ReadingMode.VERTICAL,
    val fit: PageFit = PageFit.PAGE,
) {
    fun bounded(count: Int) = copy(page = page.coerceIn(0, (count - 1).coerceAtLeast(0)),
        fraction = fraction.takeIf(Float::isFinite)?.coerceIn(0f, .99f) ?: 0f)
}

internal data class DisplaySize(val width: Float, val height: Float)

internal fun fittedPage(page: PageGeometry?, width: Float, height: Float, fit: PageFit): DisplaySize {
    val ratio = if (page != null && page.valid) page.widthPoints.toDouble() / page.heightPoints else 612.0 / 792
    val pageWidth = if (fit == PageFit.WIDTH) width else minOf(width, (height * ratio).toFloat())
    // Guard malformed/pathological aspect ratios before constructing Compose constraints.
    return DisplaySize(pageWidth.coerceAtLeast(1f), (pageWidth / ratio).toFloat().coerceIn(1f, 32768f))
}

internal data class ReaderZoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    fun transform(
        amount: Float, focalX: Float, focalY: Float, dx: Float, dy: Float,
        page: DisplaySize, screen: DisplaySize,
    ): ReaderZoom {
        if (!amount.isFinite() || amount <= 0f || !focalX.isFinite() || !focalY.isFinite() ||
            !dx.isFinite() || !dy.isFinite()
        ) return this
        val maximum = minOf(8f, MAX_VIRTUAL_EDGE / maxOf(page.width, page.height)).coerceAtLeast(1f)
        val next = (scale * amount).coerceIn(1f, maximum)
        val ratio = next / scale
        val boundX = ((page.width * next - screen.width) / 2f).coerceAtLeast(0f)
        val boundY = ((page.height * next - screen.height) / 2f).coerceAtLeast(0f)
        val xFromCentre = focalX - screen.width / 2
        val yFromCentre = focalY - screen.height / 2
        return ReaderZoom(next,
            ((x - xFromCentre) * ratio + xFromCentre + dx).coerceIn(-boundX, boundX),
            ((y - yFromCentre) * ratio + yFromCentre + dy).coerceIn(-boundY, boundY))
    }
}

internal fun visibleTiles(page: DisplaySize, screen: DisplaySize, zoom: ReaderZoom, lowRam: Boolean = false): List<RenderRegion> {
    if (zoom.scale <= 1.15f) return emptyList()
    val actualWidth = page.width * zoom.scale
    val actualHeight = page.height * zoom.scale
    if (!actualWidth.isFinite() || !actualHeight.isFinite()) return emptyList()
    // Quantise density across gestures while keeping both axes on one common grid.
    val density = minOf(1f, (if (lowRam) 1024f else 1856f) / maxOf(screen.width, screen.height))
    val edge = ((maxOf(actualWidth, actualHeight) * density / 256).roundToInt() * 256).coerceIn(512, MAX_VIRTUAL_EDGE)
    val width = (edge * (actualWidth / maxOf(actualWidth, actualHeight))).roundToInt().coerceAtLeast(1)
    val height = (edge * (actualHeight / maxOf(actualWidth, actualHeight))).roundToInt().coerceAtLeast(1)
    val left = (screen.width - actualWidth) / 2f + zoom.x
    val top = (screen.height - actualHeight) / 2f + zoom.y
    val firstX = floor(-left / actualWidth * width / TILE_EDGE).toInt().coerceIn(0, (width - 1) / TILE_EDGE)
    val lastX = (ceil((screen.width - left) / actualWidth * width / TILE_EDGE).toInt() - 1).coerceIn(firstX, (width - 1) / TILE_EDGE)
    val firstY = floor(-top / actualHeight * height / TILE_EDGE).toInt().coerceIn(0, (height - 1) / TILE_EDGE)
    val lastY = (ceil((screen.height - top) / actualHeight * height / TILE_EDGE).toInt() - 1).coerceIn(firstY, (height - 1) / TILE_EDGE)
    val centreX = (firstX + lastX) * .5f
    val centreY = (firstY + lastY) * .5f
    return (firstY..lastY).flatMap { row -> (firstX..lastX).map { column -> column to row } }
        .sortedBy { (column, row) -> abs(column - centreX) + abs(row - centreY) }
        .take(if (lowRam) 9 else 16).map { (column, row) ->
            val x = column * TILE_EDGE
            val y = row * TILE_EDGE
            RenderRegion(width, height, x, y, minOf(TILE_EDGE, width - x), minOf(TILE_EDGE, height - y))
        }
}

internal data class ViewportDemand(
    val page: Int,
    val visible: List<Int> = listOf(page),
    val direction: Int = 1,
    val previewEdge: Int = 800,
    val tiles: List<RenderRegion> = emptyList(),
    val thumbnails: List<Int> = emptyList(),
)

internal fun ViewportDemand.neighbour(count: Int): Int? =
    ((if (direction < 0) visible.minOrNull() else visible.maxOrNull()) ?: page)
        .plus(if (direction < 0) -1 else 1).takeIf { it in 0 until count }

internal data class VisibleItem(val page: Int, val offset: Int, val size: Int)

internal fun centredPage(items: List<VisibleItem>, start: Int, end: Int): Int? =
    items.minByOrNull { item -> abs(item.offset.toLong() * 2 + item.size - start - end) }?.page
