package com.simplecraft.pdfcraft.reader

import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PdfTextTest {
    @Test fun canonicalAndCaseMatchingPreserveOriginalOffsets() {
        val original = "Café / cafe\u0301 / CAFe"
        val matches = textMatches(original, TextQuery("café")).spans
        assertEquals(listOf("Café", "cafe\u0301"), matches.map { original.substring(it.start, it.end) })
        val exact = textMatches(original, TextQuery("café", matchCase = true)).spans.single()
        assertEquals("cafe\u0301", original.substring(exact.start, exact.end))
    }

    @Test fun foldedExpansionSelectsCompleteOriginalCharacter() {
        val original = "Straße"
        val span = textMatches(original, TextQuery("SS")).spans.single()
        assertEquals("ß", original.substring(span.start, span.end))
        assertTrue(textMatches("ﬃ", TextQuery("fi")).spans.isEmpty())
    }

    @Test fun wholeWordsAndPageLimitAreExplicit() {
        val input = "plan planet PLAN plan"
        assertEquals(listOf(0, 12, 17), textMatches(input, TextQuery("plan", wholeWord = true)).spans.map { it.start })
        val bounded = textMatches(input, TextQuery("plan"), limit = 2)
        assertEquals(2, bounded.spans.size)
        assertTrue(bounded.partial)
    }

    @Test fun handlesInvalidUnicodeAndChunkBoundaries() {
        assertEquals("a\uFFFDb", safeUnicode("a\uD800b"))
        assertEquals(1, unicodeEnd("x😀x", 2))
        assertEquals(3, unicodeEnd("x😀x", 3))
        assertEquals("x😀x", safeUnicode("x😀x"))
    }

    @Test fun geometryUsesSharedDisplayOrientedPagePlacement() {
        val rotated = PageGeometry(792, 612)
        val space = PdfPagePlacement(-200f, -120f, 1584f, 1224f, rotated)
        val source = PdfBox(100f, 120f, 160f, 140f)
        assertEquals(PdfBox(0f, 120f, 120f, 160f), space.rect(source))
        assertEquals(PdfPoint(130f, 130f), space.hit(PdfPoint(60f, 140f)))
        assertFalse(PdfBox(Float.NaN, 0f, 1f, 2f).valid(rotated))
        assertFalse(PdfPoint(793f, 3f).valid(rotated))
        assertFalse(PdfBoundary(index = MAX_PAGE_TEXT + 1).valid(rotated))
    }

    @Test fun webPolicyLimitsSchemesUserInfoAndLiteralHosts() {
        assertEquals("https://example.org/a?x=1", safeWebLink("https://example.org/a?x=1"))
        for (unsafe in listOf("file:///tmp/secrets", "content://private/1", "javascript:alert(1)", "intent://secret",
            "https://user:pass@example.com/", "https://127.0.0.1/", "http://[::1]/", "https://pc.local/",
            "http://example.org/\r\n", "https://example.org:99999/", "http://0x7f.0x0.0x0.0x1/")) {
            assertNull(unsafe, safeWebLink(unsafe))
        }
    }

    @Test fun progressiveSearchWrapsAndRetainsBoundedHits() = runBlocking {
        val example = PdfMatch(listOf(PdfBox(1f, 1f, 2f, 2f)))
        val start = 700
        val updates = mutableListOf<SearchProgress>()
        scanDocument(1000, start, { PdfSearchBatch(listOf(example), it == 1) }, updates::add)
        assertEquals(start, updates.first().hits.first().page)
        assertTrue(updates.first().running)
        val final = updates.last()
        assertEquals(1000, final.processed)
        assertEquals(1000, final.confirmedMatches)
        assertEquals(320, final.hits.size)
        assertEquals(0, final.hits[300].page)
        assertTrue(final.incomplete)
        assertFalse(final.running)
    }

    @Test fun cancellationStopsBeforeAnotherPage() = runBlocking {
        var visited = 0
        val job = launch {
            scanDocument(1000, 0, {
                visited++
                PdfSearchBatch(listOf(PdfMatch(listOf(PdfBox(1f, 1f, 2f, 2f)))), false)
            }) { cancel() }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(1, visited)
    }

    @Test fun speechUsesBoundedSegmentsAndInstalledOfflineVoices() {
        val text = "First sentence. " + "😀hello ".repeat(300)
        val segments = speechSegments(text, 48)
        assertTrue(segments.size > 1)
        assertTrue(segments.all { it.length <= 48 && safeUnicode(it) == it })
        assertTrue(isOfflineSpeechVoice(false, emptySet()))
        assertFalse(isOfflineSpeechVoice(true, emptySet()))
        assertFalse(isOfflineSpeechVoice(false, setOf("notInstalled")))
    }

    @Test fun classicGatePreventsAllTextInteraction() {
        assertFalse(PdfCapabilities(platformPath(29, 99)).textInteraction)
        assertFalse(PdfCapabilities(platformPath(34, 12)).links)
        assertTrue(PdfCapabilities(platformPath(34, 13)).textInteraction)
        assertTrue(PdfCapabilities(platformPath(35, 0)).links)
    }
}
