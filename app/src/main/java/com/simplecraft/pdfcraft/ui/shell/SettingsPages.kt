package com.simplecraft.pdfcraft.ui.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.R
import com.simplecraft.pdfcraft.ui.components.ChoiceRow
import com.simplecraft.pdfcraft.ui.components.SectionHeading
import com.simplecraft.pdfcraft.ui.components.SettingRow
import com.simplecraft.pdfcraft.ui.theme.*


@Composable
internal fun SettingsPage(appearance: Appearance, debug: Boolean, version: String, reader: com.simplecraft.pdfcraft.reader.ReaderSession, open: (Panel) -> Unit) {
    SettingsContent {
        SectionHeading("Personalisation")
        Column(
            Modifier.fillMaxWidth().heightIn(min = DocumentSpacing.touchTarget)
                .clickable(role = Role.Button) { open(Panel.APPEARANCE) }
                .padding(vertical = DocumentSpacing.compact),
        ) {
            Text("Appearance", style = DocumentTypography.body)
            Text(appearanceSummary(appearance), style = DocumentTypography.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SectionDivider()
        SectionHeading("Document preferences")
        var showReader by rememberSaveable { mutableStateOf(false) }
        var notices by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { showReader = true }) { Text("Reader preferences") }
        if (showReader) {
            var preferences by remember { mutableStateOf(reader.preferences) }
            com.simplecraft.pdfcraft.reader.ReaderSettings(preferences, null, { showReader = false }) {
                reader.savePreferences(it)
                preferences = it
            }
        }
        SectionDivider()
        SectionHeading("About PDFcraft")
        if (com.simplecraft.pdfcraft.BuildConfig.STRUCTURAL_TOOLS) {
            TextButton(onClick = { notices = true }) { Text("Third-party software notices") }
            if (notices) StructuralNotices { notices = false }
        }
        Text("PDFcraft", style = DocumentTypography.section)
        Text("Version $version · SimpleCraft", style = DocumentTypography.metadata)
        Text("An offline-first workspace for PDF documents.", style = DocumentTypography.body)
        if (debug) {
            SectionDivider()
            SectionHeading("Developer")
            TextButton(onClick = { open(Panel.CATALOGUE) }) { Text("Component catalogue") }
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
            ThemeMode.entries.forEach { mode ->
                ChoiceRow(when (mode) { ThemeMode.SYSTEM -> "System"; ThemeMode.LIGHT -> "Light"; ThemeMode.DARK -> "Dark"; ThemeMode.AMOLED -> "AMOLED" }, current.mode == mode) { store.update(current.copy(mode = mode)) }
            }
        }
        SectionHeading("Accent")
        Column(Modifier.selectableGroup()) {
            Accent.entries.forEach { accent ->
                val label = if (accent == Accent.DYNAMIC) "Wallpaper colors (Android 12+)" else accent.name.lowercase().replaceFirstChar { it.uppercase() }
                ChoiceRow(label, current.accent == accent) { store.update(current.copy(accent = accent)) }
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
