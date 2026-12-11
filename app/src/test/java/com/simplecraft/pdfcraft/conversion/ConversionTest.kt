package com.simplecraft.pdfcraft.conversion

import org.junit.Assert.*
import org.junit.Test
import java.nio.charset.CharacterCodingException

class ConversionTest {
    @Test fun rasterDimensionsAreAccurateAndBounded() {
        assertEquals(1275 to 1650, rasterSize(612, 792, 150, false))
        assertEquals(3300 to 2550, rasterSize(792, 612, 300, false))
        assertThrows(IllegalArgumentException::class.java) { rasterSize(612, 792, 600, false) }
        assertThrows(IllegalArgumentException::class.java) { rasterSize(612, 792, 300, true) }
    }

    @Test fun pagesKeepUserOrderAndRejectAmbiguousRanges() {
        val request = ConversionRequest(ConversionRoute.PDF_PNG, SelectionMode.RANGE, "5, 1–3")
        assertEquals(listOf(4, 0, 1, 2), request.pages(6, true))
        assertEquals(listOf(1, 3, 5), request.copy(pageMode = SelectionMode.EVEN).pages(6, true))
        assertThrows(IllegalArgumentException::class.java) { request.copy(ranges = "1–3, 2").pages(5, true) }
        assertThrows(IllegalArgumentException::class.java) { request.copy(pageMode = SelectionMode.ALL).pages(33, true) }
    }

    @Test fun validatesUnicodeWithoutSilentReplacement() {
        val text = "नमस्ते, שלום, العربية, 日本語 😀"
        assertEquals(text, decodeConversionText(text.toByteArray(Charsets.UTF_16)))
        assertEquals(text, decodeConversionText(byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) + text.toByteArray()))
        assertThrows(CharacterCodingException::class.java) { decodeConversionText(byteArrayOf(0xc3.toByte(), 0x28)) }
    }

    @Test fun importedMarkupCannotRetainActiveElementsOrAttributes() {
        val safe = staticHtml("<head><title>Hidden</title></head><p class=x>Read <b>this</b> &amp; that.</p><img src=x><a href=x>Link</a>")
        assertEquals("<p>Read <b>this</b> &amp; that.</p>Link", safe)
        assertEquals("&lt;vector&gt; &amp; &quot;safe&quot;", escapeHtml("<vector> & \"safe\""))
        assertTrue(markdownHtml("# Heading\n**copy**").contains("<h1>Heading</h1><b>copy</b>"))
        assertEquals("\\# PDF \\[1\\]", markdownLiteral("# PDF [1]"))
    }
}
