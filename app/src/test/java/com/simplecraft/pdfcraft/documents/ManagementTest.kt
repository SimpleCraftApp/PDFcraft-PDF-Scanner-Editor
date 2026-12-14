package com.simplecraft.pdfcraft.documents

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class ManagementTest {
    @Test fun selectionCannotCrossIntoAnotherDestination() {
        val visible = setOf("first", "second")
        val selected = VisibleSelection().toggle("first", visible).toggle("second", visible)
        assertEquals(visible, selected.ids)
        assertEquals(emptySet<String>(), selected.visibleOnly(setOf("third")).ids)
    }

    @Test fun selectionCanOnlyContainCurrentPageAndRestoresItsVisibleSubset() {
        val visible = linkedSetOf("a", "b", "c")
        val previous = VisibleSelection(setOf("a", "b", "stale"))
        assertEquals(setOf("b"), previous.visibleOnly(setOf("b", "d")).ids)
        assertEquals(previous, previous.toggle("offscreen", visible))
        assertEquals(setOf("a", "b"), VisibleSelection.all(visible).toggle("c", visible).ids)
        assertEquals(MAX_BATCH, VisibleSelection.all((1..400).map(Int::toString).toSet()).ids.size)
    }

    @Test fun namesCannotTraversePathsAndConflictPolicyNeverReturnsAnExistingName() {
        for (name in listOf("../Test.pdf", "sub\\file.pdf", ".pdf", "Report.pdf ", "a\u202e.pdf", "a\n.pdf", "a".repeat(240) + ".pdf")) {
            assertFalse(name, validPdfName(name))
        }
        assertTrue(validPdfName("résumé.PDF"))
        val taken = setOf("RÉSUMÉ.pdf", "résumé (2).pdf").mapTo(HashSet(), ::indexText)
        assertNull(unusedPdfName("résumé.pdf", taken, keepBoth = false))
        assertEquals("résumé (3).pdf", unusedPdfName("résumé.pdf", taken, keepBoth = true))
        assertEquals(indexText("Straße"), indexText("STRASSE"))
        assertEquals(indexText("re\u0301sume\u0301"), indexText("résumé"))
    }

    @Test fun batchRenamePreviewRetainsExtensionsAndCombinesSupportedTransforms() {
        val result = RenamePlan(prefix = "Work-", suffix = "-2026", find = "old", replace = "new", number = true)
            .preview(listOf("old one.PDF", "old two.pdf"))
        assertEquals(listOf("1-Work-new one-2026.pdf", "2-Work-new two-2026.pdf"), result)
        assertEquals(listOf("one.pdf", "one.pdf"), RenamePlan(find = "old-", replace = "").preview(listOf("old-one.pdf", "one.pdf")))
    }

    @Test fun streamedCopyMatchesFingerprintAndExactComparisonAcrossBufferBoundaries() {
        val source = ByteArray(420_003) { (it % 255).toByte() }
        val output = ByteArrayOutputStream()
        val digest = streamFingerprint(ByteArrayInputStream(source), output) {}
        assertEquals(source.size.toLong(), digest.bytes)
        assertEquals(digest, streamFingerprint(ByteArrayInputStream(output.toByteArray()), null) {})
        assertTrue(identicalStreams(ByteArrayInputStream(source), ByteArrayInputStream(output.toByteArray())) {})
        val changed = source.copyOf().also { it[65536] = 3 }
        assertFalse(identicalStreams(ByteArrayInputStream(source), ByteArrayInputStream(changed)) {})
        assertFalse(identicalStreams(ByteArrayInputStream(source), ByteArrayInputStream(source.copyOf(source.size - 1))) {})
    }

    @Test fun cancelledOrInterruptedTransferDoesNotYieldASuccessFingerprint() {
        val output = ByteArrayOutputStream()
        var blocks = 0
        assertThrows(CancellationException::class.java) {
            streamFingerprint(ByteArrayInputStream(ByteArray(260_000)), output) {
                if (++blocks > 2) throw CancellationException()
            }
        }
        assertTrue(output.size() in 1 until 260_000)
        val invalid = object : InputStream() {
            override fun read(): Int = throw IOException("Source disconnected")
        }
        assertThrows(IOException::class.java) { streamFingerprint(invalid, null) {} }
    }
}
