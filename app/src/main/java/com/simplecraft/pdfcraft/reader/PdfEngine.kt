package com.simplecraft.pdfcraft.reader

import kotlinx.coroutines.Deferred
import kotlin.math.roundToInt

internal enum class PdfFailure {
    TEXT_UNAVAILABLE, TEXT_LIMIT,
    ACCESS_REVOKED, SOURCE_CHANGED, SOURCE_UNAVAILABLE, SOURCE_LIMIT, STORAGE_LIMIT, UNSUPPORTED_OR_DAMAGED,
    PASSWORD_REQUIRED_OR_UNSUPPORTED, PASSWORD_REJECTED_OR_UNSUPPORTED, PASSWORD_UNAVAILABLE,
    INVALID_PAGE, RENDER_FAILED, MEMORY_LIMIT, WORKER_FAILED, READER_BUSY
}

internal class PdfException(val failure: PdfFailure) : Exception()

internal enum class PlatformPath { CLASSIC, EXTENSION, ENHANCED }

internal fun platformPath(sdk: Int, sExtension: Int): PlatformPath = when {
    sdk >= 35 -> PlatformPath.ENHANCED
    sdk >= 30 && sExtension >= 13 -> PlatformPath.EXTENSION
    else -> PlatformPath.CLASSIC
}

internal data class PdfCapabilities(val path: PlatformPath) {
    val textInteraction: Boolean get() = path != PlatformPath.CLASSIC
    val links: Boolean get() = textInteraction
    val passwordOpening: Boolean get() = path != PlatformPath.CLASSIC
    val enhancedAppearances: Boolean get() = path != PlatformPath.CLASSIC
}

internal data class PageGeometry(val widthPoints: Int, val heightPoints: Int, val rotationDegrees: Int? = null) {
    // Framework dimensions already include the page's intrinsic rotation.
    val valid: Boolean get() = widthPoints > 0 && heightPoints > 0
}

internal enum class RenderPriority { VISIBLE, ADJACENT, PREVIEW, THUMBNAIL }

internal const val TILE_EDGE = 512
internal const val MAX_OUTPUT_EDGE = 2048
internal const val MAX_VIRTUAL_EDGE = 32768
internal const val MAX_RENDER_BYTES = 16 * 1024 * 1024
internal const val MAX_PAGE_COUNT = 250_000
internal const val MAX_PASSWORD_LENGTH = 1024

internal data class RenderRegion(
    val fullWidth: Int, val fullHeight: Int,
    val left: Int, val top: Int, val width: Int, val height: Int,
) {
    val valid: Boolean get() = fullWidth in 1..MAX_VIRTUAL_EDGE && fullHeight in 1..MAX_VIRTUAL_EDGE &&
        width in 1..MAX_OUTPUT_EDGE && height in 1..MAX_OUTPUT_EDGE &&
        left >= 0 && top >= 0 && left.toLong() + width <= fullWidth && top.toLong() + height <= fullHeight &&
        width.toLong() * height * 4 <= MAX_RENDER_BYTES

    val bytes: Int get() {
        require(valid)
        return width * height * 4
    }

    companion object {
        fun fit(page: PageGeometry, width: Int, height: Int): RenderRegion {
            val size = pageSize(page, width, height, MAX_OUTPUT_EDGE)
            return RenderRegion(size.first, size.second, 0, 0, size.first, size.second)
        }

        fun tile(page: PageGeometry, longEdge: Int, column: Int, row: Int): RenderRegion {
            val (width, height) = pageSize(page, longEdge, longEdge, MAX_VIRTUAL_EDGE)
            val x = column.toLong() * TILE_EDGE
            val y = row.toLong() * TILE_EDGE
            require(x in 0L until width.toLong() && y in 0L until height.toLong())
            return RenderRegion(width, height, x.toInt(), y.toInt(),
                minOf(TILE_EDGE, width - x.toInt()), minOf(TILE_EDGE, height - y.toInt()))
        }

        private fun pageSize(page: PageGeometry, width: Int, height: Int, limit: Int): Pair<Int, Int> {
            require(page.valid && width in 1..limit && height in 1..limit)
            val scale = minOf(width.toDouble() / page.widthPoints, height.toDouble() / page.heightPoints)
            return (page.widthPoints * scale).roundToInt().coerceIn(1, width) to
                (page.heightPoints * scale).roundToInt().coerceIn(1, height)
        }
    }
}

internal interface PdfEngine<Source, Raster> {
    suspend fun open(source: Source, password: String?): PdfDocument<Raster>
}

internal interface PdfDocument<Raster> {
    val textAccess: PdfTextAccess? get() = null
    val pageCount: Int
    val capabilities: PdfCapabilities
    val disconnected: Deferred<Unit>
    suspend fun geometry(page: Int): PageGeometry
    suspend fun render(page: Int, region: RenderRegion): Raster
    suspend fun close()
}
