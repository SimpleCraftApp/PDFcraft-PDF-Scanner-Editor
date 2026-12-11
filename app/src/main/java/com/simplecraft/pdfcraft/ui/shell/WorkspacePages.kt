package com.simplecraft.pdfcraft.ui.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
    onTool: (PdfTool) -> Unit = {},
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
            ToolRegistry.homeActions.filter { it.id != open.id }.forEach { tool ->
                ToolRow(tool) { if (tool.capability == ToolCapability.SCAN) onTool(tool) else openPdf() }
            }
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
        val quick = ToolRegistry.quickTools() + ToolRegistry.all.filter { it.id == "merge" && it.capability == ToolCapability.MANIPULATE }
        items(quick.distinctBy(PdfTool::id), key = PdfTool::id) { tool ->
            ToolRow(tool) { if (tool.capability in listOf(ToolCapability.MANIPULATE, ToolCapability.SCAN, ToolCapability.CONVERT)) onTool(tool) else openPdf() }
        }
    }
}

@Composable
internal fun ToolsPage(openPdf: () -> Unit, onTool: (PdfTool) -> Unit = {}) {
    var notices by rememberSaveable { mutableStateOf(false) }
    LazyColumn(
        Modifier.widthIn(max = 720.dp).fillMaxSize(),
        contentPadding = PaddingValues(horizontal = Space.screen, vertical = Space.item),
    ) {
        for ((category, tools) in ToolRegistry.byCategory) {
            item("heading-${category.name}") {
                if (category != ToolCategory.CREATE) SectionDivider()
                SectionHeading(category.label)
            }
            items(tools, key = PdfTool::id) { tool ->
                ToolRow(tool) { if (tool.capability in listOf(ToolCapability.MANIPULATE, ToolCapability.SCAN, ToolCapability.CONVERT)) onTool(tool) else openPdf() }
            }
        }
        if (com.simplecraft.pdfcraft.BuildConfig.STRUCTURAL_TOOLS) item("notices") {
            TextButton(onClick = { notices = true }) { Text("Third-party software notices") }
        }
    }
    if (notices) StructuralNotices { notices = false }
}

@Composable
private fun StructuralNotices(close: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val notices = listOf("QPDF-LICENSE.txt", "QPDF-NOTICE.txt", "zlib-LICENSE.txt", "libjpeg-turbo-LICENSE.txt",
        "IJG-README.txt", "NDK-NOTICE.txt", "NDK-toolchain-NOTICE.txt")
    var name by remember { mutableStateOf<String?>(null) }
    val text by produceState<List<String>?>(null, name) {
        val selected = name ?: return@produceState
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { context.assets.open(selected).bufferedReader().use { reader ->
                reader.lineSequence().chunked(24).map { it.joinToString("\n") }.toList()
            } }.getOrDefault(listOf("This notice could not be opened."))
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text(name ?: "Third-party software notices") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                if (name == null) items(notices) { item -> TextButton(onClick = { name = item }) { Text(item) } }
                else items(text.orEmpty()) { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = { if (name == null) close() else name = null }) {
            Text(if (name == null) "Close" else "Back")
        } })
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
