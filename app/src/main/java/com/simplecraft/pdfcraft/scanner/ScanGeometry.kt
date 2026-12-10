package com.simplecraft.pdfcraft.scanner

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class Corner(val x: Float, val y: Float) {
    fun between(next: Corner, weight: Float) = Corner(x + (next.x - x) * weight, y + (next.y - y) * weight)
    fun distance(other: Corner) = hypot(x - other.x, y - other.y)
    fun rotate(turns: Int): Corner = when (turns.mod(4)) {
        1 -> Corner(1 - y, x)
        2 -> Corner(1 - x, 1 - y)
        3 -> Corner(y, 1 - x)
        else -> this
    }
}

internal data class Quad(val tl: Corner, val tr: Corner, val br: Corner, val bl: Corner) {
    val points get() = listOf(tl, tr, br, bl)
    val area get() = points.let { p ->
        abs(p.indices.sumOf { i ->
            val a = p[i]; val b = p[(i + 1) % 4]
            (a.x * b.y - b.x * a.y).toDouble()
        }).toFloat() * .5f
    }

    fun valid(minArea: Float = .015f): Boolean {
        val p = points
        return p.all { it.x in 0f..1f && it.y in 0f..1f } && area >= minArea && p.indices.all { i ->
            val a = p[i]; val b = p[(i + 1) % 4]; val c = p[(i + 2) % 4]
            a.distance(b) >= .045f && (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) > .001f
        }
    }

    fun fullyVisible() = points.all { it.x in .025f.. .975f && it.y in .025f.. .975f }
    fun similar(other: Quad, limit: Float) = points.zip(other.points).all { (a, b) -> a.distance(b) <= limit }
    fun mix(other: Quad, fraction: Float) = from(points.zip(other.points) { a, b -> a.between(b, fraction) })
    fun replace(index: Int, point: Corner) = from(points.toMutableList().apply { set(index, point) })
    fun split(fraction: Float): Pair<Quad, Quad> {
        val top = tl.between(tr, fraction)
        val bottom = bl.between(br, fraction)
        return Quad(tl, top, bottom, bl) to Quad(top, tr, br, bottom)
    }

    fun dimensions(width: Int, height: Int, edge: Int, maxPixels: Int): Pair<Int, Int> {
        fun length(a: Corner, b: Corner) = hypot((a.x - b.x) * width, (a.y - b.y) * height)
        val w = maxOf(length(tl, tr), length(bl, br)).coerceAtLeast(1f)
        val h = maxOf(length(tl, bl), length(tr, br)).coerceAtLeast(1f)
        val scale = minOf(1f, edge / maxOf(w, h), sqrt(maxPixels / (w * h)))
        return (w * scale).roundToInt().coerceAtLeast(1) to (h * scale).roundToInt().coerceAtLeast(1)
    }

    companion object {
        val Full = Quad(Corner(0f, 0f), Corner(1f, 0f), Corner(1f, 1f), Corner(0f, 1f))
        fun from(p: List<Corner>) = Quad(p[0], p[1], p[2], p[3])
        fun ordered(points: List<Corner>): Quad? {
            if (points.size != 4 || points.distinct().size != 4) return null
            val cx = points.map(Corner::x).average()
            val cy = points.map(Corner::y).average()
            val around = points.sortedBy { atan2(it.y - cy, it.x - cx) }
            val start = around.indices.minBy { around[it].x + around[it].y }
            return from(List(4) { around[(start + it) % 4] }).takeIf { it.valid() }
        }
    }
}

internal enum class Enhancement(val label: String) {
    ORIGINAL("Original"), AUTO("Auto"), COLOR("Colour"), GRAY("Grayscale"), BINARY("Black and white"),
    CONTRAST("High contrast"), PHOTO("Photo")
}
internal enum class ScanMode(val label: String, val enhancement: Enhancement) {
    DOCUMENT("Document", Enhancement.AUTO), RECEIPT("Receipt", Enhancement.BINARY), CARD("ID card", Enhancement.COLOR),
    BOOK("Book", Enhancement.GRAY), BOARD("Whiteboard", Enhancement.CONTRAST), PHOTO("Photo", Enhancement.PHOTO)
}
internal enum class ScanQuality(val label: String, val edge: Int, val jpeg: Int) {
    MAXIMUM("Maximum (lossless)", 2800, 100), HIGH("High", 2300, 92),
    BALANCED("Balanced", 1800, 85), SMALL("Small file", 1250, 73)
}
internal data class Tuning(val brightness: Int = 0, val contrast: Int = 0, val saturation: Int = 0,
    val exposure: Int = 0, val sharpness: Int = 0, val threshold: Int = 0, val shadows: Boolean = true) {
    fun valid() = listOf(brightness, contrast, saturation, exposure, threshold).all { it in -50..50 } && sharpness in 0..50
}
