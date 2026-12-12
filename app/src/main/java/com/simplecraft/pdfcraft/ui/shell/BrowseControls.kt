package com.simplecraft.pdfcraft.ui.shell

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.documents.*
import com.simplecraft.pdfcraft.ui.theme.DocumentSpacing as Space
import com.simplecraft.pdfcraft.ui.theme.DocumentTypography as Type

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SelectionActions(all: () -> Unit, clear: () -> Unit, manage: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.compact)) {
        TextButton(onClick = all) { Text("Select page") }
        TextButton(onClick = clear) { Text("Clear selection") }
        Button(onClick = manage) { Text("Manage selected") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FileUtilityActions(filtered: Boolean, filters: () -> Unit, duplicates: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.compact)) {
        TextButton(onClick = filters) { Text(if (filtered) "Filters applied" else "Filter") }
        TextButton(onClick = duplicates) { Text("Find duplicates") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CollectionRow(collection: CollectionRecord, open: () -> Unit, rename: () -> Unit, delete: () -> Unit) {
    Column {
        Column(Modifier.fillMaxWidth().heightIn(min = Space.touchTarget).clickable(role = Role.Button, onClick = open)
            .padding(vertical = Space.compact)) {
            Text(collection.name, style = Type.filename)
            Text("${collection.count} PDFs", style = Type.metadata)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.compact)) {
            TextButton(onClick = rename) { Text("Rename collection") }
            TextButton(onClick = delete) { Text("Delete collection") }
        }
        HorizontalDivider()
    }
}

@Composable
internal fun AnnotatedLabel(label: String, remove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = Type.body)
        TextButton(onClick = remove) { Text("Remove") }
    }
}

@Composable
internal fun FilterDialog(current: DocumentFilter, dismiss: () -> Unit, apply: (DocumentFilter) -> Unit) {
    var value by androidx.compose.runtime.saveable.rememberSaveable(stateSaver = filterSaver) { mutableStateOf(current) }
    val now = remember { System.currentTimeMillis() }
    val week = now - 7L * 24 * 60 * 60 * 1000
    fun recency(value: Long?): String = if (value == null) "Any time" else "Past 7 days"
    ChoiceSheet("Filter PDFs", dismiss) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                FilterChoice("Minimum file size", when (value.minimumBytes) {
                    null -> "Any size"
                    LARGE_PDF_BYTES -> "10 MiB"
                    else -> "1 MiB"
                }, listOf("Any size", "1 MiB", "10 MiB")) {
                    value = value.copy(minimumBytes = listOf(null, 1024L * 1024, LARGE_PDF_BYTES)[it])
                }
                FilterChoice("Date modified", recency(value.modifiedAfter), dateChoices) {
                    value = value.copy(modifiedAfter = week.takeIf { _ -> it == 1 })
                }
                FilterChoice("Date added", recency(value.addedAfter), dateChoices) {
                    value = value.copy(addedAfter = week.takeIf { _ -> it == 1 })
                }
                FilterChoice("Last opened", recency(value.openedAfter), dateChoices) {
                    value = value.copy(openedAfter = week.takeIf { _ -> it == 1 })
                }
                FilterChoice("Favourite status", when (value.favourite) { true -> "Favourites"; false -> "Other"; null -> "Any" },
                    listOf("Any", "Favourites", "Other")) {
                    value = value.copy(favourite = listOf(null, true, false)[it])
                }
                val sources = listOf("Any source", "Selected PDFs", "Shared with PDFcraft", "Authorised folders", "PDFcraft storage")
                FilterChoice("Storage source", sources[(value.origin?.ordinal ?: -1) + 1], sources) {
                    value = value.copy(origin = Origin.entries.getOrNull(it - 1))
                }
                val states = listOf("Any status", "Available", "Access required", "File unavailable", "Provider unavailable")
                FilterChoice("Availability", states[(value.availability?.ordinal ?: -1) + 1], states) {
                    value = value.copy(availability = Availability.entries.getOrNull(it - 1))
                }
                TextButton(onClick = { value = DocumentFilter() }) { Text("Reset filters") }
            }
        Button(onClick = { apply(value) }, modifier = Modifier.fillMaxWidth()) { Text("Apply filters") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChoiceSheet(title: String, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = Type.screenTitle)
                TextButton(onClick = dismiss) { Text("Cancel") }
            }
            content()
        }
    }
}

private val dateChoices = listOf("Any time", "Past 7 days")

@Composable
internal fun JumpPageDialog(current: Int, totalPages: Int, dismiss: () -> Unit, jump: (Int) -> Unit) {
    var page by remember { mutableStateOf((current + 1).toString()) }
    val number = page.toIntOrNull()
    HerbDialog(onDismissRequest = dismiss, title = { Text("Jump to page") },
        text = { OutlinedTextField(page, { page = it.filter(Char::isDigit).take(8) },
            label = { Text("Page 1 through $totalPages") }, singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)) },
        confirmButton = { TextButton(onClick = { number?.let { jump(it - 1) } },
            enabled = number != null && number in 1..totalPages) { Text("Go to page") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun FilterChoice(label: String, current: String, options: List<String>, select: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) { Text("$label · $current") }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            options.forEachIndexed { index, option ->
                DropdownMenuItem(text = { Text(option) }, onClick = { select(index); expanded = false })
            }
        }
    }
}
