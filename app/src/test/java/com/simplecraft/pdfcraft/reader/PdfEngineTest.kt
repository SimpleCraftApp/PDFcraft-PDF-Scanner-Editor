package com.simplecraft.pdfcraft.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfEngineTest {
    @Test fun capabilityGatesFollowSdkAndExtensionFloor() {
        assertEquals(PlatformPath.CLASSIC, platformPath(29, 99))
        assertEquals(PlatformPath.CLASSIC, platformPath(34, 12))
        assertEquals(PlatformPath.EXTENSION, platformPath(30, 13))
        assertEquals(PlatformPath.EXTENSION, platformPath(34, 18))
        assertEquals(PlatformPath.ENHANCED, platformPath(35, 0))
        assertFalse(PdfCapabilities(PlatformPath.CLASSIC).passwordOpening)
        assertTrue(PdfCapabilities(PlatformPath.EXTENSION).passwordOpening)
    }

    @Test fun rotatedDisplayGeometryAndBoundingBoxStayIntact() {
        val geometry = PageGeometry(792, 612)
        val frame = RenderRegion.fit(geometry, 1080, 600)
        assertEquals(776, frame.width)
        assertEquals(600, frame.height)
        assertNull(geometry.rotationDegrees)
    }

    @Test fun tilesShareVirtualResolutionAndClipOnlyAtEdges() {
        val page = PageGeometry(2000, 1000)
        val top = RenderRegion.tile(page, 1100, 0, 0)
        val middle = RenderRegion.tile(page, 1100, 1, 0)
        val edge = RenderRegion.tile(page, 1100, 2, 1)
        assertEquals(top.fullWidth, edge.fullWidth)
        assertEquals(top.fullHeight, edge.fullHeight)
        assertEquals(top.left + top.width, middle.left)
        assertEquals(middle.left + middle.width, edge.left)
        assertEquals(76, edge.width)
        assertEquals(38, edge.height)
        assertEquals(TILE_EDGE * TILE_EDGE * 4, top.bytes)
    }

    @Test fun oversizedPagePointsDoNotDetermineAllocationSize() {
        val size = RenderRegion.fit(PageGeometry(Int.MAX_VALUE, Int.MAX_VALUE), 2048, 2048)
        assertEquals(MAX_RENDER_BYTES, size.bytes)
        assertEquals(512 * 512 * 4, RenderRegion.tile(PageGeometry(9000, 12000), MAX_VIRTUAL_EDGE, 0, 0).bytes)
    }

    @Test fun invalidAndOverflowingRegionsAreRejected() {
        assertFalse(RenderRegion(512, 512, Int.MAX_VALUE, 0, 2, 2).valid)
        assertFalse(RenderRegion(512, 512, -1, 0, 1, 1).valid)
        assertFalse(RenderRegion(32768, 32768, 0, 0, Int.MAX_VALUE, Int.MAX_VALUE).valid)
        assertFalse(RenderRegion(512, 512, 500, 0, 20, 20).valid)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidPageDimensions() {
        RenderRegion.fit(PageGeometry(0, 1), 240, 240)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOverflowingTileIndex() {
        RenderRegion.tile(PageGeometry(100, 200), 1200, Int.MAX_VALUE, 0)
    }

    @Test fun workIsCoalescedOrderedBoundedAndScopedToGeneration() {
        val region = RenderRegion(100, 100, 0, 0, 100, 100)
        fun job(page: Int, priority: RenderPriority, revision: Long = 2, generation: Long = 9) =
            RenderRequest(RenderKey(revision, page, region), generation, priority)
        val visible = job(2, RenderPriority.VISIBLE)
        val stale = job(20, RenderPriority.VISIBLE, generation = 8)
        val previousDocument = job(21, RenderPriority.VISIBLE, revision = 1)
        val queue = renderPlan(listOf(job(2, RenderPriority.THUMBNAIL), visible, stale, previousDocument,
            job(3, RenderPriority.ADJACENT)) + (4..20).map { job(it, RenderPriority.PREVIEW) }, 2, 9)
        assertEquals(8, queue.size)
        assertEquals(visible, queue.first())
        assertEquals(RenderPriority.ADJACENT, queue[1].priority)
        assertFalse(queue.contains(stale))
        assertFalse(queue.contains(previousDocument))
        assertEquals(1, queue.count { it.key == visible.key })
    }

    @Test fun cacheUsesByteBudgetAndEvictsLeastRecentlyUsedReferences() {
        val cache = RenderCache<String, ByteArray>(8) { it.size }
        val retained = byteArrayOf(1, 2, 3, 4)
        cache.put("visible", retained)
        cache.put("old", ByteArray(4))
        assertSame(retained, cache["visible"])
        cache.put("new", ByteArray(4))
        assertNull(cache["old"])
        assertEquals(8L, cache.bytes)
        cache.put("oversize", ByteArray(9))
        assertNull(cache["oversize"])
        cache.resize(0)
        assertNull(cache["visible"])
        assertEquals(0L, cache.bytes)
        assertEquals(4, retained.size)
    }

    @Test fun storageBudgetUsesRemainingBytesWithoutOverflow() {
        val budget = StagingBudget(100, 0)
        assertTrue(budget.allows(80, 20))
        assertFalse(budget.allows(80, 21))
        assertFalse(budget.allows(Long.MAX_VALUE, 1))
        assertFalse(budget.allows(80, -1))
        assertFalse(budget.allows(-1, 1))
    }
}
