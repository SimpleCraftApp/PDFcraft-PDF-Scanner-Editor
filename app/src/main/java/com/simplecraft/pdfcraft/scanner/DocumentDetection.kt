package com.simplecraft.pdfcraft.scanner

import kotlin.math.abs
import kotlin.math.roundToInt

internal data class LumaFrame(val width: Int, val height: Int, val pixels: ByteArray) {
    init { require(width in 8..384 && height in 8..384 && pixels.size == width * height) }
    fun value(index: Int) = pixels[index].toInt() and 255
}

internal data class Detection(val corners: Quad?, val guidance: String, val captureReady: Boolean)

internal object DocumentDetection {
    fun find(frame: LumaFrame, mode: ScanMode): Quad? {
        val (w, h) = frame
        val hist = IntArray(256)
        for (i in frame.pixels.indices) hist[frame.value(i)]++
        val total = w * h
        val sum = hist.indices.sumOf { it * hist[it] }
        var left = 0
        var levels = 0
        var best = 0.0
        var threshold = 0
        for (level in 0..254) {
            left += hist[level]
            levels += level * hist[level]
            if (left == 0 || left == total) continue
            val diff = levels.toDouble() / left - (sum - levels).toDouble() / (total - left)
            val score = left.toDouble() * (total - left) * diff * diff
            if (score > best) { best = score; threshold = level }
        }
        if (best < total.toDouble() * total * 80) return null
        var winning = 0f
        var result: Quad? = null
        // Examine both polarities. The outer-background component normally touches multiple edges.
        for (bright in listOf(true, false)) {
            val seen = BooleanArray(total)
            val queue = IntArray(total)
            fun matches(i: Int): Boolean = (frame.value(i) > threshold) == bright
            for (start in 0 until total) {
                if (seen[start] || !matches(start)) continue
                var read = 0
                var size = 1
                var borders = 0
                val extremes = IntArray(8) { start }
                val values = intArrayOf(Int.MAX_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MAX_VALUE,
                    Int.MAX_VALUE, Int.MAX_VALUE, Int.MIN_VALUE, Int.MIN_VALUE)
                queue[0] = start
                seen[start] = true
                while (read < size) {
                    val i = queue[read++]
                    val x = i % w
                    val y = i / w
                    if (x == 0) borders = borders or 1
                    if (x == w - 1) borders = borders or 2
                    if (y == 0) borders = borders or 4
                    if (y == h - 1) borders = borders or 8
                    val sumXY = x + y
                    val diff = x - y
                    if (sumXY < values[0]) { values[0] = sumXY; extremes[0] = i }
                    if (diff > values[1]) { values[1] = diff; extremes[1] = i }
                    if (sumXY > values[2]) { values[2] = sumXY; extremes[2] = i }
                    if (diff < values[3]) { values[3] = diff; extremes[3] = i }
                    if (x < values[4]) { values[4] = x; extremes[4] = i }
                    if (y < values[5]) { values[5] = y; extremes[5] = i }
                    if (x > values[6]) { values[6] = x; extremes[6] = i }
                    if (y > values[7]) { values[7] = y; extremes[7] = i }
                    fun add(j: Int) {
                        if (!seen[j] && matches(j)) {
                            seen[j] = true
                            queue[size++] = j
                        }
                    }
                    if (x > 0) add(i - 1)
                    if (x + 1 != w) add(i + 1)
                    if (y > 0) add(i - w)
                    if (y + 1 != h) add(i + w)
                }
                val fraction = size.toFloat() / total
                if (fraction !in .055f.. .92f || Integer.bitCount(borders) > 1) continue
                val quad = extremes.toList().chunked(4).mapNotNull { corners ->
                    Quad.ordered(corners.map { Corner((it % w + .5f) / w, (it / w + .5f) / h) })
                }.maxByOrNull(Quad::area) ?: continue
                val coverage = (fraction / quad.area).coerceAtMost(1f)
                if (coverage < .63f || quad.area < .08f) continue
                val (bw, bh) = quad.dimensions(w, h, 384, 384 * 384)
                val aspect = maxOf(bw, bh).toFloat() / minOf(bw, bh)
                val bias = when (mode) {
                    ScanMode.RECEIPT -> if (aspect > 2f) 1.3f else .8f
                    ScanMode.CARD -> if (aspect in 1.3f..2f) 1.2f else .85f
                    else -> 1f
                }
                val score = quad.area * coverage * bias
                if (score > winning) { winning = score; result = quad }
            }
        }
        return result
    }
}

internal class BoundaryTracker {
    private var smoothed: Quad? = null
    private var previous: LumaFrame? = null
    private var reference: LumaFrame? = null
    private var captured: Quad? = null
    private var stable = 0
    private var missing = 0

    fun captured(frame: LumaFrame?, quad: Quad?) {
        reference = frame
        captured = quad
        stable = 0
    }

    fun update(frame: LumaFrame, mode: ScanMode): Detection {
        val next = if (mode == ScanMode.PHOTO) null else DocumentDetection.find(frame, mode)
        val movement = difference(previous, frame)
        previous = frame
        if (next == null) {
            stable = 0
            if (++missing >= 3) smoothed = null
            return Detection(smoothed, if (mode == ScanMode.PHOTO) "Frame the photo" else "Keep the document inside the frame", false)
        }
        missing = 0
        val old = smoothed
        val aligned = old?.similar(next, .035f) == true
        smoothed = if (aligned) checkNotNull(old).mix(next, .45f) else next
        val quality = quality(frame, next, movement)
        if (aligned && quality == null) stable++ else stable = 0
        val same = captured?.similar(next, .07f) == true && difference(reference, frame) < 11
        return Detection(smoothed, quality ?: if (same) "Move to the next page" else "Document detected",
            stable >= 5 && !same)
    }

    private fun quality(frame: LumaFrame, quad: Quad, movement: Int): String? {
        if (!quad.fullyVisible()) return "Show all four corners"
        if (quad.area < .23f) return "Move closer"
        if (movement > 9) return "Hold steady"
        val (w, h) = frame
        val centre = quad.tl.between(quad.br, .5f)
        val left = ((centre.x - .2f) * w).roundToInt().coerceIn(1, w - 2)
        val right = ((centre.x + .2f) * w).roundToInt().coerceIn(left, w - 2)
        val top = ((centre.y - .2f) * h).roundToInt().coerceIn(1, h - 2)
        val bottom = ((centre.y + .2f) * h).roundToInt().coerceIn(top, h - 2)
        var sum = 0; var edge = 0; var clipped = 0; var count = 0
        for (y in top..bottom) for (x in left..right) {
            val i = y * w + x
            val v = frame.value(i)
            sum += v
            edge += abs(v * 4 - frame.value(i - 1) - frame.value(i + 1) - frame.value(i - w) - frame.value(i + w))
            if (v >= 252) clipped++
            count++
        }
        val horizontal = minOf(quad.tl.distance(quad.tr), quad.bl.distance(quad.br)) /
            maxOf(quad.tl.distance(quad.tr), quad.bl.distance(quad.br))
        val vertical = minOf(quad.tl.distance(quad.bl), quad.tr.distance(quad.br)) /
            maxOf(quad.tl.distance(quad.bl), quad.tr.distance(quad.br))
        return when {
            minOf(horizontal, vertical) < .5f -> "Hold the camera more squarely"
            sum / count < 65 -> "Improve lighting"
            clipped > count * .45 && edge / count < 14 -> "Reduce glare"
            edge / count < 4 -> "Hold steady and focus"
            else -> null
        }
    }

    private fun difference(previous: LumaFrame?, frame: LumaFrame): Int {
        if (previous == null || previous.width != frame.width || previous.height != frame.height) return 255
        var sum = 0
        for (i in frame.pixels.indices step 4) sum += abs(frame.value(i) - previous.value(i))
        return sum / ((frame.pixels.size + 3) / 4)
    }
}
