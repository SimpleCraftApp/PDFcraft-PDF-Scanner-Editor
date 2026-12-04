package com.simplecraft.pdfcraft.reader

import org.junit.Assert.*
import org.junit.Test

class ReaderViewportTest {
    @Test fun fitPageAndWidthRespectMixedAspectRatios() {
        val portrait = PageGeometry(600, 900)
        val landscape = PageGeometry(900, 600)
        assertEquals(DisplaySize(400f, 600f), fittedPage(portrait, 500f, 600f, PageFit.PAGE))
        assertEquals(DisplaySize(500f, 750f), fittedPage(portrait, 500f, 600f, PageFit.WIDTH))
        assertEquals(333.333f, fittedPage(landscape, 500f, 600f, PageFit.PAGE).height, .001f)
    }

    @Test fun zoomKeepsAFocalPointWhenPanIsInsideBounds() {
        val page = DisplaySize(1000f, 1000f)
        val zoom = ReaderZoom().transform(2f, 250f, 700f, 0f, 0f, page, page)
        assertEquals(ReaderZoom(2f, 250f, -200f), zoom)
        assertEquals(250f, (250f - 500f) * zoom.scale + 500 + zoom.x, 0f)
        assertEquals(700f, (700f - 500f) * zoom.scale + 500 + zoom.y, 0f)
    }

    @Test fun zoomRejectsInvalidInputAndClampsPan() {
        val page = DisplaySize(600f, 800f)
        val screen = DisplaySize(600f, 700f)
        assertEquals(ReaderZoom(), ReaderZoom().transform(Float.NaN, 0f, 0f, 0f, 0f, page, screen))
        val zoom = ReaderZoom().transform(90f, 300f, 350f, 100_000f, -100_000f, page, screen)
        assertEquals(8f, zoom.scale, 0f)
        assertEquals((600f * 8 - 600) / 2, zoom.x, 0f)
        assertEquals(-(800f * 8 - 700) / 2, zoom.y, 0f)
    }

    @Test fun tileOriginsStayOnOneGridAtEdges() {
        val tiles = visibleTiles(DisplaySize(1024f, 1400f), DisplaySize(1024f, 720f), ReaderZoom(3f, 500f, 400f))
        assertTrue(tiles.isNotEmpty())
        assertTrue(tiles.size <= 16)
        assertTrue(tiles.all { it.valid && it.left % 512 == 0 && it.top % 512 == 0 })
        assertEquals(1, tiles.map { it.fullWidth to it.fullHeight }.distinct().size)
        assertEquals(tiles.size, tiles.distinct().size)
        assertTrue(visibleTiles(DisplaySize(2800f, 2800f), DisplaySize(2800f, 2800f), ReaderZoom(4f), lowRam = true).size <= 9)
    }

    @Test fun currentPageUsesViewportCentreAndRestoredPositionIsBounded() {
        assertEquals(9, centredPage(listOf(VisibleItem(8, -410, 500), VisibleItem(9, 100, 500)), 0, 600))
        assertEquals(2, ReadingPosition(200, Float.NaN, ReadingMode.HORIZONTAL).bounded(3).page)
        assertEquals(0f, ReadingPosition(200, Float.NaN).bounded(3).fraction, 0f)
    }

    @Test fun interactiveWorkTakesPriorityAndThumbnailsCanBeCancelled() {
        val tile = RenderRegion(1024, 1024, 512, 0, 512, 512)
        val demand = ViewportDemand(12, visible = listOf(12, 13), direction = -1,
            tiles = listOf(tile), thumbnails = listOf(15, 16))
        val work = demand.work(20, 4, true)
        assertEquals(listOf(12, 13, 12, 11, 15, 16), work.map { it.page })
        assertEquals(listOf(ViewportPriority.VISIBLE, ViewportPriority.VISIBLE, ViewportPriority.TILE,
            ViewportPriority.NEARBY, ViewportPriority.THUMBNAIL, ViewportPriority.THUMBNAIL), work.map { it.priority })
        assertEquals(listOf(12, 13), demand.copy(thumbnails = emptyList()).work(20, 0, false).map { it.page })
    }
}
