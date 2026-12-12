package com.simplecraft.pdfcraft.reader

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.simplecraft.pdfcraft.documents.ReadingBookmark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderBookmarks(session: ReaderSession, page: Int, count: Int,
    dismiss: () -> Unit, open: (ReadingBookmark) -> Unit) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<ReadingBookmark>?>(null) }
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    var newest by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<Long?>(null) }
    var label by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    suspend fun refresh() { entries = session.bookmarks() }

    fun modify(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
                refresh()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "Bookmarks could not be updated." }
        }
    }
    LaunchedEffect(Unit) {
        try { refresh() } catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = "Bookmarks could not be loaded." }
    }
    ModalBottomSheet(onDismissRequest = dismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Bookmarks", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { newest = !newest }) { Text(if (newest) "By date" else "By page") }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { naming = -1; label = "" }) { Text("Bookmark page ${page + 1}") }
            if (selected.isNotEmpty()) TextButton(onClick = { confirmDelete = true }) { Text("Delete ${selected.size}") }
        }
        if (entries == null && message == null) CircularProgressIndicator(Modifier.padding(start = 20.dp).size(20.dp))
        if (entries?.isEmpty() == true) Text("No bookmarks", Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium)
        message?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.error) }
        val ordered = if (newest) entries.orEmpty().sortedByDescending { it.created } else entries.orEmpty()
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            items(ordered, key = { it.id }) { bookmark ->
                val available = bookmark.page in 0 until count
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = bookmark.id in selected,
                        onCheckedChange = { selected = if (it) selected + bookmark.id else selected - bookmark.id },
                        modifier = Modifier.semantics { contentDescription = "Select bookmark for page ${bookmark.page + 1}" })
                    TextButton(onClick = { open(bookmark) }, enabled = available, modifier = Modifier.weight(1f)) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(bookmark.label.ifBlank { "Page ${bookmark.page + 1}" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (bookmark.label.isNotBlank() || !available) Text(
                                if (available) "Page ${bookmark.page + 1}" else "Page no longer available",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    TextButton(onClick = { naming = bookmark.id; label = bookmark.label }) { Text("Rename") }
                }
            }
        }
    }
    naming?.let { id ->
        HerbDialog(onDismissRequest = { naming = null },
            title = { Text(if (id == -1L) "Bookmark page ${page + 1}" else "Rename bookmark") },
            text = { OutlinedTextField(label, { if (it.length <= 80) label = it }, label = { Text("Label (optional)") }, singleLine = true) },
            confirmButton = { TextButton(onClick = {
                val name = label
                naming = null
                modify {
                    message = if (id == -1L && !session.addBookmark(page, name)) {
                        "This page is already bookmarked or the bookmark limit was reached."
                    } else {
                        if (id != -1L) session.nameBookmark(id, name)
                        null
                    }
                }
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { naming = null }) { Text("Cancel") } })
    }
    if (confirmDelete) HerbDialog(onDismissRequest = { confirmDelete = false },
        title = { Text("Delete selected bookmarks?") },
        confirmButton = { TextButton(onClick = {
            val ids = selected
            selected = emptySet()
            confirmDelete = false
            modify { session.deleteBookmarks(ids) }
        }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderLinks(session: ReaderSession, page: Int, dismiss: () -> Unit, internal: (PdfLink) -> Unit) {
    val context = LocalContext.current
    var entries by remember(page) { mutableStateOf<List<PdfLink>?>(null) }
    var external by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(page) {
        try { entries = session.pageLinks(page) }
        catch (e: CancellationException) { throw e }
        catch (_: PdfException) { message = "Links could not be loaded for this page." }
    }
    ModalBottomSheet(onDismissRequest = dismiss) {
        Text("Links on page ${page + 1}", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleMedium)
        if (entries == null && message == null) CircularProgressIndicator(Modifier.padding(start = 20.dp).size(20.dp))
        if (entries?.isEmpty() == true) Text("No supported links on this page.", Modifier.padding(20.dp))
        message?.let { Text(it, Modifier.padding(20.dp)) }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp), contentPadding = PaddingValues(12.dp)) {
            items(entries.orEmpty()) { link ->
                TextButton(onClick = {
                    if (link.page != null) { internal(link); dismiss() } else external = link.url
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(link.page?.let { "Go to page ${it + 1}" } ?: link.url.orEmpty(), Modifier.fillMaxWidth(),
                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    external?.let { url ->
        HerbDialog(onDismissRequest = { external = null }, title = { Text("Open web link?") },
            text = { Text(url) },
            confirmButton = { TextButton(onClick = {
                external = null
                if (!openBrowser(context, url)) message = "No browser could open this link."
            }) { Text("Open in browser") } },
            dismissButton = { TextButton(onClick = { external = null }) { Text("Cancel") } })
    }
}

private fun openBrowser(context: Context, url: String): Boolean {
    val checked = safeWebLink(url) ?: return false
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW, checked.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
