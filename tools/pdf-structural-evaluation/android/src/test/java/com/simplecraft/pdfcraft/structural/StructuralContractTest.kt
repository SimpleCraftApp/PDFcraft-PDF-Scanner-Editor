package com.simplecraft.pdfcraft.structural

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StructuralContractTest {
    @Test fun mergePreservesInputIndicesAndRequestedOrder() {
        val order = listOf(PageRef(1, 0), PageRef(0, 1), PageRef(1, 0))
        assertEquals(listOf(PagePlan(order)), Operation.Merge(order).plan(listOf(2, 1)))
    }

    @Test fun splitProducesCompleteOrderedNonOverlappingRanges() {
        val plan = Operation.Split(listOf(1, 4)).plan(listOf(5))
        assertEquals(listOf(listOf(0), listOf(1, 2, 3), listOf(4)), plan.map { it.pages.map(PageRef::page) })
        reject(Operation.Split(listOf(3, 1)))
        reject(Operation.Split(listOf(1, 1)))
        reject(Operation.Split(listOf(5)))
    }

    @Test fun operationsRejectInvalidIndicesAndRotation() {
        reject(Operation.Extract(listOf(-1)))
        reject(Operation.Extract(listOf(5)))
        reject(Operation.Rotate(listOf(0), 45))
        reject(Operation.Rotate(listOf(3, 3), 90))
        reject(Operation.Extract(listOf(1, 1)))
        reject(Operation.Delete((0..4).toList()))
    }

    @Test fun duplicateAndDeleteHaveExplicitPageMappings() {
        assertEquals(listOf(0, 0, 1, 2, 2, 2),
            Operation.Duplicate(listOf(0, 2, 2)).plan(listOf(3)).single().pages.map(PageRef::page))
        assertEquals(listOf(0, 2), Operation.Delete(listOf(1)).plan(listOf(3)).single().pages.map(PageRef::page))
    }

    @Test fun reorderMustBeAPermutation() {
        assertEquals(listOf(2, 0, 1), Operation.Reorder(listOf(2, 0, 1)).plan(listOf(3)).single().pages.map(PageRef::page))
        reject(Operation.Reorder(listOf(1, 2)))
        reject(Operation.Reorder(listOf(0, 2, 1, 4, 4)))
    }

    @Test fun typedNativeResponseRejectsMalformedResults() {
        val report = StructuralReport.read(intArrayOf(0, 3, METADATA_OMITTED, 1, 2, 1)).requireSuccess()
        assertEquals(3, report.pages)
        val failed = StructuralReport.read(intArrayOf(StructuralError.PASSWORD.ordinal, 0, 0, 0, 0, 0))
        assertEquals(StructuralError.PASSWORD, assertThrows(StructuralException::class.java) { failed.requireSuccess() }.error)
        assertEquals(StructuralError.WORKER, assertThrows(StructuralException::class.java) {
            StructuralReport.read(intArrayOf(0, 0, 0, 0, 0, 0))
        }.error)
        assertThrows(StructuralException::class.java) { StructuralReport.read(intArrayOf(0, 1)) }
    }

    @Test fun destinationNamesRejectTraversalAndCollisions() {
        validateNames(listOf("source independently processed.pdf"))
        listOf(listOf("../source.pdf"), listOf("x.pdf", "X.pdf"), listOf("a/b.pdf"), emptyList()).forEach {
            assertEquals(StructuralError.CONFLICT, assertThrows(StructuralException::class.java) { validateNames(it) }.error)
        }
    }

    @Test fun deadlineScalesWithSizeWithinWorkerLimits() {
        assertEquals(30, deadlineSeconds(1))
        assertEquals(286, deadlineSeconds(MAX_BYTES))
        assertEquals(286, deadlineSeconds(Long.MAX_VALUE))
    }

    private fun reject(operation: Operation) {
        assertEquals(StructuralError.INVALID_REQUEST,
            assertThrows(StructuralException::class.java) { operation.plan(listOf(5)) }.error)
    }
}
