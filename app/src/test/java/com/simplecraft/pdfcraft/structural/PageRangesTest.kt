package com.simplecraft.pdfcraft.structural

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PageRangesTest {
    @Test fun keepsGroupsAndConvertsToZeroBased() {
        assertEquals(listOf(0..3, 7..7, 11..14), pageRanges(" 1 – 4, 8, 12-15 ", 20))
        assertEquals(listOf(0..3, 4..7, 8..8), fixedRanges(9, 4))
    }

    @Test fun rejectsInvalidAndOverlappingRanges() {
        listOf("", "1,", "0", "-1", "7-3", "1,1", "1-3,3-4", "2147483648", "x", "9").forEach {
            assertThrows(RangeError::class.java) { pageRanges(it, 8) }
        }
        assertThrows(RangeError::class.java) { fixedRanges(100, 1) }
    }

    @Test fun preservesSplitOrderWhileRejectingOverlap() {
        val plans = Operation.SplitRanges(listOf(4..5, 0..1)).plan(listOf(6))
        assertEquals(listOf(listOf(4, 5), listOf(0, 1)), plans.map { it.pages.map(PageRef::page) })
        assertThrows(StructuralException::class.java) { Operation.SplitRanges(listOf(0..1, 1..4)).plan(listOf(6)) }
    }

    @Test fun validatesFilenamesAndProvidesDistinctSplitNames() {
        assertEquals(listOf("章_001.pdf", "章_002.pdf"), outputNames("章.pdf", 2))
        listOf("", "CON", "../file", "bad:name", "a".repeat(85)).forEach {
            assertThrows(RangeError::class.java) { outputNames(it, 1) }
        }
    }

    @Test fun capsDuplicatesAndRefusesEmptyDeletion() {
        assertThrows(StructuralException::class.java) { Operation.Duplicate(listOf(0)).plan(listOf(MAX_PAGES)) }
        assertThrows(StructuralException::class.java) { Operation.Delete(listOf(0, 1)).plan(listOf(2)) }
        assertEquals(listOf(0, 0, 0, 1), Operation.Duplicate(listOf(0, 0)).plan(listOf(2)).single().pages.map(PageRef::page))
    }
}
