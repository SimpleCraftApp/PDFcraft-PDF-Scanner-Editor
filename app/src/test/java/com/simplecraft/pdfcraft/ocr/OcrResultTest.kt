package com.simplecraft.pdfcraft.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OcrResultTest {
    private val words = listOf(
        OcrWord("नमस्ते", 100, 200, 500, 450, 92, 0),
        OcrWord("Monde", 600, 200, 1000, 450, 96, 0),
    )

    @Test fun workerPacketRoundTripsUnicodeAndGeometry() {
        val result = OcrRasterResult(270, words)
        assertEquals(result, decodeOcr(encodeOcr(result)))
        assertEquals("नमस्ते Monde", result.text)
    }

    @Test fun workerPacketRejectsTrailingBytesAndInvalidGeometry() {
        val packet = encodeOcr(OcrRasterResult(0, words))
        assertThrows(IllegalArgumentException::class.java) { decodeOcr(packet + 1.toByte()) }
        assertThrows(IllegalArgumentException::class.java) {
            encodeOcr(OcrRasterResult(0, listOf(words.first().copy(left = -1))))
        }
    }

    @Test fun correctionsKeepOriginalBoxesAndRequireOneWordPerBox() {
        val page = OcrPage(2, OcrRasterResult(0, words))
        val fixed = correctedWords(page, "Bonjour Monde")
        assertEquals(words.first().copy(text = "Bonjour"), fixed.first())
        assertEquals(words.last(), fixed.last())
        assertThrows(IllegalArgumentException::class.java) { correctedWords(page, "One") }
    }
}
