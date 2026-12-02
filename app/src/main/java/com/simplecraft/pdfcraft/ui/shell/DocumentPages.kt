package com.simplecraft.pdfcraft.ui.shell

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.R
import com.simplecraft.pdfcraft.documents.*
import com.simplecraft.pdfcraft.ui.components.SectionHeading
import com.simplecraft.pdfcraft.ui.theme.DocumentSpacing as Space
import com.simplecraft.pdfcraft.ui.theme.DocumentTypography as Type
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
internal fun FilesPage(
    search: Boolean,
    folderId: String?,
    repository: DocumentRepository,
    openPdf: () -> Unit,
    selectPdfs: () -> Unit,
    addFolder: () -> Unit,
    refresh: () -> Unit,
    enterFolder: (String) -> Unit,
    openRecord: (String) -> Unit,
) {
    var mode by rememberSaveable { mutableStateOf(ViewMode.ALL) }
    var order by rememberSaveable { mutableStateOf(DocumentOrder.NAME) }
    var descending by rememberSaveable { mutableStateOf(false) }
    var grid by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var debounced by remember { mutableStateOf(query) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var folderPage by rememberSaveable { mutableIntStateOf(0) }
    var showSort by remember { mutableStateOf(false) }
    val status by repository.status.collectAsState()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val currentMode = if (folderId != null) ViewMode.FOLDER else mode
    val browsingRoots = currentMode == ViewMode.FOLDER && folderId == null && !search
    val searchTerm = if (search) debounced else ""
    val directory = if (folderId == null) "" else folderId
    val queryWithoutOffset = DocumentQuery(
        mode = if (browsingRoots || (search && folderId == null && currentMode == ViewMode.FOLDER)) ViewMode.ALL else currentMode,
        folder = directory, search = searchTerm, order = order, descending = descending,
    )
    val queryKey = "$search/$browsingRoots/$queryWithoutOffset"
    var previousQuery by rememberSaveable { mutableStateOf(queryKey) }
    val docsQuery = queryWithoutOffset.copy(offset = if (previousQuery == queryKey) page * PAGE_SIZE else 0)

    LaunchedEffect(query) {
        delay(240)
        debounced = query
    }
    LaunchedEffect(queryKey) {
        if (previousQuery != queryKey) {
            previousQuery = queryKey
            page = 0
            folderPage = 0
            listState.scrollToItem(0)
        }
    }

    val docs by collectResult(if (browsingRoots) null else remember(repository, docsQuery) { repository.documents(docsQuery) })
    val folders by collectResult(if (!search && currentMode == ViewMode.FOLDER) {
        remember(repository, directory, folderPage) { repository.folders(directory, folderPage * PAGE_SIZE) }
    } else null)
    val folder by collectResult(if (folderId != null) remember(repository, folderId) { repository.folder(folderId) } else null)
    LaunchedEffect(docs, folders) {
        docs?.getOrNull()?.let { if (page > 0 && page * PAGE_SIZE >= it.total) page = 0 }
        folders?.getOrNull()?.let { if (folderPage > 0 && folderPage * PAGE_SIZE >= it.total) folderPage = 0 }
    }

    LazyColumn(
        Modifier.widthIn(max = 720.dp).fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(horizontal = Space.screen, vertical = Space.item),
    ) {
        if (search) item("search") {
            val focus = remember { FocusRequester() }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(256) },
                label = { Text("Search document names") },
                leadingIcon = { ShellIcon(R.drawable.ic_shell_search) },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
        }
        item("access") {
            if (folderId == null) {
                AccessActions(openPdf, selectPdfs, addFolder)
                Text("PDFcraft can find PDFs in folders you authorise and files you select.", style = Type.metadata,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                FileModes(currentMode) { mode = it }
            } else {
                val currentFolder = folder?.getOrNull()
                SectionHeading(currentFolder?.name ?: "Selected folder")
                if (currentFolder?.availability?.let { it != Availability.AVAILABLE } == true) {
                    StateMessage("Folder access is unavailable", "Reconnect the location or use Add folder to authorise it again.") {
                        TextButton(onClick = addFolder) { Text("Add folder") }
                    }
                }
            }
            if (status.running) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Finding PDFs…", Modifier.weight(1f), style = Type.metadata)
                    TextButton(onClick = repository::cancelDiscovery) { Text("Cancel refresh") }
                }
            } else {
                status.message?.let { Text(it, style = Type.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        item("list-options") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (!browsingRoots && currentMode != ViewMode.RECENT) {
                        TextButton(onClick = { showSort = true }) { Text("Sort") }
                        DropdownMenu(expanded = showSort, onDismissRequest = { showSort = false }) {
                            for (choice in DocumentOrder.entries) {
                                DropdownMenuItem(
                                    text = { Text(if (choice == order) "${choice.label} (selected)" else choice.label) },
                                    onClick = { order = choice; showSort = false },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(if (descending) "Descending · change to ascending" else "Ascending · change to descending") },
                                onClick = { descending = !descending; showSort = false },
                            )
                        }
                    } else if (currentMode == ViewMode.RECENT) {
                        Text("Most recently opened", style = Type.metadata)
                    }
                }
                if (!browsingRoots) IconToggleButton(checked = grid, onCheckedChange = { grid = it }) {
                    ShellIcon(if (grid) R.drawable.ic_shell_grid else R.drawable.ic_shell_list, "Grid layout",
                        tint = if (grid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = refresh, enabled = !status.running) { Text("Refresh") }
            }
            HorizontalDivider()
        }

        folders?.getOrNull()?.let { result ->
            items(result.folders, key = { "folder-${it.id}" }) { entry ->
                FolderRow(entry) { enterFolder(entry.id) }
            }
            if (result.total > PAGE_SIZE) item("folder-pagination") {
                Pagination("Folders", folderPage, result.total) {
                    folderPage = it
                    scope.launch { listState.scrollToItem(0) }
                }
            }
            if (browsingRoots && result.total == 0) item("empty-folders") {
                StateMessage("No folders added", "Add a folder to discover PDFs in it and its subfolders.") {
                    TextButton(onClick = addFolder) { Text("Add folder") }
                }
            }
        }
        if (folders?.isFailure == true) item("folder-error") {
            StateMessage("Folders unavailable", "The local index could not load folders.") {
                TextButton(onClick = refresh) { Text("Try again") }
            }
        }
        if (browsingRoots && folders == null) item("folder-loading") { LoadingDocuments() }

        if (!browsingRoots) {
            val current = docs?.getOrNull()
            when {
                docs == null -> item("loading") { LoadingDocuments() }
                current == null -> item("error") {
                    StateMessage("Documents unavailable", "The local index could not load these files.") {
                        TextButton(onClick = refresh) { Text("Try again") }
                    }
                }
                current.total == 0 -> item("empty") {
                    when {
                        searchTerm.isNotBlank() -> StateMessage("No matching PDFs", "Try a different filename.")
                        currentMode == ViewMode.RECENT -> StateMessage("No recent documents", "PDFs you open will appear here.")
                        currentMode == ViewMode.FOLDER -> StateMessage("No PDFs in this folder", "Try a subfolder or refresh this location.")
                        status.running -> LoadingDocuments()
                        else -> StateMessage("No accessible PDFs", "Choose files or authorise a folder to start.")
                    }
                }
                else -> {
                    item("count") {
                        Text(if (current.total == 1) "1 PDF" else "${current.total} PDFs",
                            Modifier.padding(top = Space.compact), style = Type.metadata)
                    }
                    documentItems(current.records, grid, openRecord)
                    if (current.total > PAGE_SIZE) item("file-pagination") {
                        Pagination("PDFs", page, current.total) {
                            page = it
                            scope.launch { listState.scrollToItem(0) }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccessActions(open: () -> Unit, select: () -> Unit, add: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.compact)) {
        TextButton(onClick = open) { Text("Open PDF") }
        TextButton(onClick = select) { Text("Select PDFs") }
        TextButton(onClick = add) { Text("Add folder") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FileModes(mode: ViewMode, select: (ViewMode) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.compact)) {
        for (choice in ViewMode.entries) {
            val label = when (choice) {
                ViewMode.ALL -> "All"
                ViewMode.RECENT -> "Recent"
                ViewMode.FOLDER -> "Folders"
            }
            FilterChip(selected = mode == choice, onClick = { select(choice) }, label = { Text(label) })
        }
    }
}

@Composable
private fun Pagination(label: String, page: Int, total: Int, onPage: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = Space.item)) {
        val start = page * PAGE_SIZE + 1
        val end = minOf(start + PAGE_SIZE - 1, total)
        Text("$label $start–$end of $total", style = Type.metadata)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.compact)) {
            TextButton(onClick = { onPage(page - 1) }, enabled = page > 0) { Text("Previous") }
            TextButton(onClick = { onPage(page + 1) }, enabled = end < total) { Text("Next") }
        }
    }
}

private fun LazyListScope.documentItems(documents: List<DocumentRecord>, grid: Boolean, open: (String) -> Unit) {
    if (grid) {
        items(documents.chunked(2), key = { "grid-${it.first().id}" }) { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.item)) {
                pair.forEach { document -> DocumentRow(document, Modifier.weight(1f)) { open(document.id) } }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    } else {
        items(documents, key = { "document-${it.id}" }) { document ->
            DocumentRow(document, Modifier.fillMaxWidth()) { open(document.id) }
        }
    }
}

@Composable
internal fun DocumentRow(document: DocumentRecord, modifier: Modifier, open: () -> Unit) {
    val context = LocalContext.current
    val metadata = remember(document.metadata, document.location.availability, context) {
        listOfNotNull(
            document.metadata.bytes?.let { Formatter.formatShortFileSize(context, it) },
            document.metadata.modified?.let { DateFormat.getDateInstance().format(Date(it)) },
            document.location.availability.takeUnless { it == Availability.AVAILABLE }?.label(),
        ).joinToString(" · ")
    }
    Row(
        modifier.heightIn(min = Space.touchTarget).clickable(role = Role.Button, onClick = open)
            .padding(vertical = Space.compact),
        horizontalArrangement = Arrangement.spacedBy(Space.item),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ShellIcon(R.drawable.ic_shell_document)
        Column(Modifier.weight(1f)) {
            Text(document.metadata.name, style = Type.filename, maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (metadata.isNotEmpty()) Text(metadata, style = Type.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FolderRow(folder: FolderRecord, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = Space.touchTarget).clickable(role = Role.Button, onClick = open)
        .padding(vertical = Space.compact), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.item)) {
        ShellIcon(R.drawable.ic_shell_folder)
        Column(Modifier.weight(1f)) {
            Text(folder.name, style = Type.filename)
            if (folder.availability != Availability.AVAILABLE) {
                Text(folder.availability.label(), style = Type.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        ShellIcon(R.drawable.ic_shell_forward)
    }
}

@Composable
internal fun DetailsPage(id: String, repository: DocumentRepository, checking: Boolean, select: () -> Unit) {
    val detail by collectResult(remember(repository, id) { repository.details(id) })
    val document = detail?.getOrNull()
    val context = LocalContext.current
    LazyColumn(
        Modifier.widthIn(max = 720.dp).fillMaxSize(),
        contentPadding = PaddingValues(horizontal = Space.screen, vertical = Space.item),
        verticalArrangement = Arrangement.spacedBy(Space.item),
    ) {
        item("metadata") {
            when {
                detail == null -> LoadingDocuments()
                document == null -> StateMessage("Document unavailable", "Choose the PDF again to restore access.") {
                    TextButton(onClick = select) { Text("Choose PDF") }
                }
                else -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.compact)) {
                        ShellIcon(R.drawable.ic_shell_document)
                        SectionHeading(document.metadata.name)
                    }
                    SectionDivider()
                    Detail("Availability", if (checking) "Checking access…" else document.location.availability.label())
                    Detail("File size", document.metadata.bytes?.let { Formatter.formatFileSize(context, it) } ?: "Unavailable")
                    Detail("Last modified", document.metadata.modified?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "Unavailable")
                    Detail("File type", document.metadata.mime ?: "PDF candidate")
                    Detail("Location", document.location.provider ?: "Android document provider")
                    Detail("Access", when (document.location.grant) {
                        Grant.PRIVATE -> "PDFcraft storage"
                        Grant.PERSISTED -> if (document.location.origin == Origin.FOLDER) "Authorised folder" else "Saved file access"
                        Grant.TEMPORARY -> "Temporary read access"
                    })
                    if (!checking && document.location.availability != Availability.AVAILABLE) {
                        TextButton(onClick = select) { Text("Choose PDF again") }
                    }
                    SectionDivider()
                    Text("PDF viewing and editing are planned for a later stage.",
                        style = Type.body, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Column(Modifier.padding(vertical = Space.compact)) {
        Text(label, style = Type.label)
        Text(value, style = Type.body, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LoadingDocuments() {
    Text("Loading documents…", Modifier.padding(vertical = Space.item), style = Type.body)
}

private fun Availability.label() = when (this) {
    Availability.AVAILABLE -> "Available"
    Availability.REVOKED -> "Access required"
    Availability.MISSING -> "File unavailable"
    Availability.UNREACHABLE -> "Provider unavailable"
}

@Composable
internal fun <T> collectResult(flow: kotlinx.coroutines.flow.Flow<Result<T>>?): State<Result<T>?> =
    produceState<Result<T>?>(null, flow) {
        value = null
        flow?.collect { value = it }
    }
