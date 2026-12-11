package com.simplecraft.pdfcraft.structural

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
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

internal fun decodePageImage(file: File, maxSide: Int, additionalFormats: Set<String> = emptySet()): DecodedPageImage {
    var dimensions = Paper(0, 0)
    val bitmap = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val size = info.size
            dimensions = Paper(size.width, size.height)
            val pixels = size.width.toLong() * size.height
            if (size.width < 1 || size.height < 1 || pixels > 100_000_000L ||
                (info.mimeType.lowercase() !in setOf("image/jpeg", "image/png", "image/webp", "image/heif", "image/heic") &&
                    info.mimeType.lowercase() !in additionalFormats))
                throw IllegalArgumentException("Unsupported image")
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            decoder.isMutableRequired = true
            val scale = minOf(1.0, maxSide.toDouble() / maxOf(size.width, size.height),
                sqrt(4_000_000.0 / pixels))
            decoder.setTargetSize(maxOf(1, (size.width * scale).roundToInt()), maxOf(1, (size.height * scale).roundToInt()))
        }
    } catch (_: Exception) {
        fail(StructuralError.IMAGE)
    }
    return DecodedPageImage(bitmap, dimensions)
}

internal enum class PdfImageEncoding { RGB, GRAY, BINARY, JPEG }
internal class PdfImage private constructor(val bitmap: Bitmap?, val jpeg: JpegPageSource?, val placement: ImagePlacement,
    val encoding: PdfImageEncoding, val jpegQuality: Int) {
    constructor(bitmap: Bitmap, placement: ImagePlacement, encoding: PdfImageEncoding = PdfImageEncoding.RGB,
        jpegQuality: Int = 90) : this(bitmap, null, placement, encoding, jpegQuality)
    constructor(jpeg: JpegPageSource, placement: ImagePlacement) : this(null, jpeg, placement, PdfImageEncoding.JPEG, 100)
    val width get() = jpeg?.width ?: checkNotNull(bitmap).width
    val height get() = jpeg?.height ?: checkNotNull(bitmap).height
}

internal suspend fun writeImagePage(source: File, target: File, placement: ImagePlacement) =
    writeImageDocument(target, 1) {
        val original = eligibleJpeg(source, 2500)
        if (original != null) {
            val checked = decodePageImage(source, 128)
            try {
                if (checked.dimensions != Paper(original.width, original.height)) fail(StructuralError.IMAGE)
            } finally { checked.bitmap.recycle() }
            PdfImage(original, placement)
        } else PdfImage(decodePageImage(source, 2500).bitmap, placement)
    }

/** Owns each supplied bitmap until that page's stream has been written. */
internal suspend fun writeImageDocument(target: File, count: Int, page: suspend (Int) -> PdfImage) {
    if (count !in 1..MAX_PAGES) fail(StructuralError.INVALID_REQUEST)
    if (!target.createNewFile()) fail(StructuralError.STORAGE)
    try {
        java.io.FileOutputStream(target).use { file ->
            val stream = file.buffered()
            val out = ImagePdfStream(stream, count * 4 + 3)
            out.ascii("%PDF-1.4\n")
            out.write(byteArrayOf(37, -30, -29, -49, -45, 10))
            out.objectBody(1, "<< /Type /Catalog /Pages 2 0 R >>")
            val children = (0 until count).joinToString(" ") { "${3 + it * 4} 0 R" }
            out.objectBody(2, "<< /Type /Pages /Count $count /Kids [$children] >>")
            for (index in 0 until count) {
                currentCoroutineContext().ensureActive()
                reserve(checkNotNull(target.parentFile), 16L * 1024 * 1024)
                val image = page(index)
                try { writeImageObjects(out, 3 + index * 4, image) } finally { image.bitmap?.recycle() }
            }
            out.finish()
            stream.flush()
            file.fd.sync()
        }
    } catch (error: Throwable) {
        target.delete()
        throw error
    }
}

private suspend fun writeImageObjects(out: ImagePdfStream, index: Int, image: PdfImage) {
    val placement = image.placement
    val encoding = image.encoding
    val jpegQuality = image.jpegQuality
    if (!placement.valid() || jpegQuality !in 1..100) fail(StructuralError.INVALID_REQUEST)
    val (width, height) = placement.paper
    val margin = placement.margin
    val (red, green, blue) = listOf(Color.red(placement.background), Color.green(placement.background), Color.blue(placement.background))
    val rect = placement.bounds(image.width, image.height)
    val contents = String.format(Locale.ROOT,
        "q %.6f %.6f %.6f rg 0 0 %d %d re f %d %d %d %d re W n %.6f 0 0 %.6f %.6f %.6f cm /Image Do Q\n",
        red / 255.0, green / 255.0, blue / 255.0, width, height, margin, margin, width - 2 * margin,
        height - 2 * margin, rect.width(), rect.height(), rect.left, height - rect.bottom)
    out.objectBody(index, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $width $height] " +
        "/Resources << /XObject << /Image ${index + 2} 0 R >> >> /Contents ${index + 1} 0 R >>")
    out.objectBody(index + 1, "<< /Length ${contents.length} >>\nstream\n${contents}endstream")
    out.startObject(index + 2)
    val color = if (encoding == PdfImageEncoding.GRAY || encoding == PdfImageEncoding.BINARY) "DeviceGray" else "DeviceRGB"
    val bits = if (encoding == PdfImageEncoding.BINARY) 1 else 8
    val filter = if (encoding == PdfImageEncoding.JPEG) "DCTDecode" else "FlateDecode"
    out.ascii("<< /Type /XObject /Subtype /Image /Width ${image.width} /Height ${image.height} " +
        "/ColorSpace /$color /BitsPerComponent $bits /Filter /$filter /Length ${index + 3} 0 R >>\nstream\n")
    val start = out.count
    val jpeg = image.jpeg
    if (jpeg != null) jpeg.file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
        }
    } else if (encoding == PdfImageEncoding.JPEG) {
        val bitmap = checkNotNull(image.bitmap)
        if (bitmap.hasAlpha() || !bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)) fail(StructuralError.IMAGE)
    } else writeFlate(out, checkNotNull(image.bitmap), encoding, red, green, blue)
    val length = out.count - start
    out.ascii("\nendstream\nendobj\n")
    out.objectBody(index + 3, length.toString())
}

private suspend fun writeFlate(out: ImagePdfStream, bitmap: Bitmap, mode: PdfImageEncoding, red: Int, green: Int, blue: Int) {
    val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
    try {
        val encoded = DeflaterOutputStream(out, deflater, 32 * 1024)
        val row = IntArray(bitmap.width)
        val bytes = ByteArray(when (mode) {
            PdfImageEncoding.RGB -> bitmap.width * 3
            PdfImageEncoding.BINARY -> (bitmap.width + 7) / 8
            else -> bitmap.width
        })
        fun channel(value: Int, background: Int, alpha: Int) = (value * alpha + background * (255 - alpha) + 127) / 255
        for (y in 0 until bitmap.height) {
            currentCoroutineContext().ensureActive()
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            if (mode == PdfImageEncoding.BINARY) bytes.fill(0)
            for ((x, pixel) in row.withIndex()) {
                val alpha = Color.alpha(pixel)
                val r = channel(Color.red(pixel), red, alpha)
                val g = channel(Color.green(pixel), green, alpha)
                val b = channel(Color.blue(pixel), blue, alpha)
                val grey = (77 * r + 150 * g + 29 * b) shr 8
                when (mode) {
                    PdfImageEncoding.RGB -> {
                        bytes[x * 3] = r.toByte()
                        bytes[x * 3 + 1] = g.toByte()
                        bytes[x * 3 + 2] = b.toByte()
                    }
                    PdfImageEncoding.BINARY -> if (grey >= 128) {
                        val byte = x / 8
                        bytes[byte] = (bytes[byte].toInt() or (128 shr (x % 8))).toByte()
                    }
                    else -> bytes[x] = grey.toByte()
                }
            }
            encoded.write(bytes)
        }
        encoded.finish()
    } finally { deflater.end() }
}

private class ImagePdfStream(stream: OutputStream, entries: Int) : FilterOutputStream(stream) {
    private val offsets = LongArray(entries)
    var count = 0L
        private set

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (length.toLong() > MAX_BYTES - count) fail(StructuralError.SIZE_LIMIT)
        out.write(bytes, offset, length)
        count += length
    }

    override fun write(value: Int) {
        if (count >= MAX_BYTES) fail(StructuralError.SIZE_LIMIT)
        out.write(value)
        count++
    }
    fun ascii(text: String) { write(text.toByteArray(Charsets.US_ASCII)) }
    fun startObject(index: Int) { offsets[index] = count; ascii("$index 0 obj\n") }
    fun objectBody(index: Int, value: String) { startObject(index); ascii("$value\nendobj\n") }

    fun finish() {
        val xref = count
        ascii("xref\n0 ${offsets.size}\n0000000000 65535 f \n")
        for (index in 1 until offsets.size) ascii(String.format(Locale.ROOT, "%010d 00000 n \n", offsets[index]))
        ascii("trailer\n<< /Size ${offsets.size} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
    }
}
