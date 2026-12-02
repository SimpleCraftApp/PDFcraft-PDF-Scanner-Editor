package com.simplecraft.pdfcraft.ui.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.documents.DocumentQuery
import com.simplecraft.pdfcraft.documents.DocumentRepository
import com.simplecraft.pdfcraft.documents.ViewMode
import com.simplecraft.pdfcraft.ui.components.SectionHeading
import com.simplecraft.pdfcraft.ui.theme.DocumentSpacing as Space
import com.simplecraft.pdfcraft.ui.theme.DocumentTypography as Type

@Composable
internal fun HomePage(
    repository: DocumentRepository,
    openPdf: () -> Unit,
    openRecord: (String) -> Unit,
    browseFiles: () -> Unit,
    allTools: () -> Unit,
) {
    val recents by collectResult(remember(repository) { repository.documents(DocumentQuery(mode = ViewMode.RECENT, limit = 5)) })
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
        val recent = recents?.getOrNull()
        when {
            recents == null -> item("recent-loading") {
                Text("Loading recent documents…", Modifier.padding(vertical = Space.item), style = Type.body)
            }
            recent == null -> item("recent-error") {
                StateMessage("Recents unavailable", "Open Files to refresh the local index.") {
                    TextButton(onClick = browseFiles) { Text("Go to Files") }
                }
            }
            recent.records.isEmpty() -> item("recent-empty") {
                StateMessage("No recent documents", "Open a PDF to see it here. You can also add folders from Files.")
            }
            else -> items(recent.records, key = { "recent-${it.id}" }) {
                DocumentRow(it, Modifier.fillMaxWidth()) { openRecord(it.id) }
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
