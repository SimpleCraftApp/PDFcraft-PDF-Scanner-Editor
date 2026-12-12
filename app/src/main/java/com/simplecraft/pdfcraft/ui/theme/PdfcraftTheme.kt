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
    Accent.HERBARIUM -> Color(0xff355e43)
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
    val black = appearance.mode == ThemeMode.AMOLED
    fun tone(light: Long, night: Long) = Color(if (dark) night else light)
    val paper = if (black) Color.Black else tone(0xfff5f5eb, 0xff141914)
    val sheet = if (black) Color(0xff101510) else tone(0xfffcfcf5, 0xff1c221d)
    val wash = tone(0xffe8eddf, 0xff283129)
    val ink = tone(0xff263326, 0xffedf1e6)
    val muted = tone(0xff535e50, 0xffbec9ba)
    val context = LocalContext.current
    val raw = when {
        appearance.accent == Accent.DYNAMIC && Build.VERSION.SDK_INT >= 31 ->
            if (dark) dynamicDarkColorScheme(context).primary else dynamicLightColorScheme(context).primary
        appearance.accent == Accent.HERBARIUM && dark -> Color(0xffa5d5ae)
        else -> accentColor(appearance)
    }
    val accent = androidx.compose.runtime.remember(raw, wash) { readableAccent(raw, wash, dark) }
    val selected = if (appearance.accent == Accent.HERBARIUM) tone(0xffe0ead8, 0xff334937)
        else lerp(wash, accent, 0.10f)
    val onAccent = if (contrastRatio(accent, Color.Black) >= 4.5f) Color.Black else Color.White
    val colors = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        background = paper, onBackground = ink, surface = sheet, onSurface = ink,
        surfaceVariant = wash, onSurfaceVariant = muted, surfaceTint = accent,
        surfaceContainerLowest = paper, surfaceContainerLow = sheet, surfaceContainer = sheet,
        surfaceContainerHigh = wash, surfaceContainerHighest = wash, surfaceBright = sheet, surfaceDim = paper,
        primary = accent, onPrimary = onAccent, primaryContainer = selected, onPrimaryContainer = ink,
        secondary = accent, onSecondary = onAccent, secondaryContainer = selected, onSecondaryContainer = ink,
        tertiary = tone(0xff80552f, 0xffebbd94), onTertiary = if (dark) Color.Black else Color.White,
        outline = muted, outlineVariant = tone(0xffd6ddcf, 0xff424f44),
    )
    val type = androidx.compose.material3.Typography(
        headlineSmall = DocumentTypography.screenTitle, titleLarge = DocumentTypography.screenTitle,
        titleMedium = DocumentTypography.section, bodyLarge = DocumentTypography.body,
        labelLarge = DocumentTypography.label,
    )
    CompositionLocalProvider(LocalReducedMotion provides appearance.reducedMotion, LocalHaptics provides appearance.haptics) {
        MaterialTheme(colorScheme = colors, typography = type, content = content)
    }
}
