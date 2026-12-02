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
import androidx.compose.ui.graphics.lerp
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

internal fun contrastRatio(first: Color, second: Color): Float {
    val a = first.luminance()
    val b = second.luminance()
    return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
}

internal fun readableAccent(raw: Color, surface: Color, dark: Boolean): Color {
    if (contrastRatio(raw, surface) >= 4.5f) return raw
    val endpoint = if (dark) Color.White else Color.Black
    var low = 0f
    var high = 1f
    repeat(12) {
        val middle = (low + high) / 2
        if (contrastRatio(lerp(raw, endpoint, middle), surface) >= 4.5f) high = middle else low = middle
    }
    return lerp(raw, endpoint, high)
}

@Composable
fun PdfcraftTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance.mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    val surface = when {
        appearance.mode == ThemeMode.AMOLED -> Color.Black
        dark -> Color(0xff111318)
        else -> Color(0xfffaf9f7)
    }
    val accent = androidx.compose.runtime.remember(appearance.accent, appearance.customAccent, surface) {
        readableAccent(accentColor(appearance), surface, dark)
    }
    val onAccent = if (contrastRatio(accent, Color.Black) >= 4.5f) Color.Black else Color.White
    val baseColors = if (dark) darkColorScheme(
        primary = accent, onPrimary = onAccent,
        background = surface,
        surface = surface,
        surfaceVariant = Color(0xff292c33),
    ) else lightColorScheme(primary = accent, onPrimary = onAccent, background = surface, surface = surface)
    val context = LocalContext.current
    val colors = if (appearance.accent == Accent.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val dynamic = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        if (appearance.mode == ThemeMode.AMOLED) dynamic.copy(background = Color.Black, surface = Color.Black) else dynamic
    } else baseColors
    CompositionLocalProvider(LocalReducedMotion provides appearance.reducedMotion) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}
