package com.simplecraft.pdfcraft.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import android.os.Build
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

val LocalReducedMotion = staticCompositionLocalOf { false }

internal fun accentColor(appearance: Appearance): Color = when (appearance.accent) {
    Accent.DYNAMIC -> Color(0xff3457c4)
    Accent.BLUE -> Color(0xff3457c4)
    Accent.TEAL -> Color(0xff007b70)
    Accent.VIOLET -> Color(0xff7046b8)
    Accent.AMBER -> Color(0xff986000)
    Accent.CUSTOM -> Color(appearance.customAccent)
}

@Composable
fun PdfcraftTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance.mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    val raw = accentColor(appearance)
    // Ensure accent text and button backgrounds remain legible for arbitrary input colors.
    val accent = if (dark && raw.luminance() < 0.35f) Color(
        red = raw.red + (1f - raw.red) * 0.58f,
        green = raw.green + (1f - raw.green) * 0.58f,
        blue = raw.blue + (1f - raw.blue) * 0.58f,
    ) else if (!dark && raw.luminance() > 0.18f) Color(raw.red * 0.48f, raw.green * 0.48f, raw.blue * 0.48f) else raw
    val onAccent = if (accent.luminance() > 0.179f) Color.Black else Color.White
    val baseColors = if (dark) darkColorScheme(
        primary = accent, onPrimary = onAccent,
        background = if (appearance.mode == ThemeMode.AMOLED) Color.Black else Color(0xff111318),
        surface = if (appearance.mode == ThemeMode.AMOLED) Color.Black else Color(0xff111318),
        surfaceVariant = Color(0xff292c33),
    ) else lightColorScheme(primary = accent, onPrimary = onAccent, background = Color(0xfffaf9f7), surface = Color(0xfffaf9f7))
    val context = LocalContext.current
    val colors = if (appearance.accent == Accent.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val dynamic = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        if (appearance.mode == ThemeMode.AMOLED) dynamic.copy(background = Color.Black, surface = Color.Black) else dynamic
    } else baseColors
    CompositionLocalProvider(LocalReducedMotion provides appearance.reducedMotion) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}
