package com.simplecraft.pdfcraft.reader

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

internal data class SelectedPage(val page: Int, val selection: PdfSelection)
internal data class ReaderMark(val boxes: List<PdfBox>, val active: Boolean = false)

internal class ReaderTextTools(private val session: ReaderSession, private val scope: CoroutineScope, private val count: Int) {
    var search by mutableStateOf(false)
        private set
    var query by mutableStateOf(TextQuery(""))
        private set
    var progress by mutableStateOf(SearchProgress(running = false))
        private set
    var activeMatch by mutableIntStateOf(-1)
        private set
    var selection by mutableStateOf<SelectedPage?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    private var searchJob: Job? = null
    private var selectionJob: Job? = null
    private var generation = 0L
    private var selectionGeneration = 0L

    fun openSearch() {
        clearSelection()
        message = null
        search = true
    }

    fun closeSearch() {
        cancelSearch()
        search = false
        query = TextQuery("")
        progress = SearchProgress(running = false)
        activeMatch = -1
        message = null
    }

    fun cancelSearch() {
        ++generation
        searchJob?.cancel()
        progress = progress.copy(running = false, incomplete = progress.running || progress.incomplete)
    }

    fun searchFor(value: TextQuery, start: Int) {
        val token = ++generation
        searchJob?.cancel()
        activeMatch = -1
        message = null
        query = value.copy(value = safeUnicode(value.value).take(unicodeEnd(value.value, MAX_QUERY)))
        val trimmed = query.copy(value = query.value.trim())
        progress = SearchProgress(pages = count, running = trimmed.value.isNotEmpty())
        if (!progress.running) return
        searchJob = scope.launch {
            delay(180)
            try {
                scanDocument(count, start.coerceIn(0, count - 1), { session.findOnPage(it, trimmed) }) {
                    if (token == generation) progress = it
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: PdfException) {
                if (token == generation) {
                    progress = progress.copy(running = false, incomplete = true)
                    message = "Search ended before the document could be checked."
                }
            }
        }
    }

    fun step(direction: Int): DocumentHit? {
        val size = progress.hits.size
        if (size == 0) return null
        activeMatch = if (activeMatch < 0) { if (direction > 0) 0 else size - 1 }
        else (activeMatch + direction + size) % size
        return progress.hits[activeMatch]
    }

    fun highlights(page: Int): List<ReaderMark> =
        progress.hits.mapIndexedNotNull { index, hit ->
            if (hit.page == page) ReaderMark(hit.match.boxes, index == activeMatch) else null
        }

    fun clearSelection() {
        ++selectionGeneration
        selectionJob?.cancel()
        selection = null
    }

    fun pickWord(page: Int, point: PdfPoint) =
        select(page, PdfBoundary(point), PdfBoundary(point), wait = false)

    fun selectAll(page: Int) = select(page, PdfBoundary(index = 0), null, wait = false)

    fun dragBoundary(first: Boolean, point: PdfPoint) {
        val old = selection ?: return
        val edge = PdfBoundary(point)
        if (first) select(old.page, edge, old.selection.end, wait = true)
        else select(old.page, old.selection.start, edge, wait = true)
    }

    private fun select(page: Int, start: PdfBoundary, end: PdfBoundary?, wait: Boolean) {
        val token = ++selectionGeneration
        selectionJob?.cancel()
        message = null
        selectionJob = scope.launch {
            try {
                if (wait) delay(36)
                val last = end ?: run {
                    val text = session.extractPage(page)
                    if (text.partial || text.text.length > TEXT_CHUNK) throw PdfException(PdfFailure.TEXT_LIMIT)
                    PdfBoundary(index = text.text.length)
                }
                val value = session.selectText(page, start, last)
                if (token == selectionGeneration) {
                    if (value != null) selection = SelectedPage(page, value)
                    else if (!wait) {
                        selection = null
                        message = "No selectable text at this position."
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PdfException) {
                if (token == selectionGeneration && !wait) message = if (e.failure == PdfFailure.TEXT_LIMIT) {
                    "Select all is limited to a complete short page. Drag to select a smaller passage."
                } else "Text selection is unavailable here."
            }
        }
    }
}

internal fun selectionHandle(placement: PdfPagePlacement, selection: PdfSelection, at: PdfPoint,
    distance: Float): Boolean? {
    val start = selection.start.point?.let(placement::point)
    val stop = selection.end.point?.let(placement::point)
    fun dist(point: PdfPoint?) = if (point == null) Float.MAX_VALUE else abs(point.x - at.x) + abs(point.y + 6 - at.y)
    val a = dist(start)
    val b = dist(stop)
    return if (minOf(a, b) > distance) null else a <= b
}

@Composable
internal fun DocumentSearchBar(tools: ReaderTextTools, page: Int, onHit: (DocumentHit) -> Unit) {
    var options by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    val query = tools.query
    val progress = tools.progress
    fun step(delta: Int) { tools.step(delta)?.let(onHit) }
    Surface(tonalElevation = 1.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(query.value, { tools.searchFor(query.copy(value = it), page) },
                    modifier = Modifier.weight(1f).focusRequester(focus), singleLine = true, label = { Text("Find in PDF") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { step(1) }))
                TextButton(onClick = { options = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Options") }
                TextButton(onClick = tools::closeSearch, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close") }
                DropdownMenu(options, { options = false }) {
                    DropdownMenuItem(text = { Text(if (query.matchCase) "Match case · On" else "Match case") },
                        onClick = { options = false; tools.searchFor(query.copy(matchCase = !query.matchCase), page) })
                    DropdownMenuItem(text = { Text(if (query.wholeWord) "Whole words · On" else "Whole words") },
                        onClick = { options = false; tools.searchFor(query.copy(wholeWord = !query.wholeWord), page) })
                    DropdownMenuItem(text = { Text("Start from this page") },
                        onClick = { options = false; tools.searchFor(query, page) })
                    DropdownMenuItem(text = { Text("Clear search") },
                        onClick = { options = false; tools.searchFor(TextQuery(""), page) })
                }
            }
            if (query.value.isNotBlank()) {
                val status = when {
                    progress.running -> "${progress.confirmedMatches} found · ${progress.processed}/${progress.pages} pages"
                    progress.incomplete -> "${progress.confirmedMatches}+ confirmed · Partial"
                    progress.confirmedMatches == 0 -> "No matches. Scanned pages may contain no text."
                    progress.confirmedMatches > progress.hits.size -> "${progress.confirmedMatches} found · First ${progress.hits.size} shown"
                    else -> "${progress.confirmedMatches} matches"
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (tools.activeMatch >= 0) "${tools.activeMatch + 1} · $status" else status,
                        Modifier.weight(1f).then(if (progress.running) Modifier else Modifier.semantics { liveRegion = LiveRegionMode.Polite }),
                        style = MaterialTheme.typography.bodySmall)
                    if (progress.running) TextButton(onClick = tools::cancelSearch) { Text("Stop") }
                    TextButton(onClick = { step(-1) }, enabled = progress.hits.isNotEmpty(),
                        modifier = Modifier.semantics { contentDescription = "Previous search match" }) { Text("Prev") }
                    TextButton(onClick = { step(1) }, enabled = progress.hits.isNotEmpty(),
                        modifier = Modifier.semantics { contentDescription = "Next search match" }) { Text("Next") }
                }
            }
        }
        HorizontalDivider()
    }
}

@Composable
internal fun SelectionActions(selection: PdfSelection, onCopy: () -> Unit, onShare: () -> Unit, onRead: () -> Unit,
    clear: () -> Unit) {
    Surface(tonalElevation = 1.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onCopy, enabled = !selection.partial) { Text("Copy") }
                TextButton(onClick = onShare, enabled = !selection.partial) { Text("Share") }
                TextButton(onClick = onRead, enabled = !selection.partial) { Text("Read aloud") }
                TextButton(onClick = clear) { Text("Clear") }
            }
            if (selection.partial) Text("Select a shorter passage.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun TextNotice(message: String, dismiss: () -> Unit) {
    HerbDialog(onDismissRequest = dismiss, text = { Text(message, Modifier.widthIn(min = 160.dp)) },
        confirmButton = { TextButton(onClick = dismiss) { Text("OK") } })
}
