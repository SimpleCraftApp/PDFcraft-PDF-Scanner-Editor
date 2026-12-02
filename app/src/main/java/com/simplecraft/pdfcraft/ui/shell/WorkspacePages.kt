package com.simplecraft.pdfcraft.ui.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.R
import com.simplecraft.pdfcraft.ui.components.SectionHeading
import com.simplecraft.pdfcraft.ui.theme.DocumentSpacing as Space
import com.simplecraft.pdfcraft.ui.theme.DocumentTypography as Type
import java.text.DateFormat
import java.util.Date

@Composable
internal fun HomePage(documents: DocumentsState, openPdf: () -> Unit, allTools: () -> Unit) {
    LazyColumn(
        Modifier.widthIn(max = 720.dp).fillMaxWidth().fillMaxHeight(),
        contentPadding = PaddingValues(horizontal = Space.screen, vertical = Space.item),
    ) {
        item("actions") {
            SectionHeading("Get started")
            val open = ToolRegistry.openPdf
            Button(
                onClick = openPdf,
                modifier = Modifier.fillMaxWidth().padding(top = Space.compact).heightIn(min = Space.touchTarget),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(Space.corner),
            ) {
                ShellIcon(open.icon)
                Spacer(Modifier.width(Space.compact))
                Text(open.label, style = Type.label)
            }
            ToolRegistry.homeActions.filter { it.id != open.id }.forEach { ToolRow(it, openPdf) }
        }
        item("recent") {
            SectionDivider()
            SectionHeading("Recent documents")
        }
        when (documents) {
            DocumentsState.Loading -> item("recent-loading") { DocumentLoading() }
            is DocumentsState.Error -> item("recent-error") { StateMessage("Recents unavailable", documents.message) }
            is DocumentsState.Ready -> {
                val recent = documents.documents.forDisplay(FileFilter.RECENT, "", FileSort.RECENT).take(5)
                if (recent.isEmpty()) item("recent-empty") {
                    StateMessage("No recent documents", "Use Open PDF above to choose a file. Document history is planned.")
                }
                items(recent, key = { "recent-${it.id}" }) { DocumentRow(it, Modifier.fillMaxWidth()) }
            }
        }
        item("quick") {
            SectionDivider()
            SectionAction("Quick tools", "All tools", allTools)
        }
        items(ToolRegistry.quickTools(), key = PdfTool::id) { ToolRow(it, openPdf) }
    }
}

@Composable
internal fun ToolsPage(openPdf: () -> Unit) {
    LazyColumn(
        Modifier.widthIn(max = 720.dp).fillMaxSize(),
        contentPadding = PaddingValues(horizontal = Space.screen, vertical = Space.item),
    ) {
        for ((category, tools) in ToolRegistry.byCategory) {
            item("heading-${category.name}") {
                if (category != ToolCategory.CREATE) SectionDivider()
                SectionHeading(category.label)
            }
            items(tools, key = PdfTool::id) { ToolRow(it, openPdf) }
        }
    }
}

@Composable
internal fun FilesPage(search: Boolean, documents: DocumentsState, openPdf: () -> Unit) {
    var filter by rememberSaveable { mutableStateOf(FileFilter.ALL) }
    var sort by rememberSaveable { mutableStateOf(FileSort.NAME) }
    var grid by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var sortOpen by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.widthIn(max = 720.dp).fillMaxSize(),
        contentPadding = PaddingValues(horizontal = Space.screen, vertical = Space.item),
    ) {
        if (search) {
            item("search") {
                val focus = remember { FocusRequester() }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search document names") },
                    leadingIcon = { ShellIcon(R.drawable.ic_shell_search) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
                Spacer(Modifier.height(Space.item))
            }
        }
        item("options") {
            FileFilters(filter) { filter = it }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    TextButton(onClick = { sortOpen = true }) { Text("Sort: ${sort.label}") }
                    DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                        FileSort.entries.forEach { choice ->
                            DropdownMenuItem(
                                text = { Text(if (choice == sort) "${choice.label} (selected)" else choice.label) },
                                onClick = { sort = choice; sortOpen = false },
                            )
                        }
                    }
                }
                IconToggleButton(checked = grid, onCheckedChange = { grid = it }) {
                    ShellIcon(
                        if (grid) R.drawable.ic_shell_grid else R.drawable.ic_shell_list,
                        "Grid layout",
                        tint = if (grid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider()
        }
        when (documents) {
            DocumentsState.Loading -> item("loading") { DocumentLoading() }
            is DocumentsState.Error -> item("error") { StateMessage("Documents unavailable", documents.message) }
            is DocumentsState.Ready -> {
                val activeQuery = if (search) query else ""
                val visible = documents.documents.forDisplay(filter, activeQuery, sort)
                if (visible.isEmpty()) {
                    val matching = activeQuery.isNotBlank() && documents.documents.isNotEmpty()
                    item("empty") {
                        if (matching) {
                            StateMessage("No matching documents", "Try another name or change the filter.")
                        } else {
                            StateMessage(filter.emptyTitle, fileEmptyDetail(filter)) {
                                if (filter == FileFilter.ALL || filter == FileFilter.RECENT) {
                                    TextButton(onClick = openPdf) { Text("Open PDF") }
                                }
                            }
                        }
                    }
                } else if (grid) {
                    items(visible.chunked(2), key = { "grid-${it.first().id}" }) { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.item)) {
                            pair.forEach { DocumentRow(it, Modifier.weight(1f)) }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                } else {
                    items(visible, key = { "document-${it.id}" }) { DocumentRow(it, Modifier.fillMaxWidth()) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FileFilters(selected: FileFilter, onSelect: (FileFilter) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.compact)) {
        FileFilter.entries.forEach { filter ->
            FilterChip(
                selected = filter == selected, onClick = { onSelect(filter) },
                label = { Text(filter.label) },
            )
        }
    }
}

internal fun fileEmptyDetail(filter: FileFilter): String = when (filter) {
    FileFilter.ALL, FileFilter.RECENT -> "Open a PDF in an installed viewer. PDFcraft does not keep a file history yet."
    FileFilter.FAVOURITES -> "Favourites will be available with document management."
    FileFilter.FOLDERS -> "Folder browsing will be available with document management."
    FileFilter.COLLECTIONS -> "Collections will be available with document management."
}

@Composable
internal fun DocumentRow(
    document: DocumentSummary,
    modifier: Modifier,
    thumbnail: (@Composable (android.net.Uri) -> Unit)? = null,
    selection: DocumentSelection? = null,
    actions: List<DocumentRowAction> = emptyList(),
) {
    var menuOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val metadata = remember(document, context) {
        listOfNotNull(
            document.fileSizeBytes?.let { android.text.format.Formatter.formatShortFileSize(context, it) },
            document.pageCount?.let { if (it == 1) "1 page" else "$it pages" },
            document.lastOpenedMillis?.let { DateFormat.getDateInstance().format(Date(it)) },
            if (document.favourite) "Favourite" else null,
        ).joinToString(" · ")
    }
    Row(
        modifier.heightIn(min = Space.touchTarget).padding(vertical = Space.compact),
        horizontalArrangement = Arrangement.spacedBy(Space.item),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selection != null) {
            Checkbox(
                checked = selection.checked,
                onCheckedChange = selection.onCheckedChange,
                modifier = Modifier.semantics { contentDescription = "Select ${document.filename}" },
            )
        } else if (thumbnail != null && document.thumbnail != null) {
            thumbnail(document.thumbnail)
        } else {
            ShellIcon(R.drawable.ic_shell_document)
        }
        Column(Modifier.weight(1f)) {
            Text(document.filename, style = Type.filename)
            if (metadata.isNotEmpty()) Text(metadata, style = Type.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (actions.isNotEmpty() && selection == null) {
            Box {
                IconButton(onClick = { menuOpen = true }) { ShellIcon(R.drawable.ic_shell_more, "Actions for ${document.filename}") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    actions.forEach { action ->
                        DropdownMenuItem(
                            text = { Text(action.label) },
                            onClick = { menuOpen = false; action.perform() },
                        )
                    }
                }
            }
        }
    }
}

internal data class DocumentRowAction(val label: String, val perform: () -> Unit)
internal data class DocumentSelection(val checked: Boolean, val onCheckedChange: (Boolean) -> Unit)

@Composable
private fun DocumentLoading() {
    Text("Loading documents", Modifier.padding(vertical = Space.item), style = Type.body)
}

@Composable
internal fun SectionDivider() {
    HorizontalDivider(Modifier.padding(top = Space.item, bottom = Space.item))
}

@Composable
private fun SectionAction(title: String, action: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { SectionHeading(title) }
        TextButton(onClick = onClick) { Text(action) }
    }
}
