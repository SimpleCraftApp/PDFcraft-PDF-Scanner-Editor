package com.simplecraft.pdfcraft.documents

internal fun pdfSignature(prefix: ByteArray, length: Int): Boolean {
    val end = minOf(length, prefix.size, 1024) - 5
    return (0..end).any { i ->
        prefix[i] == 37.toByte() && prefix[i + 1] == 80.toByte() && prefix[i + 2] == 68.toByte() &&
            prefix[i + 3] == 70.toByte() && prefix[i + 4] == 45.toByte()
    }
}
