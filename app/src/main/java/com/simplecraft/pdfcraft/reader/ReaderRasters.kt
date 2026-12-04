package com.simplecraft.pdfcraft.reader

import android.graphics.Bitmap

internal enum class ViewportPriority { VISIBLE, TILE, NEARBY, THUMBNAIL }

internal data class ViewportWork(val priority: ViewportPriority, val page: Int, val edge: Int, val tile: RenderRegion? = null)

internal fun ViewportDemand.work(count: Int, tileLimit: Int, prefetch: Boolean): List<ViewportWork> = buildList {
    visible.forEach { add(ViewportWork(ViewportPriority.VISIBLE, it, previewEdge)) }
    tiles.take(tileLimit).forEach { add(ViewportWork(ViewportPriority.TILE, page, previewEdge, it)) }
    if (prefetch) neighbour(count)?.let { add(ViewportWork(ViewportPriority.NEARBY, it, previewEdge)) }
    thumbnails.forEach { add(ViewportWork(ViewportPriority.THUMBNAIL, it, 192)) }
}

internal data class ReaderRasters(
    val geometry: Map<Int, PageGeometry> = emptyMap(),
    val previews: Map<Int, Bitmap> = emptyMap(),
    val tilePage: Int = -1,
    val tiles: Map<RenderRegion, Bitmap> = emptyMap(),
    val thumbnails: Map<Int, Bitmap> = emptyMap(),
)
