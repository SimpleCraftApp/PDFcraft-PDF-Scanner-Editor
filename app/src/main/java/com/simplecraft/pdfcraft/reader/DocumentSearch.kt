package com.simplecraft.pdfcraft.reader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield

internal const val MAX_DOCUMENT_HITS = 320
internal data class DocumentHit(val page: Int, val match: PdfMatch)
internal data class SearchProgress(
    val processed: Int = 0,
    val pages: Int = 0,
    val confirmedMatches: Int = 0,
    val hits: List<DocumentHit> = emptyList(),
    val incomplete: Boolean = false,
    val running: Boolean = true,
)

internal fun searchPageAt(start: Int, index: Int, count: Int): Int = (start + index) % count

internal suspend fun scanDocument(
    count: Int, start: Int, scan: suspend (Int) -> PdfSearchBatch, publish: (SearchProgress) -> Unit,
) {
    require(count in 1..MAX_PAGE_COUNT && start in 0 until count)
    var total = 0
    var incomplete = false
    val hits = ArrayList<DocumentHit>()
    for (index in 0 until count) {
        currentCoroutineContext().ensureActive()
        val page = searchPageAt(start, index, count)
        val batch = try {
            scan(page)
        } catch (error: CancellationException) {
            throw error
        } catch (error: PdfException) {
            if (error.failure in listOf(PdfFailure.WORKER_FAILED, PdfFailure.ACCESS_REVOKED,
                    PdfFailure.SOURCE_CHANGED, PdfFailure.SOURCE_UNAVAILABLE)) throw error
            PdfSearchBatch(emptyList(), true)
        }
        total += batch.matches.size
        incomplete = incomplete || batch.partial
        val oldSize = hits.size
        batch.matches.take(MAX_DOCUMENT_HITS - hits.size).forEach { hits.add(DocumentHit(page, it)) }
        val done = index + 1 == count
        if (done || hits.size != oldSize || (index + 1) % 16 == 0) {
            publish(SearchProgress(index + 1, count, total, hits.toList(), incomplete, !done))
        }
        yield()
    }
}
