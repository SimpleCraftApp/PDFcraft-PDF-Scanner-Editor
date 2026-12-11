package com.simplecraft.pdfcraft.structural

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompressionContractTest {
    @Test fun targetNeverGoesBelowUserLimits() {
        val start = CompressionSettings(300, 92)
        val candidates = CompressionRequest(start, TargetCompression(64_000, 180, 70, allowGray = true)).candidates()
        assertEquals(listOf(300, 240, 180, 180), candidates.map { it.dpi })
        assertEquals(listOf(92, 81, 70, 70), candidates.map { it.quality })
        assertEquals(listOf(ImageTone.PRESERVE, ImageTone.PRESERVE, ImageTone.PRESERVE, ImageTone.GRAYSCALE),
            candidates.map { it.tone })
    }

    @Test fun targetHonoursDisabledRetriesAndDeduplicatesCandidates() {
        val start = CompressionSettings(120, 60)
        val target = TargetCompression(1024, 120, 60)
        assertEquals(listOf(start), CompressionRequest(start, target).candidates())
        assertEquals(listOf(start), CompressionRequest(start, target.copy(stronger = false)).candidates())
        assertEquals(ImageTone.PRESERVE, start.tone)
    }

    @Test fun validatesWireSettingsBeforeNativeExecution() {
        assertTrue(CompressionRequest(CompressionSettings(0, 0)).valid())
        assertFalse(CompressionRequest(CompressionSettings(0, 0, ImageTone.GRAYSCALE)).valid())
        assertFalse(CompressionRequest(CompressionSettings(300, 99)).valid())
        assertFalse(CompressionRequest(CompressionSettings(300, 92), TargetCompression(1023)).valid())
        assertFalse(CompressionRequest(CompressionSettings(300, 92), TargetCompression(1024, 301)).valid())
    }
}
