package com.simplecraft.pdfcraft.structural

internal enum class ImageTone(val label: String) { PRESERVE("Preserve colour"), GRAYSCALE("Grayscale images"), BINARY("Black and white scans") }
internal enum class CompressionPreset(val label: String, val dpi: Int, val quality: Int) {
    LOSSLESS("Lossless", 0, 0), HIGH("High quality", 300, 92), BALANCED("Balanced", 200, 82),
    MAXIMUM("Maximum", 120, 62), CUSTOM("Custom", 200, 82), TARGET("Target size", 300, 92)
}
internal data class CompressionSettings(val dpi: Int, val quality: Int, val tone: ImageTone = ImageTone.PRESERVE,
    val streams: Boolean = true, val objects: Boolean = true, val deduplicate: Boolean = true,
    val recompressFlate: Boolean = false) {
    val lossless get() = dpi == 0
    fun valid() = if (lossless) quality == 0 && tone == ImageTone.PRESERVE else dpi in 72..600 && quality in 35..98
    fun wire() = intArrayOf(dpi, quality, tone.ordinal, (if (streams) 1 else 0) + (if (objects) 2 else 0) +
        (if (deduplicate) 4 else 0) + (if (recompressFlate) 8 else 0))
}
internal data class TargetCompression(val bytes: Long, val minDpi: Int = 120, val minQuality: Int = 60,
    val stronger: Boolean = true, val allowGray: Boolean = false) {
    fun valid(settings: CompressionSettings) = bytes in 1024..MAX_BYTES && !settings.lossless &&
        minDpi in 72..settings.dpi && minQuality in 35..settings.quality
}
internal data class CompressionRequest(val settings: CompressionSettings, val target: TargetCompression? = null) {
    fun valid() = settings.valid() && target?.valid(settings) != false

    fun candidates(): List<CompressionSettings> {
        if (!valid()) fail(StructuralError.INVALID_REQUEST)
        val goal = target ?: return listOf(settings)
        val floor = if (goal.stronger) settings.copy(dpi = goal.minDpi, quality = goal.minQuality) else settings
        return buildList {
            add(settings)
            if (goal.stronger) {
                add(settings.copy(dpi = (settings.dpi + floor.dpi) / 2, quality = (settings.quality + floor.quality) / 2))
                add(floor)
            }
            if (goal.allowGray && settings.tone == ImageTone.PRESERVE) add(floor.copy(tone = ImageTone.GRAYSCALE))
        }.distinct()
    }
}

internal data class ImageInventory(val images: Int, val kib: Int, val optimized: Int, val skipped: Int, val deduplicated: Int,
    val recompressed: Int, val pdfVersion: Int, val graphics: Int, val optimizationMs: Int) {
    val category: String get() = when {
        images > 0 && graphics and 1 != 0 -> "Mixed text and images"
        images > 0 -> "Image-heavy or image-based"
        graphics and 1 != 0 -> "Text-oriented"
        graphics and 2 != 0 -> "Vector graphics"
        else -> "No confidently classified content"
    }
}
