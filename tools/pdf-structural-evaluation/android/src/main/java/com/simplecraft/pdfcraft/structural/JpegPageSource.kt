package com.simplecraft.pdfcraft.structural

import java.io.DataInputStream
import java.io.File
import java.io.IOException

internal data class JpegPageSource(val file: File, val width: Int, val height: Int)

/**
 * Only single-scan baseline JFIF with no extra metadata is eligible. The encoder falls back
 * to upright, colour-normalised pixels for EXIF, ICC, alternate encodings and ambiguities.
 */
internal fun eligibleJpeg(file: File, maxSide: Int): JpegPageSource? {
    if (file.length() !in 32..MAX_IMAGE_BYTES) return null
    return try {
        DataInputStream(file.inputStream().buffered()).use { input ->
            if (input.readUnsignedShort() != 0xffd8) return null
            var jfif = false
            var width = 0
            var height = 0
            repeat(128) {
                if (input.readUnsignedByte() != 0xff) return null
                var marker = input.readUnsignedByte()
                while (marker == 0xff) marker = input.readUnsignedByte()
                if (marker !in setOf(0xe0, 0xc0, 0xc4, 0xdb, 0xdd, 0xda)) return null
                val length = input.readUnsignedShort()
                if (length !in 2..65_535) return null
                when (marker) {
                    0xe0 -> {
                        if (jfif || length != 16) return null
                        val header = ByteArray(14).also(input::readFully)
                        if (!header.copyOfRange(0, 5).contentEquals(byteArrayOf(74, 70, 73, 70, 0)) ||
                            header[12] != 0.toByte() || header[13] != 0.toByte()) return null
                        jfif = true
                    }
                    0xc0 -> {
                        if (width != 0 || length != 17 || input.readUnsignedByte() != 8) return null
                        height = input.readUnsignedShort()
                        width = input.readUnsignedShort()
                        if (width !in 64..maxSide || height !in 64..maxSide || width.toLong() * height > 4_000_000 ||
                            input.readUnsignedByte() != 3) return null
                        for (id in 1..3) {
                            if (input.readUnsignedByte() != id) return null
                            input.readUnsignedShort()
                        }
                    }
                    0xda -> {
                        if (!jfif || width == 0 || length != 12 || input.readUnsignedByte() != 3) return null
                        for (id in 1..3) {
                            if (input.readUnsignedByte() != id) return null
                            input.readUnsignedByte()
                        }
                        if (input.readUnsignedByte() != 0 || input.readUnsignedByte() != 63 || input.readUnsignedByte() != 0) return null
                        var prefix = false
                        while (true) {
                            val value = input.read()
                            if (value < 0) return null
                            if (!prefix) { prefix = value == 0xff; continue }
                            when (value) {
                                0xff -> Unit
                                0, in 0xd0..0xd7 -> prefix = false
                                0xd9 -> return if (input.read() == -1) JpegPageSource(file, width, height) else null
                                else -> return null
                            }
                        }
                    }
                    else -> if (input.skipBytes(length - 2) != length - 2) return null
                }
            }
            null
        }
    } catch (_: IOException) { null }
}
