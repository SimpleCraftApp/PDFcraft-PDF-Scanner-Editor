package com.simplecraft.pdfcraft.ui.shell

import androidx.compose.animation.animateContentSize
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import com.simplecraft.pdfcraft.ui.theme.*
import android.text.format.Formatter
import android.content.Context
import androidx.core.content.edit
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
    destination: Destination,
    openBookmarks: (String) -> Unit,
    selecting: Boolean,
    create: (() -> Unit)?,
    search: Boolean,
    folderId: String?,
    repository: DocumentRepository,
    selectPdfs: () -> Unit,
    addFolder: () -> Unit,
    refresh: () -> Unit,
    enterFolder: (String) -> Unit,
    openRecord: (String) -> Unit,
    session: DocumentSession,
    management: ManagementUi,
    selectedIds: List<String>,
    selectIds: (Set<String>) -> Unit,
    closeSearch: () -> Unit,
    manipulate: ((List<String>) -> Unit)? = null,
    organise: ((String) -> Unit)? = null,
    compress: ((List<String>) -> Unit)? = null,
    convert: ((List<String>) -> Unit)? = null,
    scan: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("files_view", Context.MODE_PRIVATE) }
    val choices = remember(destination) { libraryModes(destination) }
    val recent = destination == Destination.RECENT
    val largeText = LocalDensity.current.fontScale >= 1.5f
    var mode by rememberSaveable { mutableStateOf(choices.first()) }
    var expanded by rememberSaveable { mutableStateOf(true) }
    val reduced = LocalReducedMotion.current
    var order by rememberSaveable { mutableStateOf(DocumentOrder.entries.firstOrNull { it.name == preferences.getString("order", null) } ?: DocumentOrder.NAME) }
    var descending by rememberSaveable { mutableStateOf(preferences.getBoolean("descending", false)) }
    var grid by rememberSaveable { mutableStateOf(preferences.getBoolean("grid", false)) }
    var explicitSort by rememberSaveable { mutableStateOf(!recent && preferences.contains("order")) }
    var collectionId by rememberSaveable { mutableStateOf<Long?>(null) }
    var filter by rememberSaveable(stateSaver = filterSaver) { mutableStateOf(DocumentFilter()) }
    var filterOpen by remember { mutableStateOf(false) }
    var jumpOpen by remember { mutableStateOf(false) }
    val groups by collectResult(session.management.collections)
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
    val browsingCollections = currentMode == ViewMode.COLLECTION && collectionId == null && !search
    val searchTerm = if (search) debounced else ""
    val directory = if (folderId == null) "" else folderId
    val queryWithoutOffset = DocumentQuery(
        mode = if ((currentMode == ViewMode.FOLDER && folderId == null) ||
            (currentMode == ViewMode.COLLECTION && collectionId == null)) ViewMode.ALL else currentMode,
        folder = directory, search = searchTerm, order = order, descending = descending,
        collection = collectionId, filter = filter, sortedExplicitly = explicitSort,
    )
    val queryKey = "$search/$browsingRoots/$queryWithoutOffset"
    var previousQuery by rememberSaveable { mutableStateOf(queryKey) }
    val docsQuery = queryWithoutOffset.copy(offset = if (previousQuery == queryKey) page * PAGE_SIZE else 0)

    LaunchedEffect(selecting, selectedIds.isEmpty()) {
        if (selecting || selectedIds.isNotEmpty()) listState.scrollToItem(0)
    }
    LaunchedEffect(query) {
        delay(200)
        debounced = query
    }
    LaunchedEffect(queryKey) {
        if (previousQuery != queryKey) {
            previousQuery = queryKey
            page = 0
            folderPage = 0
            selectIds(emptySet())
            listState.scrollToItem(0)
        }
    }

    val docs by collectResult(if (browsingRoots || browsingCollections) null else remember(repository, docsQuery) { repository.documents(docsQuery) })
    val folders by collectResult(if (!search && currentMode == ViewMode.FOLDER) {
        remember(repository, directory, folderPage) { repository.folders(directory, folderPage * PAGE_SIZE) }
    } else null)
    val folder by collectResult(if (folderId != null) remember(repository, folderId) { repository.folder(folderId) } else null)
    val foundFolders by collectResult(if (search && directory.isEmpty() && searchTerm.isNotBlank()) {
        remember(session, searchTerm) { session.management.searchFolders(searchTerm) }
    } else null)
    val foundCollections = remember(groups, searchTerm, search, directory) {
        if (search && directory.isEmpty() && searchTerm.isNotBlank()) {
            val term = indexText(searchTerm.trim())
            groups?.getOrNull().orEmpty().filter { indexText(it.name).contains(term) }.take(PAGE_SIZE)
        } else emptyList()
    }
    val visible = docs?.getOrNull()?.records.orEmpty()
    val visibleIds = remember(visible) { visible.mapTo(linkedSetOf()) { it.id } }
    val selection = VisibleSelection(selectedIds.toSet()).visibleOnly(visibleIds)
    LaunchedEffect(visibleIds, docsQuery, browsingRoots, browsingCollections) {
        if (docs != null || browsingRoots || browsingCollections) {
            if (selection.ids.size != selectedIds.size) selectIds(selection.ids)
        }
    }
    val selectedGroup = groups?.getOrNull()?.firstOrNull { it.id == collectionId }
    LaunchedEffect(groups) {
        if (collectionId != null && groups?.isSuccess == true && selectedGroup == null) collectionId = null
    }
    if (filterOpen) FilterDialog(filter, { filterOpen = false }) { filter = it; filterOpen = false }
    if (jumpOpen) {
        val total = docs?.getOrNull()?.total ?: 0
        JumpPageDialog(page, (total + PAGE_SIZE - 1) / PAGE_SIZE, { jumpOpen = false }) {
            selectIds(emptySet())
            page = it
            jumpOpen = false
            scope.launch { listState.scrollToItem(0) }
        }
    }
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
                onValueChange = { query = it.take(256); selectIds(emptySet()) },
                label = { Text("Filename, folder, collection or tag") },
                leadingIcon = { ShellIcon(R.drawable.ic_shell_search) },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
        }
        item("access") {
            if (selection.ids.isNotEmpty()) {
                val selected = visible.filter { it.id in selection.ids }
                val known = selected.mapNotNull { it.metadata.bytes }
                val total = known.fold(0L) { sum, item -> if (Long.MAX_VALUE - sum < item) Long.MAX_VALUE else sum + item }
                SectionHeading("${selected.size} selected")
                if (known.isNotEmpty()) Text("${Formatter.formatFileSize(context, total)} across ${known.size} known sizes", style = Type.metadata)
                SelectionActions(
                    all = { selectIds(VisibleSelection.all(visibleIds).ids) },
                    clear = { selectIds(emptySet()) },
                    manage = { management.documents(selected, collectionId.takeIf { currentMode == ViewMode.COLLECTION }) },
                )
                if (manipulate != null && selected.isNotEmpty()) {
                    TextButton(onClick = { manipulate(selected.map { it.id }) }) {
                        Text(if (selected.size > 1) "Merge selected PDFs" else "Extract pages")
                    }
                }
                if (organise != null && selected.size == 1) {
                    TextButton(onClick = { organise(selected.single().id) }) { Text("Organise pages") }
                }
                if (compress != null && selected.isNotEmpty()) {
                    TextButton(onClick = { compress(selected.map { it.id }) }) {
                        Text(if (selected.size == 1) "Compress PDF" else "Compress ${selected.size} PDFs")
                    }
                }
                if (convert != null && selected.isNotEmpty()) {
                    TextButton(onClick = { convert(selected.map { it.id }) }) { Text("Convert selected PDFs") }
                }
            } else if (folderId == null) {
                if (selecting) SectionHeading("Tap PDFs to select")
                if (destination == Destination.FILES && !search && !selecting) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Files", Modifier.weight(1f), style = Type.screenTitle)
                        TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Hide actions" else "Show actions") }
                    }
                    Column(if (reduced) Modifier else Modifier.animateContentSize(Motion.settle())) {
                        if (expanded) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (scan != null) QuickAction("Scan", R.drawable.ic_shell_scan, true, scan)
                            QuickAction("Import", R.drawable.ic_shell_folder, false, selectPdfs)
                            if (create != null) QuickAction("Create PDF", R.drawable.ic_shell_add, false, create)
                        }
                    }
                }
                FileModes(choices, currentMode) { mode = it; collectionId = null; selectIds(emptySet()) }
                if (browsingRoots) TextButton(onClick = addFolder) { Text("Add folder") }
                if (currentMode == ViewMode.BOOKMARKS) Text("Choose a PDF to view its saved pages.", style = Type.metadata)
                if (currentMode == ViewMode.RECENT) TextButton(onClick = management.clearHistory) { Text("Clear history") }
                if (currentMode == ViewMode.LARGE) Text("PDFs with a known size of at least 10 MiB.", style = Type.metadata)
                if (selectedGroup != null && currentMode == ViewMode.COLLECTION) {
                    SectionHeading(selectedGroup.name)
                    TextButton(onClick = { collectionId = null }) { Text("All collections") }
                }
            } else {
                val currentFolder = folder?.getOrNull()
                SectionHeading(currentFolder?.name ?: "Selected folder")
                if (currentFolder != null) TextButton(onClick = { management.folder(currentFolder) }) { Text("Folder actions") }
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
                    if (!browsingRoots && !browsingCollections) {
                        TextButton(onClick = { showSort = true }) { Text("Sort") }
                        DropdownMenu(expanded = showSort, onDismissRequest = { showSort = false }) {
                            for (choice in DocumentOrder.entries) {
                                DropdownMenuItem(
                                    text = { Text(if (choice == order) "${choice.label} (selected)" else choice.label) },
                                    onClick = {
                                        order = choice; explicitSort = true; showSort = false
                                        preferences.edit { putString("order", choice.name); putBoolean("descending", descending) }
                                    },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(if (descending) "Descending · change to ascending" else "Ascending · change to descending") },
                                onClick = {
                                    descending = !descending; explicitSort = true; showSort = false
                                    preferences.edit { putString("order", order.name); putBoolean("descending", descending) }
                                },
                            )
                        }
                    }
                }
                if (!largeText && !browsingRoots && !browsingCollections) IconToggleButton(checked = grid, onCheckedChange = {
                    grid = it; preferences.edit { putBoolean("grid", it) }
                }) {
                    ShellIcon(if (grid) R.drawable.ic_shell_grid else R.drawable.ic_shell_list, "Grid layout",
                        tint = if (grid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!browsingCollections) TextButton(onClick = refresh, enabled = !status.running) { Text("Refresh") }
            }
            FileUtilityActions(filter != DocumentFilter(), { filterOpen = true }, management.duplicates)
            management.operationStatus?.let { TextButton(onClick = it) { Text("Operation status") } }
            HorizontalDivider()
        }

        if (browsingCollections) {
            item("collections-heading") {
                TextButton(onClick = { management.collection(null) }) { Text("Create collection") }
                if (groups?.getOrNull()?.isEmpty() == true) {
                    StateMessage("No collections", "Create a collection to organise PDFs without moving them.")
                }
                if (groups?.isFailure == true) Text("Collections could not be loaded.")
            }
            items(groups?.getOrNull().orEmpty(), key = { "collection-${it.id}" }) { group ->
                CollectionRow(group, { collectionId = group.id }, { management.collection(group) }, { management.collectionDelete(group) })
            }
        }
        val matchingFolders = foundFolders?.getOrNull().orEmpty()
        if (matchingFolders.isNotEmpty()) item("matching-folders") { SectionHeading("Matching folders") }
        items(matchingFolders, key = { "search-folder-${it.id}" }) { entry ->
            FolderRow(entry, onManage = { management.folder(entry) }) { enterFolder(entry.id) }
        }
        if (foundCollections.isNotEmpty()) item("matching-collections") { SectionHeading("Matching collections") }
        items(foundCollections, key = { "search-collection-${it.id}" }) { group ->
            CollectionRow(group, {
                mode = ViewMode.COLLECTION
                collectionId = group.id
                closeSearch()
            }, { management.collection(group) }, { management.collectionDelete(group) })
        }

        folders?.getOrNull()?.let { result ->
            items(result.folders, key = { "folder-${it.id}" }) { entry ->
                FolderRow(entry, onManage = { management.folder(entry) }) { enterFolder(entry.id) }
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

        if (!browsingRoots && !browsingCollections) {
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
                        currentMode == ViewMode.BOOKMARKS -> StateMessage("No bookmarked pages", "Save a page from the reader to find its PDF here.")
                        recent -> StateMessage("No recent documents", "PDFs you open will appear here.")
                        currentMode == ViewMode.FOLDER -> StateMessage("No PDFs in this folder", "Try a subfolder or refresh this location.")
                        currentMode == ViewMode.FAVOURITES -> StateMessage("No favourites", "Use a PDF’s actions to add it to favourites.")
                        currentMode == ViewMode.COLLECTION -> StateMessage("This collection is empty", "Add PDFs from their document actions.")
                        currentMode == ViewMode.LARGE -> StateMessage("No large PDFs", "This view includes PDFs of at least 10 MiB.")
                        status.running -> LoadingDocuments()
                        else -> StateMessage("No accessible PDFs", "Choose files or authorise a folder to start.")
                    }
                }
                else -> {
                    item("count") {
                        val size = if (current.knownSizes == 0) "" else
                            " · ${Formatter.formatFileSize(context, current.knownBytes)} across ${current.knownSizes} known sizes"
                        Text("${current.total} ${if (current.total == 1) "PDF" else "PDFs"}$size",
                            Modifier.padding(top = Space.compact), style = Type.metadata)
                        if (current.total > PAGE_SIZE) TextButton(onClick = { jumpOpen = true }) { Text("Jump to page") }
                    }
                    documentItems(current.records, grid && !largeText, selection, visibleIds,
                        if (currentMode == ViewMode.BOOKMARKS) openBookmarks else openRecord, selectIds, selecting,
                        currentMode.takeIf { recent && !explicitSort && (!grid || largeText) }) { document ->
                        management.documents(listOf(document), collectionId.takeIf { currentMode == ViewMode.COLLECTION })
                    }
                    if (current.total > PAGE_SIZE) item("file-pagination") {
                        Pagination("PDFs", page, current.total) {
                            selectIds(emptySet())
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
private fun FileModes(choices: List<ViewMode>, mode: ViewMode, select: (ViewMode) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.compact)) {
        for (choice in choices) {
            FilterChip(selected = mode == choice, onClick = { select(choice) }, label = { Text(choice.label) },
                shape = RoundedCornerShape(50), leadingIcon = if (mode == choice) ({ Text("✓") }) else null)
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

private fun LazyListScope.documentItems(
    documents: List<DocumentRecord>, grid: Boolean, selection: VisibleSelection, visible: Set<String>,
    open: (String) -> Unit, select: (Set<String>) -> Unit, selecting: Boolean, chronology: ViewMode?,
    manage: (DocumentRecord) -> Unit,
) {
    val toggle: (String) -> Unit = { id -> select(selection.toggle(id, visible).ids) }
    val itemClick: (String) -> Unit = if (!selecting && selection.ids.isEmpty()) open else toggle
    if (grid) {
        items(documents.chunked(2), key = { "grid-${it.first().id}" }) { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.item)) {
                pair.forEach { document ->
                    DocumentRow(document, Modifier.weight(1f), document.id in selection.ids, { toggle(document.id) }) { itemClick(document.id) }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    } else {
        fun rows(records: List<DocumentRecord>) {
            items(records, key = { "document-${it.id}" }) { document ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DocumentRow(document, Modifier.weight(1f), document.id in selection.ids, { toggle(document.id) }) { itemClick(document.id) }
                    if (!selecting && selection.ids.isEmpty()) IconButton(onClick = { manage(document) }) {
                        ShellIcon(R.drawable.ic_reader_more, "Actions for ${document.metadata.name}")
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        if (chronology == null) rows(documents) else {
            val date = DateFormat.getDateInstance()
            documents.groupBy {
                when (chronology) {
                    ViewMode.ADDED -> it.dateAdded
                    ViewMode.MODIFIED -> it.metadata.modified
                    else -> it.lastOpened
                }?.let { time -> date.format(Date(time)) } ?: "Unknown date"
            }.forEach { (day, records) ->
                item("day-$day") { Text(day, Modifier.padding(vertical = Space.compact), style = Type.section) }
                rows(records)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DocumentRow(document: DocumentRecord, modifier: Modifier, checked: Boolean = false,
    longPress: (() -> Unit)? = null, open: () -> Unit,
) {
    val context = LocalContext.current
    val metadata = remember(document.metadata, document.location.availability, context) {
        listOfNotNull(
            document.metadata.bytes?.let { Formatter.formatShortFileSize(context, it) },
            document.metadata.modified?.let { DateFormat.getDateInstance().format(Date(it)) },
            document.location.availability.takeUnless { it == Availability.AVAILABLE }?.label(),
        ).joinToString(" · ")
    }
    val source = remember { MutableInteractionSource() }
    val haptic = feedback()
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.heightIn(min = Space.touchTarget).press(source)
            .background(if (checked) colors.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(Space.corner))
            .then(if (longPress != null) Modifier.combinedClickable(interactionSource = source, indication = androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClick = open,
                onLongClick = { haptic(android.view.HapticFeedbackConstants.LONG_PRESS); longPress() }, onLongClickLabel = "Select PDF").semantics { selected = checked }
            else Modifier.clickable(interactionSource = source, indication = androidx.compose.foundation.LocalIndication.current,
                role = Role.Button, onClick = open))
            .padding(vertical = Space.compact),
        horizontalArrangement = Arrangement.spacedBy(Space.item),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val pigment = when (document.id.hashCode().and(3)) {
            0 -> colors.tertiary
            1 -> colors.onSurfaceVariant
            else -> colors.primary
        }
        androidx.compose.foundation.Canvas(Modifier.size(35.dp, 46.dp)) {
            val unit = size.width / 35f
            drawRect(androidx.compose.ui.graphics.lerp(colors.surface, pigment, .13f))
            drawRect(pigment.copy(alpha = .35f), style = androidx.compose.ui.graphics.drawscope.Stroke(unit))
            fun rule(y: Float, end: Float, weight: Float) = drawLine(pigment,
                androidx.compose.ui.geometry.Offset(5 * unit, y * unit),
                androidx.compose.ui.geometry.Offset(end * unit, y * unit), weight * unit)
            rule(7f, 27f, 2f)
            rule(11f, 19f, 1f)
            for (line in 0..4) rule(20f + line * 4, if (line == 4) 18f else 29f, .7f)
        }
        Column(Modifier.weight(1f)) {
            Text(document.metadata.name, style = Type.filename, maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (metadata.isNotEmpty()) Text(metadata, style = Type.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (checked) ShellIcon(R.drawable.ic_shell_select, tint = colors.onSecondaryContainer)
        else if (document.favourite) Text("★", Modifier.semantics { contentDescription = "Favourite" }, color = colors.tertiary)
    }
}

@Composable
private fun FolderRow(folder: FolderRecord, onManage: () -> Unit, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = Space.touchTarget)
        .padding(vertical = Space.compact), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.item)) {
        Row(Modifier.weight(1f).heightIn(min = Space.touchTarget).clickable(role = Role.Button, onClick = open),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.compact)) {
            ShellIcon(R.drawable.ic_shell_folder)
            Column(Modifier.weight(1f)) {
                Text(folder.name, style = Type.filename)
                if (folder.availability != Availability.AVAILABLE) {
                    Text(folder.availability.label(), style = Type.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        TextButton(onClick = onManage) { Text("Actions") }
    }
}

@Composable
internal fun DetailsPage(id: String, session: DocumentSession, select: () -> Unit, management: ManagementUi,
    organise: (() -> Unit)? = null, compress: (() -> Unit)? = null, convert: (() -> Unit)? = null) {
    val detail by collectResult(remember(session, id) { session.repository.details(id) })
    val annotations by collectResult(remember(session, id) { session.management.annotations(id) })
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
                    TextButton(onClick = { management.documents(listOf(document), null) }) { Text("Document actions") }
                    if (organise != null && document.location.availability == Availability.AVAILABLE)
                        TextButton(onClick = organise) { Text("Organise pages") }
                    if (compress != null && document.location.availability == Availability.AVAILABLE)
                        TextButton(onClick = compress) { Text("Compress PDF") }
                    if (convert != null && document.location.availability == Availability.AVAILABLE)
                        TextButton(onClick = convert) { Text("Convert PDF") }
                    Detail("Availability", document.location.availability.label())
                    Detail("File size", document.metadata.bytes?.let { Formatter.formatFileSize(context, it) } ?: "Unavailable")
                    Detail("Last modified", document.metadata.modified?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "Unavailable")
                    Detail("Date added", document.dateAdded?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "Unavailable")
                    Detail("Last opened", document.lastOpened?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "Unavailable")
                    Detail("Favourite", if (document.favourite) "Yes" else "No")
                    Detail("File type", document.metadata.mime ?: "PDF candidate")
                    Detail("Location", document.location.provider ?: "Android document provider")
                    Detail("Access", when (document.location.grant) {
                        Grant.PRIVATE -> "PDFcraft storage"
                        Grant.PERSISTED -> if (document.location.origin == Origin.FOLDER) "Authorised folder" else "Saved file access"
                        Grant.TEMPORARY -> "Temporary read access"
                    })
                    if (document.location.availability != Availability.AVAILABLE) {
                        TextButton(onClick = select) { Text("Choose PDF again") }
                    }
                    annotations?.getOrNull()?.let { info ->
                        SectionDivider()
                        Detail("Collections", if (info.collections.isEmpty()) "None" else "")
                        info.collections.forEach { collection ->
                            AnnotatedLabel(collection.name) { management.removeCollection(id, collection.id) }
                        }
                        Detail("Tags", if (info.tags.isEmpty()) "None" else "")
                        info.tags.forEach { tag -> AnnotatedLabel(tag) { management.removeTag(id, tag) } }
                    }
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
    Row(Modifier.padding(vertical = Space.item).semantics {
        liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
    }, horizontalArrangement = Arrangement.spacedBy(Space.compact), verticalAlignment = Alignment.CenterVertically) {
        if (!LocalReducedMotion.current) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Text("Loading documents…", style = Type.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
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

private val filterSaver = listSaver<DocumentFilter, String>(
    save = { f -> listOf(f.minimumBytes, f.modifiedAfter, f.addedAfter, f.openedAfter, f.favourite, f.origin, f.availability)
        .map { it?.toString().orEmpty() } },
    restore = { fields ->
        DocumentFilter(fields[0].toLongOrNull(), fields[1].toLongOrNull(), fields[2].toLongOrNull(),
            fields[3].toLongOrNull(), fields[4].toBooleanStrictOrNull(),
            Origin.entries.firstOrNull { it.name == fields[5] }, Availability.entries.firstOrNull { it.name == fields[6] })
    },
)

@Composable
private fun RowScope.QuickAction(label: String, icon: Int, primary: Boolean, click: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    Surface(onClick = click, modifier = Modifier.weight(1f).press(source), interactionSource = source,
        shape = RoundedCornerShape(Space.corner), color = if (primary) colors.primary else colors.surfaceVariant) {
        Column(Modifier.heightIn(min = 60.dp).padding(horizontal = 5.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
            ShellIcon(icon)
            Text(label, style = Type.caption, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}
