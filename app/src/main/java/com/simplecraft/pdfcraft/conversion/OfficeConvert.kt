package com.simplecraft.pdfcraft.conversion

import com.simplecraft.pdfcraft.reader.MAX_PAGE_TEXT
import com.simplecraft.pdfcraft.reader.PdfTextAccess
import com.simplecraft.pdfcraft.structural.Paper
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

internal data class OfficeConverted(val pages: List<Paper>? = null, val preview: String? = null, val note: String? = null)

internal suspend fun inspectOfficeContent(source: File, request: ConversionRequest): String {
    val size = "${source.length()} bytes"
    return when (request.route.source) {
        ConvertSource.DOCX -> {
            val pkg = OfficePackage.read(source, OfficeFormat.DOCX)
            val content = readWord(pkg)
            val sections = pkg.xml(pkg.main).descendants("sectPr", WORD_NS).count().coerceAtLeast(1)
            "DOCX · $size · ${content.paragraphs.size} supported text blocks · $sections sections. ${content.notices.joinToString(" ")}"
        }
        ConvertSource.XLSX -> {
            val workbook = readWorkbook(OfficePackage.read(source, OfficeFormat.XLSX))
            val rows = workbook.sheets.sumOf { it.rows.size }
            "XLSX · $size · ${workbook.sheets.size} visible worksheets · $rows stored rows. ${workbook.notices.joinToString(" ")}"
        }
        ConvertSource.PPTX -> {
            val pkg = OfficePackage.read(source, OfficeFormat.PPTX)
            val slides = pkg.xml(pkg.main).entry("sldIdLst")?.entries("sldId").orEmpty().size
            val content = readPresentation(pkg)
            "PPTX · $size · $slides slides. ${content.notices.joinToString(" ")}"
        }
        ConvertSource.CSV -> {
            require(source.length() in 1..MAX_CONVERSION_TEXT) { "CSV input can be up to 1 MiB." }
            val csv = decodeConversionText(source.readBytes())
            require(csv.length <= OFFICE_TEXT_CHARS) { "The CSV exceeds the text budget." }
            val rows = readCsv(csv, request.delimiter.char)
            "CSV · $size · ${rows.size} rows · ${rows.maxOf { it.size }} columns."
        }
        else -> error("An Office input is required")
    }.trim()
}

internal suspend fun convertOffice(source: File, output: File, request: ConversionRequest): OfficeConverted {
    val notices = linkedSetOf<String>()
    val pages: List<Paper>?
    var preview: String? = null
    if (request.route.source == ConvertSource.DOCX || request.route.source == ConvertSource.PPTX) {
        val c = if (request.route.source == ConvertSource.DOCX) readWord(OfficePackage.read(source, OfficeFormat.DOCX))
            else readPresentation(OfficePackage.read(source, OfficeFormat.PPTX))
        notices += c.notices
        if (request.route.source == ConvertSource.DOCX)
            notices += "Basic flowing text. Original Word page breaks and formatting may differ."
        pages = writeLaidOutPdf(c.paragraphs.joinToString("\n"), output, request)
    } else {
        val sheets = if (request.route.source == ConvertSource.CSV) {
            require(source.length() in 1..MAX_CONVERSION_TEXT) { "CSV input can be up to 1 MiB." }
            val csv = decodeConversionText(source.readBytes())
            require(csv.length <= OFFICE_TEXT_CHARS) { "The CSV exceeds the text budget." }
            listOf(OfficeSheet("CSV", readCsv(csv, request.delimiter.char)))
        } else {
            val workbook = readWorkbook(OfficePackage.read(source, OfficeFormat.XLSX))
            notices += workbook.notices
            workbook.sheets
        }
        pages = when (request.route) {
            ConversionRoute.CSV_SHEET -> {
                writeEditableWorkbook(output, sheets)
                preview = officeTablePreview(sheets)
                notices += "CSV values were written to editable cells as literal text."
                null
            }
            ConversionRoute.SHEET_CSV -> {
                val sheet = sheets.getOrNull(request.officeSheet - 1) ?: throw IllegalArgumentException("The selected visible sheet number does not exist.")
                require(sheet.rows.any { row -> row.any { it.text.isNotBlank() } }) { "The selected worksheet has no cell values." }
                val guarded = publishCsv(output, sheet.rows, request.delimiter.char)
                notices += "Visible sheet ${request.officeSheet} · ${sheet.name}."
                if (guarded != 0) notices += "$guarded formula-like cells were prefixed with an apostrophe for safety."
                preview = officeTablePreview(listOf(sheet))
                null
            }
            ConversionRoute.CSV_PDF, ConversionRoute.SHEET_PDF -> writeOfficeGridPdf(output, sheets, request)
            else -> error("Unexpected Office input route")
        }
    }
    return OfficeConverted(pages, preview, notices.joinToString(" ").ifBlank { null })
}

internal fun publishCsv(file: File, rows: List<List<OfficeCell>>, delimiter: Char): Int {
    val safeRows = rows.map { row -> row.ifEmpty { listOf(OfficeCell("")) } }
    val guarded = writeCsv(file, safeRows, delimiter)
    require(file.length() in 1..MAX_CONVERSION_TEXT) { "The generated CSV exceeds 1 MiB." }
    val decoded = readCsv(decodeConversionText(file.readBytes()), delimiter)
    check(decoded.size == safeRows.size && decoded.zip(safeRows).all { (written, original) ->
        written.size == original.size && written.zip(original).all { (a, b) -> csvCellValue(b).first == a.text }
    }) { "The CSV output did not round-trip as expected." }
    return guarded
}

internal suspend fun collectPageText(access: PdfTextAccess, page: Int): String = buildString {
    var offset = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        val chunk = access.textChunk(page, offset)
        require(!chunk.partial && length + chunk.text.length <= MAX_PAGE_TEXT) { "The renderer returned incomplete text." }
        append(chunk.text)
        val next = chunk.next ?: break
        check(next > offset && next <= MAX_PAGE_TEXT)
        offset = next
    }
}

internal suspend fun reconstructOffice(access: PdfTextAccess, pages: List<Int>, output: File, request: ConversionRequest,
    progress: (String) -> Unit): OfficeConverted {
    if (request.route == ConversionRoute.PDF_WORD) {
        var chars = 0
        val result = ArrayList<String>()
        for ((index, page) in pages.withIndex()) {
            progress("Reading text on page ${index + 1} of ${pages.size}")
            val text = collectPageText(access, page)
            chars += text.length
            require(chars <= OFFICE_TEXT_CHARS) { "The PDF text exceeds the reconstruction budget." }
            if (index > 0 && request.separators) result += ""
            result += text.replace("\r\n", "\n").replace('\r', '\n').replace('\u000c', '\n').split('\n')
        }
        require(result.any(String::isNotBlank)) { "No selectable text was found. Image-only pages require OCR." }
        progress("Writing editable Word paragraphs")
        writeEditableWord(output, result)
        return OfficeConverted(preview = result.joinToString("\n").take(4096),
            note = "Editable text in renderer order. Page geometry, typography and diagrams are omitted.")
    }
    val tables = readTableCandidates(access, pages, progress)
    return writeReviewedTables(output, tables, pages.size, request)
}

internal suspend fun readTableCandidates(access: PdfTextAccess, pages: List<Int>, progress: (String) -> Unit): List<OfficeSheet> {
    require(pages.size <= 16) { "Choose up to 16 pages for table extraction." }
    val tables = ArrayList<OfficeSheet>()
    for ((index, page) in pages.withIndex()) {
        progress("Checking aligned rows on page ${index + 1} of ${pages.size}")
        extractAlignedTable(access.positionedWords(page))?.let { tables += OfficeSheet("Page ${page + 1}", it) }
    }
    require(tables.isNotEmpty()) { "No unambiguous text table with consistent rows and columns was found." }
    return tables
}

internal suspend fun writeReviewedTables(output: File, tables: List<OfficeSheet>, selectedPages: Int,
    request: ConversionRequest): OfficeConverted {
    require(tables.isNotEmpty() && tables.size <= selectedPages && tables.all { sheet ->
        sheet.rows.isNotEmpty() && sheet.rows.any { row -> row.any { it.text.isNotBlank() } }
    }) { "Select at least one table with cell values." }
    if (request.route == ConversionRoute.PDF_CSV) {
        require(tables.size == 1) { "CSV contains one table. Select the page that contains the table." }
        val guarded = publishCsv(output, tables.single().rows, request.delimiter.char)
        val notice = if (guarded > 0) " $guarded formula-like cells were prefixed with an apostrophe." else ""
        return OfficeConverted(preview = officeTablePreview(tables), note = "One aligned text table. Review the extracted rows.$notice")
    }
    writeEditableWorkbook(output, tables)
    return OfficeConverted(preview = officeTablePreview(tables), note = "${tables.size} table sheets from $selectedPages selected pages. Review the extracted rows.")
}
