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
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import com.simplecraft.pdfcraft.ui.components.SectionHeading
import com.simplecraft.pdfcraft.ui.theme.*
import com.simplecraft.pdfcraft.ui.theme.DocumentSpacing as Space
import com.simplecraft.pdfcraft.ui.theme.DocumentTypography as Type

internal fun discoverTools(query: String, tools: List<PdfTool> = ToolRegistry.all) =
    tools.filter { it.capability != ToolCapability.PLANNED &&
        "${it.label} ${it.category.label} ${it.id}".contains(query.trim(), ignoreCase = true) }

@Composable
internal fun ToolsPage(openPdf: () -> Unit, onTool: (PdfTool) -> Unit = {}) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("tool_usage", 0) }
    var pins by remember { mutableStateOf(prefs.getStringSet("pins", emptySet()).orEmpty().toSet()) }
    var recent by remember { mutableStateOf(prefs.getString("recent", "").orEmpty().split(",").filter(String::isNotEmpty)) }
    var query by rememberSaveable { mutableStateOf("") }
    var notices by rememberSaveable { mutableStateOf(false) }
    val matches = remember(query) { discoverTools(query) }
    val launches = remember(prefs) { mutableStateMapOf<String, Int>() }
    val groups = remember(matches, pins, recent, launches.toMap()) {
        buildMap<String, List<PdfTool>> {
            if (query.isBlank()) {
                put("Pinned", matches.filter { it.id in pins })
                put("Recent", recent.mapNotNull { id -> matches.find { it.id == id && it.rememberUsage } })
                fun uses(tool: PdfTool) = launches[tool.id] ?: prefs.getInt(tool.id, 0)
                put("Frequent", matches.filter { it.rememberUsage && uses(it) >= 2 }
                    .sortedByDescending(::uses).take(4))
            }
            putAll(matches.groupBy { it.category.label })
        }.filterValues { it.isNotEmpty() }
    }
    BoxWithConstraints(Modifier.widthIn(max = 840.dp).fillMaxSize().padding(horizontal = Space.screen)) {
        val columns = toolColumns(maxWidth.value, LocalDensity.current.fontScale)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(Space.compact),
            contentPadding = PaddingValues(vertical = Space.item)) {
            item("search") {
                OutlinedTextField(query, { query = it.take(80) }, Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text("Search tools") })
                if (query.isBlank()) Text("Touch and hold a tool to pin it.",
                    Modifier.padding(top = 4.dp), style = Type.metadata,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (matches.isEmpty()) item("empty") { StateMessage("No matching tools", "Try a different name or category.") }
            groups.forEach { (title, group) ->
                item("title-$title") { SectionHeading(title) }
                items(group.chunked(columns), key = { "$title-${it.first().id}" }) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { tool ->
                            key(tool.id) {
                                ToolTile(tool, tool.id in pins, Modifier.weight(1f), pin = {
                                    pins = if (tool.id in pins) pins - tool.id else pins + tool.id
                                    prefs.edit().putStringSet("pins", pins).apply()
                                }) {
                                    if (!tool.rememberUsage) {
                                        onTool(tool)
                                        return@ToolTile
                                    }
                                    recent = (listOf(tool.id) + recent).distinct().take(4)
                                    val count = prefs.getInt(tool.id, 0) + 1
                                    launches[tool.id] = count
                                    prefs.edit().putString("recent", recent.joinToString(","))
                                        .putInt(tool.id, count).apply()
                                    if (tool.capability == ToolCapability.SELECT_PDF) openPdf() else onTool(tool)
                                }
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            if (com.simplecraft.pdfcraft.BuildConfig.STRUCTURAL_TOOLS) item("notices") {
                TextButton(onClick = { notices = true }) { Text("Third-party software notices") }
            }
        }
    }
    if (notices) StructuralNotices { notices = false }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun ToolTile(tool: PdfTool, pinned: Boolean, modifier: Modifier, pin: () -> Unit, open: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    val pulse = com.simplecraft.pdfcraft.ui.theme.feedback()
    val tint = when (tool.category) {
        ToolCategory.CREATE, ToolCategory.EDIT -> colors.primary
        ToolCategory.CONVERT, ToolCategory.PROFESSIONAL -> colors.tertiary
        else -> colors.onSurfaceVariant
    }
    val wash = when (tool.category) {
        ToolCategory.CREATE, ToolCategory.EDIT -> colors.secondaryContainer
        ToolCategory.CONVERT, ToolCategory.PROFESSIONAL ->
            androidx.compose.ui.graphics.lerp(colors.surface, colors.tertiary, .12f)
        else -> colors.surfaceVariant
    }
    Column(modifier.combinedClickable(interactionSource = source, indication = LocalIndication.current,
        role = Role.Button, onLongClickLabel = if (pinned) "Unpin tool" else "Pin tool", onLongClick = { pulse(android.view.HapticFeedbackConstants.LONG_PRESS); pin() }, onClick = open)
        .semantics { if (pinned) stateDescription = "Pinned" }
        .padding(horizontal = 2.dp, vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BadgedBox(badge = { if (pinned) Badge(containerColor = colors.primary) }) {
            Surface(Modifier.press(source), shape = androidx.compose.foundation.shape.RoundedCornerShape(Space.corner),
                color = wash) {
                Box(Modifier.size(Space.touchTarget), contentAlignment = Alignment.Center) {
                    ShellIcon(tool.icon, tint = tint)
                }
            }
        }
        Text(tool.label, style = Type.caption, textAlign = TextAlign.Center, color = colors.onSurface)
    }
}

@Composable
internal fun StructuralNotices(close: () -> Unit) {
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
