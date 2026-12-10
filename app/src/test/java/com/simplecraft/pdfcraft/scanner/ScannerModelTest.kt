package com.simplecraft.pdfcraft.scanner

import com.simplecraft.pdfcraft.structural.Paper
import com.simplecraft.pdfcraft.structural.PdfImageEncoding
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ScannerModelTest {
    @Test fun cornersAreOrderedAndCrossingOrNonFiniteQuadsFail() {
        val a = Corner(.13f, .18f)
        val b = Corner(.83f, .12f)
        val c = Corner(.90f, .85f)
        val d = Corner(.20f, .91f)
        val quad = Quad(a, b, c, d)
        assertEquals(quad, Quad.ordered(listOf(d, c, a, b)))
        assertFalse(Quad(a, c, b, d).valid())
        assertFalse(quad.replace(0, Corner(Float.NaN, .3f)).valid())
        val (left, right) = quad.split(.52f)
        assertTrue(left.valid() && right.valid())
        assertEquals(left.tr, right.tl)
        assertEquals(left.br, right.bl)
        assertEquals(a.x, a.rotate(1).rotate(-1).x, .00001f)
    }

    @Test fun detectorFindsARealShapeAndTrackerSuppressesUnchangedCaptures() {
        val frame = documentFixture()
        val detected = DocumentDetection.find(frame, ScanMode.DOCUMENT)!!
        assertTrue(detected.tl.distance(Corner(.2f, .18f)) < .04f)
        assertTrue(detected.br.distance(Corner(.80f, .84f)) < .05f)
        assertNull(DocumentDetection.find(LumaFrame(40, 40, ByteArray(1600) { 80 }), ScanMode.DOCUMENT))
        val tracker = BoundaryTracker()
        assertFalse(tracker.update(frame, ScanMode.DOCUMENT).captureReady)
        repeat(6) { tracker.update(frame, ScanMode.DOCUMENT) }
        assertTrue(tracker.update(frame, ScanMode.DOCUMENT).captureReady)
        tracker.captured(frame, detected)
        repeat(8) { assertFalse(tracker.update(frame, ScanMode.DOCUMENT).captureReady) }
    }

    @Test fun outputSettingsKeepGeometryAndDoNotCopyEditedJpegs() {
        val page = ScanPage(UUID.randomUUID(), UUID.randomUUID(), ScanMode.PHOTO, null)
        assertNotEquals(page.id, page.duplicate().id)
        assertEquals(page.source, page.duplicate().source)
        assertEquals(Paper(842, 595), ScanPlacement(ScanPaper.A4).size(1200, 500))
        assertEquals(Paper(595, 842), ScanPlacement(ScanPaper.A4, PaperDirection.PORTRAIT).size(1200, 500))
        assertTrue(canCopyScanJpeg(page, ScanQuality.MAXIMUM))
        assertFalse(canCopyScanJpeg(page.copy(turns = 1), ScanQuality.MAXIMUM))
        assertFalse(canCopyScanJpeg(page.copy(tuning = Tuning(brightness = 1)), ScanQuality.MAXIMUM))
        assertFalse(canCopyScanJpeg(page, ScanQuality.BALANCED))
        assertEquals(PdfImageEncoding.BINARY, scanEncoding(Enhancement.BINARY, ScanQuality.SMALL))
        assertEquals(PdfImageEncoding.GRAY, scanEncoding(Enhancement.GRAY, ScanQuality.HIGH))
        assertEquals(PdfImageEncoding.JPEG, scanEncoding(Enhancement.COLOR, ScanQuality.BALANCED))
        assertFalse(Tuning(sharpness = 51).valid())
    }

    private fun documentFixture(): LumaFrame {
        val width = 160
        val height = 120
        return LumaFrame(width, height, ByteArray(width * height) { i ->
            val x = i % width
            val y = i / width
            val inside = y in 22..100 && x in (32 + (y - 22) / 11)..(134 - (y - 22) / 13)
            when {
                !inside -> 42
                y % 9 in 3..4 && x in 50..109 -> 110
                else -> 229
            }.toByte()
        })
    }
}
