package com.simplecraft.pdfcraft.reader

import android.content.Context
import androidx.core.content.edit

internal data class ReaderPreferences(
    val mode: ReadingMode = ReadingMode.VERTICAL,
    val fit: PageFit = PageFit.PAGE,
    val canvas: ReaderCanvas = ReaderCanvas.SYSTEM,
    val tone: PageTone = PageTone.ORIGINAL,
    val orientation: ReaderOrientation = ReaderOrientation.SYSTEM,
    val awake: Boolean = false,
    val doubleTap: Boolean = true,
)

internal class ReaderPreferenceStore(context: Context) {
    private val values = context.getSharedPreferences("reader-preferences", Context.MODE_PRIVATE)

    private inline fun <reified T : Enum<T>> read(key: String, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == values.getString(key, null) } ?: fallback

    fun load() = ReaderPreferences(read("mode", ReadingMode.VERTICAL), read("fit", PageFit.PAGE),
        read("canvas", ReaderCanvas.SYSTEM), read("tone", PageTone.ORIGINAL),
        read("orientation", ReaderOrientation.SYSTEM), values.getBoolean("awake", false),
        values.getBoolean("doubleTap", true))

    fun save(value: ReaderPreferences) {
        values.edit {
            putString("mode", value.mode.name)
            putString("fit", value.fit.name)
            putString("canvas", value.canvas.name)
            putString("tone", value.tone.name)
            putString("orientation", value.orientation.name)
            putBoolean("awake", value.awake)
            putBoolean("doubleTap", value.doubleTap)
        }
    }
}
