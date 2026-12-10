package com.simplecraft.pdfcraft.structural

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import android.system.Os
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal const val MAX_IMAGE_BYTES = 32L * 1024 * 1024
internal enum class ImageFit { FIT, FILL }

internal data class ImagePlacement(val paper: Paper, val margin: Int, val fit: ImageFit, val background: Int = Color.WHITE) {
    fun valid() = PageResize(paper, margin, ResizeMode.FIT).valid() && Color.alpha(background) == 255

    fun bounds(width: Int, height: Int): RectF {
        val innerWidth = paper.width - margin * 2f
        val innerHeight = paper.height - margin * 2f
        val x = innerWidth / width
        val y = innerHeight / height
        val scale = if (fit == ImageFit.FILL) maxOf(x, y) else minOf(x, y)
        val halfWidth = width * scale / 2
        val halfHeight = height * scale / 2
        return RectF(paper.width / 2f - halfWidth, paper.height / 2f - halfHeight,
            paper.width / 2f + halfWidth, paper.height / 2f + halfHeight)
    }
}

internal suspend fun imageSnapshot(descriptor: ParcelFileDescriptor, file: File, expected: Fingerprint): File {
    if (expected.bytes !in 1..MAX_IMAGE_BYTES || !file.createNewFile()) fail(StructuralError.SIZE_LIMIT)
    file.outputStream().use { out ->
        val buffer = ByteArray(64 * 1024)
        var offset = 0L
        while (offset < expected.bytes) {
            currentCoroutineContext().ensureActive()
            val read = Os.pread(descriptor.fileDescriptor, buffer, 0,
                minOf(buffer.size.toLong(), expected.bytes - offset).toInt(), offset)
            if (read <= 0) fail(StructuralError.SOURCE_CHANGED)
            out.write(buffer, 0, read)
            offset += read
        }
    }
    if (privateRead(file) { fingerprint(it, MAX_IMAGE_BYTES) } != expected) fail(StructuralError.SOURCE_CHANGED)
    return file
}

internal data class DecodedPageImage(val bitmap: Bitmap, val dimensions: Paper)

internal fun decodePageImage(file: File, maxSide: Int): DecodedPageImage {
    var dimensions = Paper(0, 0)
    val bitmap = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val size = info.size
            dimensions = Paper(size.width, size.height)
            val pixels = size.width.toLong() * size.height
            if (size.width < 1 || size.height < 1 || pixels > 100_000_000L ||
                info.mimeType.lowercase() !in setOf("image/jpeg", "image/png", "image/webp", "image/heif", "image/heic"))
                throw IllegalArgumentException("Unsupported image")
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = minOf(1.0, maxSide.toDouble() / maxOf(size.width, size.height),
                sqrt(4_000_000.0 / pixels))
            decoder.setTargetSize(maxOf(1, (size.width * scale).roundToInt()), maxOf(1, (size.height * scale).roundToInt()))
        }
    } catch (_: Exception) {
        fail(StructuralError.IMAGE)
    }
    return DecodedPageImage(bitmap, dimensions)
}

internal suspend fun writeImagePage(source: File, target: File, placement: ImagePlacement) {
    if (!placement.valid()) fail(StructuralError.INVALID_REQUEST)
    val (bitmap) = decodePageImage(source, 2500)
    try {
        if (!target.createNewFile()) fail(StructuralError.STORAGE)
        target.outputStream().buffered().use { stream -> writeImagePdf(ImagePdfStream(stream), bitmap, placement) }
    } finally { bitmap.recycle() }
}

private suspend fun writeImagePdf(out: ImagePdfStream, bitmap: Bitmap, placement: ImagePlacement) {
    val (width, height) = placement.paper
    val margin = placement.margin
    val (red, green, blue) = listOf(Color.red(placement.background), Color.green(placement.background), Color.blue(placement.background))
    val rect = placement.bounds(bitmap.width, bitmap.height)
    val contents = String.format(Locale.ROOT,
        "q %.6f %.6f %.6f rg 0 0 %d %d re f %d %d %d %d re W n %.6f 0 0 %.6f %.6f %.6f cm /Image Do Q\n",
        red / 255.0, green / 255.0, blue / 255.0, width, height, margin, margin, width - 2 * margin,
        height - 2 * margin, rect.width(), rect.height(), rect.left, height - rect.bottom)
    out.ascii("%PDF-1.4\n")
    out.write(byteArrayOf(37, -30, -29, -49, -45, 10))
    out.objectBody(1, "<< /Type /Catalog /Pages 2 0 R >>")
    out.objectBody(2, "<< /Type /Pages /Count 1 /Kids [3 0 R] >>")
    out.objectBody(3, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $width $height] " +
        "/Resources << /XObject << /Image 5 0 R >> >> /Contents 4 0 R >>")
    out.objectBody(4, "<< /Length ${contents.length} >>\nstream\n${contents}endstream")
    out.startObject(5)
    out.ascii("<< /Type /XObject /Subtype /Image /Width ${bitmap.width} /Height ${bitmap.height} " +
        "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode /Length 6 0 R >>\nstream\n")
    val start = out.count
    val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
    try {
        val encoded = DeflaterOutputStream(out, deflater, 32 * 1024)
        val row = IntArray(bitmap.width)
        val bytes = ByteArray(bitmap.width * 3)
        fun channel(value: Int, background: Int, alpha: Int) =
            ((value * alpha + background * (255 - alpha) + 127) / 255).toByte()
        for (y in 0 until bitmap.height) {
            currentCoroutineContext().ensureActive()
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            row.forEachIndexed { x, pixel ->
                val alpha = Color.alpha(pixel)
                bytes[x * 3] = channel(Color.red(pixel), red, alpha)
                bytes[x * 3 + 1] = channel(Color.green(pixel), green, alpha)
                bytes[x * 3 + 2] = channel(Color.blue(pixel), blue, alpha)
            }
            encoded.write(bytes)
        }
        encoded.finish()
    } finally { deflater.end() }
    val length = out.count - start
    out.ascii("\nendstream\nendobj\n")
    out.objectBody(6, length.toString())
    out.finish()
}

private class ImagePdfStream(stream: OutputStream) : FilterOutputStream(stream) {
    private val offsets = LongArray(7)
    var count = 0L
        private set

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        out.write(bytes, offset, length)
        count += length
    }

    override fun write(value: Int) { out.write(value); count++ }
    fun ascii(text: String) { write(text.toByteArray(Charsets.US_ASCII)) }
    fun startObject(index: Int) { offsets[index] = count; ascii("$index 0 obj\n") }
    fun objectBody(index: Int, value: String) { startObject(index); ascii("$value\nendobj\n") }

    fun finish() {
        val xref = count
        ascii("xref\n0 ${offsets.size}\n0000000000 65535 f \n")
        offsets.drop(1).forEach { ascii(String.format(Locale.ROOT, "%010d 00000 n \n", it)) }
        ascii("trailer\n<< /Size ${offsets.size} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
    }
}
