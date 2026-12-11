package com.simplecraft.pdfcraft.conversion

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal suspend fun writeEditableWord(output: File, paragraphs: List<String>) {
    require(paragraphs.size in 1..5000 && paragraphs.sumOf(String::length) <= OFFICE_TEXT_CHARS)
    val document = buildString {
        append("""<w:document xmlns:w="$WORD_NS"><w:body>""")
        for (line in paragraphs) {
            currentCoroutineContext().ensureActive()
            append("<w:p><w:r>")
            val pieces = line.split('\t')
            pieces.forEachIndexed { index, piece ->
                if (index > 0) append("<w:tab/>")
                piece.split('\n').forEachIndexed { lineIndex, text ->
                    if (lineIndex > 0) append("<w:br/>")
                    append("""<w:t xml:space="preserve">${officeXmlText(text)}</w:t>""")
                }
            }
            append("</w:r></w:p>")
        }
        append("""<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134" w:header="567" w:footer="567" w:gutter="0"/></w:sectPr></w:body></w:document>""")
    }
    writeOfficeZip(output, OfficeFormat.DOCX) { xml(OfficeFormat.DOCX.main, document) }
    val parsed = readWord(OfficePackage.read(output, OfficeFormat.DOCX))
    check(parsed.paragraphs == paragraphs) { "The Word output did not preserve the expected paragraphs." }
}

internal suspend fun writeEditableWorkbook(output: File, sheets: List<OfficeSheet>) {
    require(sheets.size in 1..16 && sheets.sumOf { s -> s.rows.sumOf(List<OfficeCell>::size) } <= OFFICE_CELLS)
    require(sheets.map { it.name.lowercase(java.util.Locale.ROOT) }.distinct().size == sheets.size)
    val workbook = buildString {
        append("""<workbook xmlns="$SHEET_NS" xmlns:r="$OFFICE_REL_NS"><sheets>""")
        sheets.forEachIndexed { index, sheet ->
            require(sheet.name.length in 1..31 && sheet.name.none { it in "[]:*?/\\" })
            val number = index + 1
            append("""<sheet name="${officeXmlText(sheet.name)}" sheetId="$number" r:id="rId$number"/>""")
        }
        append("</sheets></workbook>")
    }
    val worksheetType = "application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"
    val overrides = sheets.indices.associate { "xl/worksheets/sheet${it + 1}.xml" to worksheetType }
    writeOfficeZip(output, OfficeFormat.XLSX, overrides) {
        xml(OfficeFormat.XLSX.main, workbook)
        relations("xl/_rels/workbook.xml.rels", sheets.indices.map { index ->
            OfficePart("$OFFICE_REL_NS/worksheet", "worksheets/sheet${index + 1}.xml")
        })
        for ((index, sheet) in sheets.withIndex()) {
            val data = buildString {
                append("""<worksheet xmlns="$SHEET_NS"><sheetData>""")
                for ((rowIndex, row) in sheet.rows.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    require(row.size <= OFFICE_COLUMNS && rowIndex < OFFICE_ROWS)
                    val number = rowIndex + 1
                    append("""<row r="$number">""")
                    for ((column, cell) in row.withIndex()) {
                        require(cell.text.length <= OFFICE_CELL_CHARS)
                        val address = columnName(column) + number.toString()
                        when (cell.type) {
                            OfficeCellType.TEXT -> append("""<c r="$address" t="inlineStr"><is><t xml:space="preserve">${officeXmlText(cell.text)}</t></is></c>""")
                            OfficeCellType.NUMBER -> {
                                require(cell.text.length <= 80 && cell.text.toBigDecimalOrNull() != null)
                                append("""<c r="$address"><v>${cell.text}</v></c>""")
                            }
                            OfficeCellType.BOOLEAN -> {
                                require(cell.text in setOf("TRUE", "FALSE"))
                                append("""<c r="$address" t="b"><v>${if (cell.text == "TRUE") 1 else 0}</v></c>""")
                            }
                        }
                    }
                    append("</row>")
                }
                append("</sheetData></worksheet>")
            }
            xml("xl/worksheets/sheet${index + 1}.xml", data)
        }
    }
    check(readWorkbook(OfficePackage.read(output, OfficeFormat.XLSX)).sheets == sheets) { "The generated workbook did not preserve the expected cells." }
}

private fun columnName(index: Int): String {
    require(index in 0 until OFFICE_COLUMNS)
    return if (index < 26) ('A' + index).toString() else "A${'A' + (index - 26)}"
}

internal class OfficeZip(private val zip: ZipOutputStream) {
    fun xml(path: String, content: String) = entry(path, (XML_DECL + content).toByteArray(Charsets.UTF_8))

    fun relations(path: String, links: List<OfficePart>) = xml(path, buildString {
        append("""<Relationships xmlns="$PACKAGE_REL_NS">""")
        links.forEachIndexed { index, link ->
            append("""<Relationship Id="rId${index + 1}" Type="${officeXmlText(link.type)}" Target="${officeXmlText(link.target)}"/>""")
        }
        append("</Relationships>")
    })

    fun entry(path: String, bytes: ByteArray) {
        require(bytes.size <= 4 * 1024 * 1024)
        zip.putNextEntry(ZipEntry(path))
        zip.write(bytes)
        zip.closeEntry()
    }
}

internal suspend fun writeOfficeZip(output: File, format: OfficeFormat, overrides: Map<String, String> = emptyMap(),
    defaultExtensions: Map<String, String> = emptyMap(), block: suspend OfficeZip.() -> Unit) {
    output.outputStream().use { file ->
        ZipOutputStream(file.buffered()).use { zipped ->
            val archive = OfficeZip(zipped)
            // These package names and content types are fixed feature constants.
            archive.xml("[Content_Types].xml", buildString {
                append("""<Types xmlns="$CONTENT_NS"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>""")
                for ((extension, type) in defaultExtensions) append("""<Default Extension="$extension" ContentType="$type"/>""")
                for ((name, type) in (mapOf(format.main to format.contentType) + overrides))
                    append("""<Override PartName="/$name" ContentType="$type"/>""")
                append("</Types>")
            })
            archive.relations("_rels/.rels", listOf(OfficePart("$OFFICE_REL_NS/officeDocument", format.main)))
            archive.block()
            zipped.finish()
            zipped.flush()
            file.fd.sync()
        }
    }
}
