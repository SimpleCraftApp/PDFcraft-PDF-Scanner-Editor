package com.simplecraft.pdfcraft.ui.theme

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.edit

enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED }
enum class Accent { HERBARIUM, DYNAMIC, BLUE, TEAL, VIOLET, AMBER, CUSTOM }

data class Appearance(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val accent: Accent = Accent.HERBARIUM,
    val customAccent: Int = 0xff3457c4.toInt(),
    val reducedMotion: Boolean = false,
    val haptics: Boolean = true,
    val privateScreens: Boolean = false,
)

internal fun parseAccent(value: String): Int? {
    val hex = value.removePrefix("#")
    if (hex.length != 6 || !hex.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }) return null
    return (hex.toLong(16) or 0xff000000).toInt()
}

internal fun restoreAppearance(values: Map<String, *>): Appearance = Appearance(
    mode = ThemeMode.entries.firstOrNull { it.name == values["mode"] } ?: ThemeMode.SYSTEM,
    accent = Accent.entries.firstOrNull { it.name == values["accent"] } ?: Accent.HERBARIUM,
    customAccent = ((values["customAccent"] as? Int) ?: 0xff3457c4.toInt()) or 0xff000000.toInt(),
    reducedMotion = values["reducedMotion"] as? Boolean ?: false,
    privateScreens = values["privateScreens"] as? Boolean ?: false,
    haptics = values["haptics"] as? Boolean ?: true,
)

class AppearanceStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    var value by mutableStateOf(read())
        private set

    private fun read(): Appearance = restoreAppearance(preferences.all)

    fun update(appearance: Appearance) {
        value = appearance
        preferences.edit {
            putString("mode", appearance.mode.name)
            putString("accent", appearance.accent.name)
            putInt("customAccent", appearance.customAccent)
            putBoolean("reducedMotion", appearance.reducedMotion)
            putBoolean("privateScreens", appearance.privateScreens)
            putBoolean("haptics", appearance.haptics)
        }
    }
}

@Composable
fun rememberAppearanceStore(context: Context): AppearanceStore = remember(context.applicationContext) { AppearanceStore(context) }
