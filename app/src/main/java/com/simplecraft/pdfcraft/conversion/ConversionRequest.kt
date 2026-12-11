package com.simplecraft.pdfcraft.conversion

import android.graphics.Color
import android.net.Uri
import com.simplecraft.pdfcraft.structural.MAX_OUTPUTS
import com.simplecraft.pdfcraft.structural.MAX_PAGES
import com.simplecraft.pdfcraft.structural.Paper
import com.simplecraft.pdfcraft.structural.PublicationFormat
import com.simplecraft.pdfcraft.structural.pageRanges
import com.simplecraft.pdfcraft.structural.validateNames
import kotlin.math.roundToInt

internal enum class ConvertSource { PDF, IMAGE, TEXT, MARKDOWN, HTML, DOCX, XLSX, PPTX, CSV }
internal enum class ConvertEngine { RASTER, PDF_TEXT, IMAGE_PDF, TEXT_PDF, EMBEDDED, OFFICE, PDF_WORD, PDF_TABLE, PDF_SLIDES }
internal enum class ConversionRoute(val label: String, val source: ConvertSource, val output: PublicationFormat,
    val engine: ConvertEngine, val editableText: Boolean = false, val lossy: Boolean = false) {
    PDF_JPEG("PDF to JPEG", ConvertSource.PDF, PublicationFormat.JPEG, ConvertEngine.RASTER, lossy = true),
    PDF_PNG("PDF to PNG", ConvertSource.PDF, PublicationFormat.PNG, ConvertEngine.RASTER),
    PDF_WEBP("PDF to WebP", ConvertSource.PDF, PublicationFormat.WEBP, ConvertEngine.RASTER, lossy = true),
    PDF_TXT("PDF to text", ConvertSource.PDF, PublicationFormat.TEXT, ConvertEngine.PDF_TEXT, true),
    PDF_MD("PDF to Markdown", ConvertSource.PDF, PublicationFormat.MARKDOWN, ConvertEngine.PDF_TEXT, true),
    PDF_HTML("PDF to HTML", ConvertSource.PDF, PublicationFormat.HTML, ConvertEngine.PDF_TEXT, true),
    EMBEDDED("Extract embedded JPEGs", ConvertSource.PDF, PublicationFormat.JPEG, ConvertEngine.EMBEDDED),
    EMBEDDED_PNG("Embedded images to PNG", ConvertSource.PDF, PublicationFormat.PNG, ConvertEngine.EMBEDDED),
    EMBEDDED_WEBP("Embedded images to WebP", ConvertSource.PDF, PublicationFormat.WEBP, ConvertEngine.EMBEDDED, lossy = true),
    IMAGES("Images to PDF", ConvertSource.IMAGE, PublicationFormat.PDF, ConvertEngine.IMAGE_PDF),
    TXT("Text to PDF", ConvertSource.TEXT, PublicationFormat.PDF, ConvertEngine.TEXT_PDF, true),
    MARKDOWN("Markdown to PDF", ConvertSource.MARKDOWN, PublicationFormat.PDF, ConvertEngine.TEXT_PDF, true),
    HTML("HTML to PDF", ConvertSource.HTML, PublicationFormat.PDF, ConvertEngine.TEXT_PDF, true),
    WORD_PDF("DOCX to PDF · Basic layout", ConvertSource.DOCX, PublicationFormat.PDF, ConvertEngine.OFFICE, true),
    SHEET_PDF("XLSX to PDF · Cell grid", ConvertSource.XLSX, PublicationFormat.PDF, ConvertEngine.OFFICE, true),
    SLIDES_PDF("PPTX to PDF · Text handout", ConvertSource.PPTX, PublicationFormat.PDF, ConvertEngine.OFFICE, true),
    CSV_PDF("CSV to PDF", ConvertSource.CSV, PublicationFormat.PDF, ConvertEngine.OFFICE, true),
    CSV_SHEET("CSV to XLSX", ConvertSource.CSV, PublicationFormat.XLSX, ConvertEngine.OFFICE, true),
    SHEET_CSV("XLSX to CSV", ConvertSource.XLSX, PublicationFormat.CSV, ConvertEngine.OFFICE, true),
    PDF_WORD("PDF to DOCX · Editable text", ConvertSource.PDF, PublicationFormat.DOCX, ConvertEngine.PDF_WORD, true),
    PDF_SHEET("PDF tables to XLSX", ConvertSource.PDF, PublicationFormat.XLSX, ConvertEngine.PDF_TABLE, true),
    PDF_CSV("PDF tables to CSV", ConvertSource.PDF, PublicationFormat.CSV, ConvertEngine.PDF_TABLE, true),
    PDF_SLIDES("PDF to PPTX · Visual slides", ConvertSource.PDF, PublicationFormat.PPTX, ConvertEngine.PDF_SLIDES, lossy = true);

    fun unavailable(textAccess: Boolean): String? = if (!textAccess && engine in setOf(ConvertEngine.PDF_TEXT, ConvertEngine.PDF_WORD, ConvertEngine.PDF_TABLE))
        "This device's PDF renderer does not provide text extraction." else null

    val fidelityLabel: String? get() = when (this) {
        WORD_PDF -> "Flows supported paragraphs and simple table text. Word pagination and advanced layout can differ."
        SHEET_PDF, SHEET_CSV -> "Exports stored cell values. Formula cells use cached results where present."
        SLIDES_PDF -> "Searchable slide text handout. Original slide graphics and placement are omitted."
        CSV_SHEET -> "Editable cells preserve CSV values as literal text."
        PDF_WORD -> "Editable paragraphs in renderer order. Original layout, images and complex tables are omitted."
        PDF_SHEET, PDF_CSV -> "Extracts clearly aligned text tables. Check the exported rows before using them."
        PDF_SLIDES -> "One page image per slide at the selected DPI. Page contents remain visual."
        else -> null
    }
}

internal enum class CsvDelimiter(val label: String, val char: Char) { COMMA("Comma", ','), SEMICOLON("Semicolon", ';'), TAB("Tab", '\t') }

internal enum class SelectionMode(val label: String) { ALL("All pages"), RANGE("Pages and ranges"), ODD("Odd pages"), EVEN("Even pages") }
internal data class ConversionInput(val uri: Uri, val name: String, val turns: Int = 0)
internal enum class ConvertPaper(val label: String, val paper: Paper?) {
    AUTO("Automatic", null), A5("A5", Paper(420, 595)), A4("A4", Paper(595, 842)), A3("A3", Paper(842, 1191)),
    LETTER("Letter", Paper(612, 792)), LEGAL("Legal", Paper(612, 1008)), CUSTOM("Custom", null)
}
internal enum class ConvertOrientation { AUTO, PORTRAIT, LANDSCAPE }
internal enum class ImageGrouping(val label: String) { COMBINED("Combined PDF"), SEPARATE("Separate PDFs"), CONTACT("Contact sheet") }

internal data class ConversionRequest(val route: ConversionRoute, val pageMode: SelectionMode = SelectionMode.ALL,
    val ranges: String = "", val dpi: Int = 150, val quality: Int = 88, val background: Int = Color.WHITE,
    val gray: Boolean = false, val lossless: Boolean = false, val prefix: String = "", val padding: Int = 3,
    val originalNumber: Boolean = true, val separators: Boolean = true, val grouping: ImageGrouping = ImageGrouping.COMBINED,
    val paper: ConvertPaper = ConvertPaper.AUTO, val custom: Paper = Paper(595, 842),
    val orientation: ConvertOrientation = ConvertOrientation.AUTO, val margin: Int = 24, val fill: Boolean = false,
    val edge: Int = 2500, val columns: Int = 2, val rows: Int = 2, val captions: Boolean = false,
    val fontSize: Int = 12, val lineSpace: Int = 3, val font: String = "sans-serif", val centred: Boolean = false,
    val pageNumbers: Boolean = true, val uniqueImages: Boolean = true, val minImageEdge: Int = 1,
    val delimiter: CsvDelimiter = CsvDelimiter.COMMA, val officeSheet: Int = 1, val officeGrid: Boolean = true,
    val officeHeaders: Boolean = false) {

    fun validate() {
        require(dpi in 72..600 && quality in 1..100 && padding in 1..6 && margin in 0..100)
        require(edge in 128..4000 && columns in 1..4 && rows in 1..4 && minImageEdge in 1..4096)
        require(fontSize in 8..40 && lineSpace in 0..20 && font in setOf("sans-serif", "serif", "monospace"))
        require(officeSheet in 1..16)
        require(Color.alpha(background) == 255 && (paper != ConvertPaper.CUSTOM || custom.valid()))
        if (prefix.isNotBlank()) validateNames(listOf(prefix + route.output.extension), route.output)
    }

    fun pages(count: Int, outputPerPage: Boolean): List<Int> {
        require(count in 1..MAX_PAGES)
        val selected = when (pageMode) {
            SelectionMode.ALL -> (0 until count).asSequence()
            SelectionMode.ODD -> (0 until count step 2).asSequence()
            SelectionMode.EVEN -> (1 until count step 2).asSequence()
            SelectionMode.RANGE -> pageRanges(ranges, count).asSequence().flatMap { it.asSequence() }
        }
        val limit = if (outputPerPage) MAX_OUTPUTS else 256
        return selected.take(limit + 1).toList().also {
            require(it.size in 1..limit) { "Select between 1 and $limit pages for this route." }
        }
    }

    fun name(source: String, index: Int? = null): String {
        val stem = prefix.ifBlank { source.substringBeforeLast('.').map { if (it.isLetterOrDigit() || it in " _-") it else '_' }
            .joinToString("").trim().take(56).ifBlank { "Document" } }
        return stem + (index?.let { "_page_${it.toString().padStart(padding, '0')}" } ?: "_converted") + route.output.extension
    }

    fun dimensions(width: Int, height: Int): Paper {
        val paperPoints = when (paper) {
            ConvertPaper.AUTO -> Paper(width.coerceIn(72, 2000), height.coerceIn(72, 2000))
            ConvertPaper.CUSTOM -> custom
            else -> checkNotNull(paper.paper)
        }
        val landscape = when (orientation) {
            ConvertOrientation.AUTO -> if (paper == ConvertPaper.AUTO) paperPoints.width > paperPoints.height else width > height
            ConvertOrientation.PORTRAIT -> false
            ConvertOrientation.LANDSCAPE -> true
        }
        return if (landscape == (paperPoints.width > paperPoints.height)) paperPoints else Paper(paperPoints.height, paperPoints.width)
    }
}

internal fun rasterSize(widthPoints: Int, heightPoints: Int, dpi: Int, lowRam: Boolean): Pair<Int, Int> {
    require(widthPoints > 0 && heightPoints > 0 && dpi in 72..600)
    val width = (widthPoints * (dpi / 72.0)).roundToInt()
    val height = (heightPoints * (dpi / 72.0)).roundToInt()
    require(width in 1..12_000 && height in 1..12_000 && width.toLong() * height <= if (lowRam) 4_000_000 else 12_000_000) {
        "This page exceeds the raster memory budget at the selected DPI. Choose a lower DPI."
    }
    return width to height
}
