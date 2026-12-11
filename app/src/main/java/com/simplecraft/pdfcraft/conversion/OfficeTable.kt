package com.simplecraft.pdfcraft.conversion

import com.simplecraft.pdfcraft.reader.PdfPositionedWord
import kotlin.math.abs

internal fun extractAlignedTable(words: List<PdfPositionedWord>, lineTolerance: Float = 3f,
    columnTolerance: Float = 5f, rowGap: Float = 40f): List<List<OfficeCell>>? {
    if (words.isEmpty()) return null
    val lines = ArrayList<MutableList<PdfPositionedWord>>()
    fun centre(word: PdfPositionedWord) = (word.box.top + word.box.bottom) / 2f
    for (word in words.sortedBy(::centre)) {
        val last = lines.lastOrNull()
        if (last != null && abs(centre(word) - centre(last.first())) <= lineTolerance) last.add(word)
        else lines += arrayListOf(word)
    }
    val runs = ArrayList<List<List<OfficeCell>>>()
    var block = ArrayList<List<OfficeCell>>()
    var anchors = emptyList<Float>()
    var lastLineY = 0f
    fun flush() {
        if (block.size >= 3) runs += block
        block = ArrayList()
        anchors = emptyList()
    }
    for (line in lines) {
        val baseline = centre(line.first())
        val sorted = line.sortedBy { it.box.left }
        val cells = ArrayList<StringBuilder>()
        val starts = ArrayList<Float>()
        var edge = Float.NEGATIVE_INFINITY
        for (word in sorted) {
            if (word.box.left - edge >= 14f) {
                cells.add(StringBuilder(word.text))
                starts += word.box.left
            } else cells.last().append(' ').append(word.text)
            edge = maxOf(edge, word.box.right)
        }
        if (cells.size !in 2..OFFICE_COLUMNS || cells.any { it.length > OFFICE_CELL_CHARS }) { flush(); continue }
        if (anchors.isNotEmpty() && (anchors.size != starts.size || baseline - lastLineY > rowGap ||
                anchors.indices.any { abs(anchors[it] - starts[it]) > columnTolerance })) flush()
        if (anchors.isEmpty()) anchors = starts
        lastLineY = baseline
        block += cells.map { OfficeCell(it.toString()) }
    }
    flush()
    return runs.singleOrNull()
}

internal fun officeTablePreview(sheets: List<OfficeSheet>) = buildString {
    for (sheet in sheets.take(3)) {
        appendLine(sheet.name)
        for (row in sheet.rows.take(12)) appendLine(row.take(8).joinToString("   |   ") { it.text.take(80) })
        if (sheet.rows.size > 12) appendLine("…")
        appendLine()
    }
}.take(4096)
