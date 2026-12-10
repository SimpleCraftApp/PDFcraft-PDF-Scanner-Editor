package com.simplecraft.pdfcraft.structural

import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class PagePreview(val paper: Paper, val raster: OrganiserRaster? = null, val image: OrganiserSource? = null)

@Composable
internal fun pagePreview(origin: AssemblyOrigin, sources: Map<Int, OrganiserSource>, thumbnails: OrganiserThumbnails,
    large: Boolean = false): State<PagePreview?> {
    val source = (origin as? AssemblyOrigin.Source)?.let { sources[it.key] }
    return produceState<PagePreview?>(null, origin, source, thumbnails, large) {
        value = when {
            origin is AssemblyOrigin.Blank -> PagePreview(origin.paper)
            source?.image != null -> PagePreview(source.image.paper, image = source)
            origin is AssemblyOrigin.Source && source != null -> try {
                thumbnails.render(source, origin.index, large)?.let { PagePreview(it.paper, it) }
            } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
            else -> null
        }
    }
}

@Composable
internal fun DrawOrganiserPage(preview: PagePreview, page: LogicalPage, modifier: Modifier = Modifier,
    cropGuide: PageCrop? = null, onCropGuide: ((PageCrop) -> Unit)? = null) {
    val paper = preview.paper
    val upright = paper.rotated(page.rotation)
    val cropped = page.crop.visible(upright)
    val resize = page.resize
    val result = resize?.paper ?: cropped
    val accent = MaterialTheme.colorScheme.primary
    val guide by rememberUpdatedState(cropGuide)
    val changeGuide by rememberUpdatedState(onCropGuide)
    if (result.width <= 0 || result.height <= 0 || cropped.width <= 0 || cropped.height <= 0) return
    val gesture = if (onCropGuide == null) Modifier else Modifier.pointerInput(page.id, upright) {
        var edge = -1
        var original = PageCrop()
        var movement = 0f
        var units = 1f
        detectDragGestures(onDragStart = { touch ->
            original = guide ?: PageCrop()
            units = minOf(size.width.toFloat() / upright.width, size.height.toFloat() / upright.height)
            val x = (touch.x - (size.width - upright.width * units) / 2) / units
            val y = (touch.y - (size.height - upright.height * units) / 2) / units
            val distances = listOf(abs(x - original.left), abs(y - original.top),
                abs(x - (upright.width - original.right)), abs(y - (upright.height - original.bottom)))
            edge = distances.indices.minBy { distances[it] }
            movement = 0f
        }) { change, delta ->
            change.consume()
            movement += if (edge % 2 == 0) delta.x else delta.y
            val shift = (movement / units).roundToInt()
            fun bound(value: Int, maximum: Int) = value.coerceIn(0, minOf(MAX_PAPER_SIDE, maximum.coerceAtLeast(0)))
            val updated = when (edge) {
                0 -> original.copy(left = bound(original.left + shift, upright.width - original.right - MIN_VISIBLE_SIDE))
                1 -> original.copy(top = bound(original.top + shift, upright.height - original.bottom - MIN_VISIBLE_SIDE))
                2 -> original.copy(right = bound(original.right - shift, upright.width - original.left - MIN_VISIBLE_SIDE))
                else -> original.copy(bottom = bound(original.bottom - shift, upright.height - original.top - MIN_VISIBLE_SIDE))
            }
            changeGuide?.invoke(updated)
        }
    }
    Canvas(modifier.then(gesture)) {
        val scale = minOf(size.width / result.width, size.height / result.height)
        if (scale <= 0f) return@Canvas
        val left = (size.width - result.width * scale) / 2
        val top = (size.height - result.height * scale) / 2
        drawIntoCanvas { compose ->
            val canvas = compose.nativeCanvas
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.save()
            canvas.translate(left, top)
            canvas.scale(scale, scale)
            canvas.clipRect(0f, 0f, result.width.toFloat(), result.height.toFloat())
            canvas.drawColor(android.graphics.Color.WHITE)
            canvas.save()
            val inset = resize?.margin ?: 0
            val fit = if (resize?.mode != ResizeMode.FIT) 1f else minOf(
                (result.width - 2f * inset) / cropped.width, (result.height - 2f * inset) / cropped.height)
            canvas.translate((result.width - cropped.width * fit) / 2, (result.height - cropped.height * fit) / 2)
            canvas.scale(fit, fit)
            canvas.clipRect(0f, 0f, cropped.width.toFloat(), cropped.height.toFloat())
            canvas.translate(-page.crop.left.toFloat(), -page.crop.top.toFloat())
            canvas.translate(upright.width / 2f, upright.height / 2f)
            canvas.rotate(page.rotation.toFloat())
            canvas.translate(-paper.width / 2f, -paper.height / 2f)
            val image = preview.image?.image
            val thumbnail = preview.image?.thumbnail
            if (image != null && thumbnail != null) {
                canvas.drawColor(image.background)
                val margin = image.margin.toFloat()
                canvas.clipRect(margin, margin, paper.width - margin, paper.height - margin)
                val original = preview.image.imageSize ?: Paper(thumbnail.width, thumbnail.height)
                canvas.drawBitmap(thumbnail, null, image.bounds(original.width, original.height), paint)
            } else if (preview.raster != null) {
                canvas.drawBitmap(preview.raster.bitmap, null, RectF(0f, 0f, paper.width.toFloat(), paper.height.toFloat()), paint)
            }
            canvas.restore()
            canvas.restore()
        }
        cropGuide?.let {
            val a = Offset(left + it.left * scale, top + it.top * scale)
            val b = Offset(left + (upright.width - it.right) * scale, top + (upright.height - it.bottom) * scale)
            if (a.x < b.x && a.y < b.y) {
                val end = Offset(b.x, a.y)
                val start = Offset(a.x, b.y)
                drawLine(accent, a, end, 3f)
                drawLine(accent, end, b, 3f)
                drawLine(accent, b, start, 3f)
                drawLine(accent, start, a, 3f)
            }
        }
    }
}
