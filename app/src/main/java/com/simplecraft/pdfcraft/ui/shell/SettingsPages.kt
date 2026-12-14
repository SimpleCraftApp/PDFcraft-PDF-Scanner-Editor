package com.simplecraft.pdfcraft.ui.shell

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.R
import com.simplecraft.pdfcraft.ui.components.ChoiceRow
import com.simplecraft.pdfcraft.ui.components.SectionHeading
import com.simplecraft.pdfcraft.ui.components.SettingRow
import com.simplecraft.pdfcraft.ui.theme.*


@Composable
internal fun SettingsPage(appearance: Appearance, debug: Boolean, version: String, open: (Panel) -> Unit) {
    SettingsContent {
        SectionHeading("Personalisation")
        SettingsEntry("Appearance", appearanceSummary(appearance), R.drawable.ic_herb_leaf) { open(Panel.APPEARANCE) }
        SectionDivider()
        SectionHeading("Documents")
        SettingsEntry("Reader preferences", "Page colours, orientation and zoom", R.drawable.ic_shell_document) { open(Panel.READER) }
        SettingsEntry("Storage & data", if (com.simplecraft.pdfcraft.BuildConfig.OCR_TOOLS)
            "Recent history and offline languages" else "Recent history", R.drawable.ic_shell_recent) { open(Panel.STORAGE) }
        SectionDivider()
        SectionHeading("Privacy")
        SettingsEntry("Privacy & security", if (appearance.privateScreens) "All screens protected" else "Sensitive screens protected",
            R.drawable.ic_shell_lock) { open(Panel.PRIVACY) }
        SectionDivider()
        SectionHeading("Application")
        SettingsEntry("About PDFcraft", "SimpleCraft · $version", R.drawable.ic_herb_inspect) { open(Panel.ABOUT) }
        if (debug) SettingsEntry("Component catalogue", "Developer preview", R.drawable.ic_shell_grid) { open(Panel.CATALOGUE) }
    }
}

@Composable
internal fun ReaderOptionsPage(reader: com.simplecraft.pdfcraft.reader.ReaderSession) {
    var preferences by remember { mutableStateOf(reader.preferences) }
    com.simplecraft.pdfcraft.reader.ReaderChoices(preferences, null,
        Modifier.widthIn(max = 720.dp).fillMaxSize().padding(16.dp)) {
        reader.savePreferences(it)
        preferences = it
    }
}

@Composable
internal fun PrivacyPage(store: AppearanceStore, security: (PdfTool) -> Unit) {
    SettingsContent {
        SectionHeading("Screen capture")
        SettingRow("Block all screenshots", "Vault, authentication and passwords always stay protected.",
            store.value.privateScreens) { store.update(store.value.copy(privateScreens = it)) }
        if (com.simplecraft.pdfcraft.BuildConfig.STRUCTURAL_TOOLS) {
            SectionDivider()
            SectionHeading("Device access")
            ToolRegistry.all.filter { it.id == "lock" || it.id == "vault" }.forEach { tool ->
                SettingsEntry(tool.label, if (tool.id == "lock") "Require device verification on return"
                    else "Encrypted PDF copies · Locks after 25 seconds", tool.icon) { security(tool) }
            }
        }
    }
}

@Composable
internal fun AboutPage(version: String, licences: () -> Unit) {
    SettingsContent {
        Text("PDFcraft", style = DocumentTypography.wordmark)
        Text("Version $version · SimpleCraft", style = DocumentTypography.metadata)
        Text("An offline-first workspace for PDF documents.", style = DocumentTypography.body)
        if (com.simplecraft.pdfcraft.BuildConfig.STRUCTURAL_TOOLS) {
            SectionDivider()
            SectionHeading("Software")
            SettingsEntry("Open-source licences", "Libraries and third-party notices", R.drawable.ic_shell_document, licences)
        }
    }
}

internal fun appearanceSummary(appearance: Appearance): String {
    val mode = when (appearance.mode) {
        ThemeMode.SYSTEM -> "System"
        ThemeMode.LIGHT -> "Light"
        ThemeMode.DARK -> "Dark"
        ThemeMode.AMOLED -> "AMOLED"
    }
    val accent = when (appearance.accent) {
        Accent.DYNAMIC -> "Wallpaper colors"
        Accent.HERBARIUM -> "Herbarium"
        Accent.BLUE -> "Blue"
        Accent.TEAL -> "Teal"
        Accent.VIOLET -> "Violet"
        Accent.AMBER -> "Amber"
        Accent.CUSTOM -> "Custom color"
    }
    return if (appearance.reducedMotion) "$mode · $accent · Reduced motion" else "$mode · $accent"
}

@Composable
internal fun SettingsEntry(title: String, detail: String?, icon: Int, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = DocumentSpacing.touchTarget)
            .clickable(interactionSource = source, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(vertical = DocumentSpacing.compact),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DocumentSpacing.item),
    ) {
        Surface(shape = MaterialTheme.shapes.medium, color = colors.secondaryContainer) {
            Box(Modifier.size(40.dp).press(source), contentAlignment = Alignment.Center) { ShellIcon(icon, tint = colors.onSecondaryContainer) }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = DocumentTypography.label)
            detail?.let { Text(it, style = DocumentTypography.metadata, color = colors.onSurfaceVariant) }
        }
        ShellIcon(R.drawable.ic_shell_forward, tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun SettingsContent(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.widthIn(max = 720.dp).fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = DocumentSpacing.screen, vertical = DocumentSpacing.item),
        verticalArrangement = Arrangement.spacedBy(DocumentSpacing.compact),
        content = content,
    )
}

@Composable
internal fun AppearancePage(store: AppearanceStore) {
    SettingsContent {
        val current = store.value
        var hex by rememberSaveable(current.customAccent) { mutableStateOf("%06X".format(current.customAccent and 0xffffff)) }
        Text("Choose how PDFcraft looks on this device.", style = DocumentTypography.body)
        SectionHeading("Theme")
        Column(Modifier.selectableGroup()) {
            ThemeMode.entries.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { mode ->
                        val selected = current.mode == mode
                        val paper = when (mode) {
                            ThemeMode.SYSTEM -> MaterialTheme.colorScheme.background
                            ThemeMode.LIGHT -> Color(0xfff5f5eb)
                            ThemeMode.DARK -> Color(0xff141914)
                            ThemeMode.AMOLED -> Color.Black
                        }
                        Surface(Modifier.weight(1f).padding(vertical = 4.dp), shape = MaterialTheme.shapes.medium,
                            color = paper, border = androidx.compose.foundation.BorderStroke(if (selected) 2.dp else 1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
                            Column(Modifier.selectable(selected, role = Role.RadioButton) { store.update(current.copy(mode = mode)) }.padding(14.dp)) {
                                val ink = if (contrastRatio(paper, Color.Black) > 4.5f) Color(0xff263326) else Color(0xffedf1e6)
                                Text("Aa", style = DocumentTypography.screenTitle, color = ink)
                                Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }.let { if (mode == ThemeMode.AMOLED) "AMOLED" else it } +
                                    if (selected) "  ✓" else "", color = ink, style = DocumentTypography.label)
                            }
                        }
                    }
                }
            }
        }
        SectionHeading("Accent")
        Column(Modifier.selectableGroup()) {
            Accent.entries.forEach { accent ->
                val label = if (accent == Accent.DYNAMIC) "Wallpaper colors (Android 12+)" else accent.name.lowercase().replaceFirstChar { it.uppercase() }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(current.accent == accent, role = Role.RadioButton) {
                    store.update(current.copy(accent = accent))
                }, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(22.dp).background(if (accent == Accent.DYNAMIC) MaterialTheme.colorScheme.primary
                        else accentColor(current.copy(accent = accent)), androidx.compose.foundation.shape.CircleShape))
                    Text(label, Modifier.weight(1f).padding(horizontal = 12.dp), style = DocumentTypography.body)
                    if (current.accent == accent) Text("✓", color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (current.accent == Accent.DYNAMIC && android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) {
            Text("Wallpaper colors require Android 12; blue is used on this device.", style = DocumentTypography.metadata)
        }
        if (current.accent == Accent.CUSTOM) {
            OutlinedTextField(value = hex, onValueChange = { if (it.length <= 6) hex = it },
                label = { Text("Custom color (RRGGBB)") }, singleLine = true,
                isError = parseAccent(hex) == null,
                supportingText = { Text(if (parseAccent(hex) == null) "Enter six hexadecimal digits" else "Color is adjusted for readability") })
            Button(onClick = { parseAccent(hex)?.let { store.update(current.copy(customAccent = it)) } }, enabled = parseAccent(hex) != null) { Text("Apply color") }
        }
        HorizontalDivider()
        SettingRow("Reduce motion", "Reduce app animations when available", current.reducedMotion) { store.update(current.copy(reducedMotion = it)) }
        SettingRow("Haptic feedback", "Selection and capture feedback", current.haptics) { store.update(current.copy(haptics = it)) }
    }
}

@Composable
internal fun CataloguePage() {
    SettingsContent {
        Text("Debug build only", style = DocumentTypography.metadata)
        SectionHeading("Buttons")
        Column(verticalArrangement = Arrangement.spacedBy(DocumentSpacing.compact)) {
            Button(onClick = {}) { Text("Primary") }
            OutlinedButton(onClick = {}) { Text("Secondary") }
        }
        Button(onClick = {}, enabled = false) { Text("Disabled") }
        HorizontalDivider()
        SectionHeading("Controls")
        var checked by rememberSaveable { mutableStateOf(false) }
        SettingRow("Example setting", "A reusable settings row", checked) { checked = it }
        Text("Status and supporting information", color = MaterialTheme.colorScheme.onSurfaceVariant, style = DocumentTypography.metadata)
        Text("Example error", color = MaterialTheme.colorScheme.error, style = DocumentTypography.body)
    }
}

@Composable
internal fun StoragePage(clearHistory: () -> Unit) {
    SettingsContent {
        SectionHeading("Document history")
        Text("Remove last-opened dates from Recent. Your PDFs, favourites and bookmarks stay in place.",
            style = DocumentTypography.body)
        OutlinedButton(onClick = clearHistory) { Text("Clear recent history") }
        if (com.simplecraft.pdfcraft.BuildConfig.OCR_TOOLS) {
            SectionDivider()
            SectionHeading("Offline OCR")
            val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
            val installed by produceState<Set<String>?>(null, context) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val models = com.simplecraft.pdfcraft.ocr.OcrModels(context)
                    com.simplecraft.pdfcraft.ocr.ocrModels.filter(models::installed).map { it.id }.toSet()
                }
            }
            com.simplecraft.pdfcraft.ocr.ocrModels.forEach { model ->
                val status = when {
                    installed == null -> "Checking..."
                    model.id in installed.orEmpty() -> "Installed"
                    model.id == "eng" -> "Bundled"
                    else -> "Not installed"
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(model.language, Modifier.weight(1f), style = DocumentTypography.label)
                    Text(status + " \u00b7 " + android.text.format.Formatter.formatFileSize(context, model.bytes),
                        style = DocumentTypography.metadata)
                }
            }
            Text("Manage optional languages in the OCR tool. Sizes refer to individual model files.",
                style = DocumentTypography.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
