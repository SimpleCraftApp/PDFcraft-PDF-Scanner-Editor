package com.simplecraft.pdfcraft.structural

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

/** A synthetic catalog with only a page tree, suitable for the conservative mapping policy. */
internal fun unadornedPdf(file: File, widths: List<Int>, height: Int = 500): File {
    val bytes = ByteArrayOutputStream()
    fun append(text: String) { bytes.write(text.toByteArray(Charsets.US_ASCII)) }
    val offsets = ArrayList<Int>()
    fun pdfObject(body: String) {
        offsets.add(bytes.size())
        append("${offsets.size} 0 obj\n$body\nendobj\n")
    }
    append("%PDF-1.4\n")
    pdfObject("<< /Type /Catalog /Pages 2 0 R >>")
    val children = widths.indices.joinToString(" ") { "${it + 3} 0 R" }
    pdfObject("<< /Type /Pages /Count ${widths.size} /Kids [$children] >>")
    widths.forEach { width ->
        pdfObject("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $width $height] /Resources << >> >>")
    }
    val xref = bytes.size()
    append("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
    offsets.forEach { append(String.format(Locale.ROOT, "%010d 00000 n \n", it)) }
    append("trailer\n<< /Root 1 0 R /Size ${offsets.size + 1} >>\nstartxref\n$xref\n%%EOF\n")
    file.writeBytes(bytes.toByteArray())
    return file
}
