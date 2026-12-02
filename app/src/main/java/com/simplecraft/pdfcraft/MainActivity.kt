package com.simplecraft.pdfcraft

import android.content.pm.ApplicationInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.simplecraft.pdfcraft.ui.theme.*
import com.simplecraft.pdfcraft.ui.components.ChoiceRow
import com.simplecraft.pdfcraft.ui.components.SectionHeading
import com.simplecraft.pdfcraft.ui.components.SettingRow

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val debug = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        setContent {
            val store = rememberAppearanceStore(LocalContext.current)
            PdfcraftTheme(store.value) {
                Surface(Modifier.fillMaxSize()) { AppScreen(store, debug) }
            }
        }
    }
}

@Composable
private fun AppScreen(store: AppearanceStore, debug: Boolean) {
    var page by remember { mutableStateOf("home") }
    androidx.activity.compose.BackHandler(page != "home") { page = "home" }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = DocumentSpacing.screen, vertical = DocumentSpacing.section),
        verticalArrangement = Arrangement.spacedBy(DocumentSpacing.item),
    ) {
        when (page) {
            "home" -> {
                Text("PDFcraft", style = DocumentTypography.wordmark)
                Text("A SimpleCraft app", style = DocumentTypography.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(24.dp))
                SectionHeading("Your document workspace")
                Text("Document tools are in development.", style = DocumentTypography.body)
                OutlinedButton(onClick = { page = "appearance" }) { Text("Appearance") }
                if (debug) TextButton(onClick = { page = "catalogue" }) { Text("Component catalogue") }
            }
            "appearance" -> AppearanceScreen(store)
            else -> CatalogueScreen()
        }
        if (page != "home") TextButton(onClick = { page = "home" }) { Text("Back") }
    }
}

@Composable
private fun AppearanceScreen(store: AppearanceStore) {
    val current = store.value
    var hex by remember(current.customAccent) { mutableStateOf("%06X".format(current.customAccent and 0xffffff)) }
    Text("Appearance", style = DocumentTypography.screenTitle)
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
}

@Composable
private fun CatalogueScreen() {
    Text("Component catalogue", style = DocumentTypography.screenTitle)
    Text("Debug build only", style = DocumentTypography.metadata)
    SectionHeading("Buttons")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {}) { Text("Primary") }
        OutlinedButton(onClick = {}) { Text("Secondary") }
    }
    Button(onClick = {}, enabled = false) { Text("Disabled") }
    HorizontalDivider()
    SectionHeading("Controls")
    var checked by remember { mutableStateOf(false) }
    SettingRow("Example setting", "A reusable settings row", checked) { checked = it }
    Text("Status and supporting information", color = MaterialTheme.colorScheme.onSurfaceVariant, style = DocumentTypography.metadata)
    Text("Example error", color = MaterialTheme.colorScheme.error, style = DocumentTypography.body)
}
