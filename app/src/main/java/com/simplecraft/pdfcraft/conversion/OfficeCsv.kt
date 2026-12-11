package com.simplecraft.pdfcraft.conversion

import java.io.File
import java.io.Writer

internal const val OFFICE_ROWS = 2000
internal const val OFFICE_COLUMNS = 48
internal const val OFFICE_CELLS = 24_000
internal const val OFFICE_CELL_CHARS = 4096
internal const val OFFICE_INPUT_BYTES = 16L * 1024 * 1024
internal const val OFFICE_TEXT_CHARS = 200_000

internal data class OfficeSheet(val name: String, val rows: List<List<OfficeCell>>)
internal enum class OfficeCellType { TEXT, NUMBER, BOOLEAN }
internal data class OfficeCell(val text: String, val type: OfficeCellType = OfficeCellType.TEXT)
internal data class OfficeText(val paragraphs: List<String>, val notices: Set<String>)

internal fun readCsv(raw: String, delimiter: Char): List<List<OfficeCell>> {
    require(delimiter in ",;\t")
    val rows = ArrayList<List<OfficeCell>>()
    var row = ArrayList<OfficeCell>()
    val field = StringBuilder()
    var quoted = false
    var closed = false
    var cells = 0
    var offset = 0
    fun cell() {
        require(row.size < OFFICE_COLUMNS && ++cells <= OFFICE_CELLS) { "The table exceeds the cell budget." }
        row += OfficeCell(field.toString())
        field.setLength(0)
        closed = false
    }
    fun newline() {
        require(rows.size < OFFICE_ROWS) { "The table exceeds the row budget." }
        cell()
        rows += row
        row = ArrayList()
    }
    while (offset < raw.length) {
        val ch = raw[offset++]
        when {
            quoted && ch == '"' -> if (raw.getOrNull(offset) == '"') { field.append('"'); offset++ }
                else { quoted = false; closed = true }
            quoted -> field.append(ch)
            ch == delimiter -> cell()
            ch == '\r' || ch == '\n' -> {
                if (ch == '\r' && raw.getOrNull(offset) == '\n') offset++
                newline()
            }
            ch == '"' && field.isEmpty() && !closed -> quoted = true
            closed || ch == '"' -> throw IllegalArgumentException("The CSV has an invalid quoted field.")
            else -> field.append(ch)
        }
        require(field.length <= OFFICE_CELL_CHARS) { "A cell exceeds the text budget." }
    }
    require(!quoted) { "The CSV ends inside a quoted field." }
    if (row.isNotEmpty() || field.isNotEmpty() || closed) newline()
    require(rows.isNotEmpty() && rows.any { line -> line.any { it.text.isNotBlank() } }) { "The CSV contains no data." }
    return rows
}

internal fun writeCsv(output: File, rows: List<List<OfficeCell>>, delimiter: Char): Int {
    require(delimiter in ",;\t")
    var guarded = 0
    output.outputStream().use { stream ->
        val writer = stream.writer(Charsets.UTF_8).buffered()
        for (row in rows) {
            row.forEachIndexed { index, cell ->
                if (index > 0) writer.append(delimiter)
                val (text, protect) = csvCellValue(cell)
                if (protect) guarded++
                writer.quoted(text)
            }
            writer.write("\r\n")
        }
        writer.flush()
        stream.fd.sync()
    }
    return guarded
}

internal fun csvCellValue(cell: OfficeCell): Pair<String, Boolean> {
    val text = cell.text
    val marker = text.firstOrNull { !it.isWhitespace() && Character.getType(it) != Character.FORMAT.toInt() }
    val protect = cell.type == OfficeCellType.TEXT && (marker != null && marker in "=+-@＝＋－＠" ||
        text.firstOrNull() in listOf('\t', '\r', '\n'))
    return (if (protect) "'$text" else text) to protect
}

private fun Writer.quoted(text: String) {
    append('"')
    append(text.replace("\"", "\"\""))
    append('"')
}

/** OOXML and CSV output only consume characters valid in XML 1.0. */
internal fun officeXmlText(text: String): String {
    require(text.codePoints().allMatch { it in 0x20..0xd7ff || it in 0xe000..0xfffd || it in 0x10000..0x10ffff || it == 9 || it == 10 || it == 13 }) {
        "The document contains unsupported control characters."
    }
    return escapeHtml(text).replace("\r", "&#13;")
}
