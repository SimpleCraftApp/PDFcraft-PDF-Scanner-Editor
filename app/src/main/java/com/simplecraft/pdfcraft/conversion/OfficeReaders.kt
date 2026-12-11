package com.simplecraft.pdfcraft.conversion

internal fun readWord(pkg: OfficePackage): OfficeText {
    val root = pkg.xml(pkg.main)
    require(root.name == "document" && root.ns == WORD_NS) { "The selected Word document uses unqualified markup." }
    val body = requireNotNull(root.entry("body"))
    val notices = pkg.notices.toMutableSet()
    val output = ArrayList<String>()
    var characters = 0
    fun add(text: String) {
        characters += text.length + 1
        require(characters <= OFFICE_TEXT_CHARS && output.size < 5000) { "The Word text exceeds the layout budget." }
        output += text
    }
    for (block in body.children) {
        if (block.ns != WORD_NS) { notices += "Some Word content was skipped."; continue }
        when (block.name) {
            "p" -> add(wordParagraph(block, notices))
            "tbl" -> {
                notices += "Word tables were converted to text rows."
                for (row in block.entries("tr")) {
                    val cells = row.entries("tc")
                    require(cells.size in 1..OFFICE_COLUMNS) { "A Word table is wider than the supported limit." }
                    add(cells.joinToString("  |  ") { cell ->
                        if (cell.entry("tbl") != null) notices += "Nested tables were skipped."
                        cell.entries("p").joinToString(" / ") { wordParagraph(it, notices) }
                    })
                }
            }
            "sectPr" -> Unit
            else -> notices += "Some Word content was skipped."
        }
    }
    if (pkg.names.any { it.startsWith("word/media/") || it.startsWith("word/header") || it.startsWith("word/footer") || it == "word/footnotes.xml" })
        notices += "Word images, headers, footers and notes are outside the basic layout."
    require(output.any(String::isNotBlank)) { "No supported Word content was found." }
    return OfficeText(output, notices)
}

private fun wordParagraph(paragraph: OfficeXml, notices: MutableSet<String>): String = buildString {
    val property = paragraph.entry("pPr")
    if (property?.entry("numPr") != null) {
        append("• ")
        notices += "Word list numbering was simplified."
    }
    fun visit(node: OfficeXml) {
        if (node.ns != WORD_NS) return
        when (node.name) {
            "t" -> append(node.text)
            "tab" -> append('\t')
            "br", "cr" -> append('\n')
            "p", "r", "hyperlink", "smartTag", "ins" -> node.children.forEach(::visit)
            "pPr", "rPr", "bookmarkStart", "bookmarkEnd", "proofErr", "del", "instrText" -> Unit
            else -> notices += "Some embedded Word elements were skipped."
        }
        require(length <= OFFICE_TEXT_CHARS) { "A Word paragraph exceeds the text budget." }
    }
    visit(paragraph)
}.also(::officeXmlText)

internal data class OfficeWorkbook(val sheets: List<OfficeSheet>, val notices: Set<String>)

internal fun readWorkbook(pkg: OfficePackage): OfficeWorkbook {
    val root = pkg.xml(pkg.main)
    require(root.name == "workbook" && root.ns == SHEET_NS) { "The workbook uses unqualified markup." }
    val links = pkg.relations(pkg.main)
    val strings = links.values.singleOrNull { it.type == "$OFFICE_REL_NS/sharedStrings" }?.let { relation ->
        val content = pkg.xml(relation.target)
        require(content.name == "sst" && content.ns == SHEET_NS)
        content.entries("si").map { sheetText(it) }
    }.orEmpty()
    val notices = pkg.notices.toMutableSet()
    val list = requireNotNull(root.entry("sheets")).entries("sheet")
    require(list.size in 1..16) { "Up to 16 worksheets are supported per file." }
    var cells = 0
    var characters = 0
    val sheets = list.mapNotNull { sheet ->
        if (sheet.attr("state") in setOf("hidden", "veryHidden")) {
            notices += "Hidden worksheets were skipped."
            return@mapNotNull null
        }
        val name = requireNotNull(sheet.attr("name")).also { require(it.length in 1..31) }
        val link = links[sheet.attr("id", OFFICE_REL_NS)] ?: throw IllegalArgumentException("A worksheet relationship is missing.")
        require(link.type == "$OFFICE_REL_NS/worksheet") { "Chart and macro sheets are unsupported." }
        val xml = pkg.xml(link.target)
        require(xml.name == "worksheet" && xml.ns == SHEET_NS)
        if (xml.entry("mergeCells") != null) notices += "Merged cells were retained only at their stored anchor."
        if (xml.entry("drawing") != null || xml.entry("legacyDrawing") != null) notices += "Worksheet drawings and charts were skipped."
        val output = ArrayList<List<OfficeCell>>()
        for (row in requireNotNull(xml.entry("sheetData")).entries("row")) {
            val rowNumber = row.attr("r")?.let { requireNotNull(it.toIntOrNull()) } ?: (output.size + 1)
            require(rowNumber in output.size + 1..OFFICE_ROWS) { "A worksheet row is outside the supported range." }
            while (output.size + 1 < rowNumber) output.add(emptyList())
            val values = ArrayList<OfficeCell>()
            for (cell in row.entries("c")) {
                val column = cell.attr("r")?.let { cellColumn(it, rowNumber) } ?: values.size
                require(column in values.size until OFFICE_COLUMNS) { "A worksheet column is outside the supported range." }
                while (values.size < column) values.add(OfficeCell(""))
                val value = cell.entry("v")?.text
                if (cell.entry("f") != null) {
                    notices += if (value.isNullOrEmpty()) "Formulas without cached values were left blank."
                        else "Formula cells use cached values. Formulas were not executed."
                }
                if (cell.attr("s") != null) notices += "Workbook styles and formatted date or currency displays were omitted."
                val decoded = when (val kind = cell.attr("t")) {
                    "s" -> OfficeCell(strings.getOrNull(value?.toIntOrNull() ?: -1)
                        ?: throw IllegalArgumentException("A worksheet shared-string index is invalid."))
                    "inlineStr" -> OfficeCell(cell.entry("is")?.let(::sheetText).orEmpty())
                    "str", "e", "d" -> OfficeCell(value.orEmpty())
                    "b" -> if (value == null) OfficeCell("") else OfficeCell(when (value) {
                        "1" -> "TRUE"
                        "0" -> "FALSE"
                        else -> throw IllegalArgumentException("A worksheet Boolean is invalid.")
                    }, OfficeCellType.BOOLEAN)
                    null, "n" -> if (value.isNullOrEmpty()) OfficeCell("") else {
                        require(value.length <= 80 && value.toBigDecimalOrNull() != null) { "A worksheet number is invalid." }
                        OfficeCell(value, OfficeCellType.NUMBER)
                    }
                    else -> throw IllegalArgumentException("A worksheet cell type is unsupported: $kind")
                }
                characters += decoded.text.length
                require(decoded.text.length <= OFFICE_CELL_CHARS && characters <= OFFICE_TEXT_CHARS) { "The workbook exceeds the text budget." }
                values.add(decoded)
            }
            cells += values.size
            require(cells <= OFFICE_CELLS) { "The workbook exceeds the cell budget." }
            output += values
        }
        OfficeSheet(name, output)
    }
    require(sheets.any { sheet -> sheet.rows.any { row -> row.any { it.text.isNotBlank() } } }) { "The visible worksheets have no supported cell values." }
    return OfficeWorkbook(sheets, notices)
}

private fun sheetText(xml: OfficeXml): String = buildString {
    for (child in xml.children) if (child.ns == SHEET_NS) {
        if (child.name == "t") append(child.text)
        else if (child.name == "r") append(child.entry("t")?.text.orEmpty())
        require(length <= OFFICE_CELL_CHARS) { "A shared worksheet string exceeds the limit." }
    }
}.also(::officeXmlText)

private fun cellColumn(reference: String, row: Int): Int {
    val prefix = reference.takeWhile { it in 'A'..'Z' }
    require(prefix.length in 1..2 && reference.substring(prefix.length).toIntOrNull() == row) { "A worksheet cell address is invalid." }
    return prefix.fold(0) { number, char -> number * 26 + (char - 'A') + 1 } - 1
}

internal fun readPresentation(pkg: OfficePackage): OfficeText {
    val root = pkg.xml(pkg.main)
    require(root.name == "presentation" && root.ns == SLIDE_NS) { "The presentation uses unqualified markup." }
    val links = pkg.relations(pkg.main)
    val slides = requireNotNull(root.entry("sldIdLst")).entries("sldId")
    require(slides.size in 1..32) { "The presentation exceeds 32 slides." }
    val paragraphs = ArrayList<String>()
    var allText = 0
    val notices = pkg.notices.toMutableSet()
    for ((index, slide) in slides.withIndex()) {
        val relation = links[slide.attr("id", OFFICE_REL_NS)] ?: throw IllegalArgumentException("A slide relationship is missing.")
        require(relation.type == "$OFFICE_REL_NS/slide")
        val part = pkg.xml(relation.target)
        require(part.ns == SLIDE_NS && part.name == "sld")
        paragraphs += "Slide ${index + 1}"
        val content = requireNotNull(part.entry("cSld")?.entry("spTree"))
        val textBlocks = content.descendants("txBody", SLIDE_NS)
        for (textBlock in textBlocks) for (line in textBlock.entries("p", DRAW_NS)) {
            val text = buildString {
                for (node in line.children) when (node.name) {
                    "r", "fld" -> append(node.entry("t", DRAW_NS)?.text.orEmpty())
                    "br" -> append('\n')
                }
            }.also(::officeXmlText)
            allText += text.length + 1
            require(allText <= OFFICE_TEXT_CHARS && paragraphs.size < 5000) { "Slide text exceeds the layout budget." }
            if (text.isNotBlank()) paragraphs += text
        }
        paragraphs += ""
    }
    require(allText > 0) { "No supported slide text was found." }
    notices += "The PDF is a slide text handout. Graphics, slide geometry, notes and animations were skipped."
    return OfficeText(paragraphs, notices)
}
