package com.simplecraft.pdfcraft.ui.shell

import androidx.annotation.DrawableRes
import com.simplecraft.pdfcraft.R
import com.simplecraft.pdfcraft.BuildConfig
import com.simplecraft.pdfcraft.structural.Manipulation
import com.simplecraft.pdfcraft.conversion.ConversionRoute
import com.simplecraft.pdfcraft.structural.EditEntry

internal enum class ToolCategory(val label: String, @get:DrawableRes val icon: Int) {
    CREATE("Create and scan", R.drawable.ic_shell_add),
    EDIT("Edit and organise", R.drawable.ic_shell_edit),
    CONVERT("Convert and optimise", R.drawable.ic_shell_convert),
    REVIEW("Review and sign", R.drawable.ic_shell_sign),
    SECURITY("Security", R.drawable.ic_shell_lock),
    PROFESSIONAL("Professional utilities", R.drawable.ic_shell_tools),
}

internal enum class ToolCapability { PLANNED, SELECT_PDF, MANIPULATE, SCAN, CONVERT, REVIEW, OCR, CONTENT, SECURITY }

@DrawableRes
private fun toolIcon(id: String, category: ToolCategory): Int = when (id) {
    "inspect" -> R.drawable.ic_herb_inspect
    "vault" -> R.drawable.ic_herb_vault
    "redact" -> R.drawable.ic_herb_redact
    "sanitise" -> R.drawable.ic_herb_sanitise
    "change" -> R.drawable.ic_herb_change
    "remove-password" -> R.drawable.ic_herb_unlock
    "protect" -> R.drawable.ic_herb_protect
    "merge" -> R.drawable.ic_herb_merge
    "split" -> R.drawable.ic_herb_split
    "rotate" -> R.drawable.ic_herb_rotate
    "crop" -> R.drawable.ic_herb_crop
    "compress" -> R.drawable.ic_herb_compress
    "ocr", "searchable" -> R.drawable.ic_herb_ocr
    "duplicate-pages" -> R.drawable.ic_herb_duplicate
    "delete-pages" -> R.drawable.ic_herb_delete
    "image-to-pdf", "pdf-to-images", "extract-images" -> R.drawable.ic_herb_images
    "text-to-pdf", "extract-text", "fill" -> R.drawable.ic_herb_text
    "organise", "reorder" -> R.drawable.ic_shell_grid
    "annotate", "highlight" -> R.drawable.ic_shell_edit
    else -> category.icon
}

internal data class PdfTool(
    val id: String,
    val label: String,
    val category: ToolCategory,
    val capability: ToolCapability = ToolCapability.PLANNED,
    @get:DrawableRes val icon: Int = toolIcon(id, category),
    val requiresQualification: Boolean = false,
)

internal val PdfTool.rememberUsage: Boolean
    get() = category != ToolCategory.SECURITY && capability != ToolCapability.PLANNED

internal object ToolRegistry {
    fun editing(id: String): EditEntry? = if (!BuildConfig.STRUCTURAL_TOOLS) null else when (id) {
        "annotate", "highlight" -> EditEntry.ANNOTATE
        "fill" -> EditEntry.FORMS
        "sign" -> EditEntry.SIGN
        "digital-signatures" -> EditEntry.INSPECT
        else -> null
    }

    private fun review(id: String, label: String, category: ToolCategory = ToolCategory.REVIEW) =
        PdfTool(id, label, category, if (editing(id) == null) ToolCapability.PLANNED else ToolCapability.REVIEW,
            requiresQualification = true)

    private fun ocr(id: String, label: String) = PdfTool(id, label, ToolCategory.PROFESSIONAL,
        if (BuildConfig.OCR_TOOLS) ToolCapability.OCR else ToolCapability.PLANNED, requiresQualification = true)

    fun conversion(id: String): ConversionRoute? = if (!BuildConfig.STRUCTURAL_TOOLS) null else when (id) {
        "image-to-pdf" -> ConversionRoute.IMAGES
        "pdf-to-images" -> ConversionRoute.PDF_PNG
        "extract-text" -> ConversionRoute.PDF_TXT
        "extract-images" -> ConversionRoute.EMBEDDED
        "text-to-pdf" -> ConversionRoute.TXT
        "office" -> ConversionRoute.WORD_PDF
        "pdf-to-office" -> ConversionRoute.PDF_WORD
        else -> null
    }

    private fun convert(id: String, label: String, category: ToolCategory) = PdfTool(id, label, category,
        if (conversion(id) != null) ToolCapability.CONVERT else ToolCapability.PLANNED, requiresQualification = true)
    fun manipulation(id: String): Manipulation? = if (!BuildConfig.STRUCTURAL_TOOLS) null else when (id) {
        "merge" -> Manipulation.MERGE
        "split" -> Manipulation.SPLIT
        "extract-pages" -> Manipulation.EXTRACT
        "rotate" -> Manipulation.ROTATE
        "delete-pages" -> Manipulation.DELETE
        "duplicate-pages" -> Manipulation.DUPLICATE
        "compress" -> Manipulation.COMPRESS
        "organise", "reorder", "crop", "resize" -> Manipulation.ORGANISE
        else -> null
    }

    private fun structural(id: String, label: String, category: ToolCategory = ToolCategory.EDIT) = PdfTool(id, label, category,
        if (manipulation(id) != null) ToolCapability.MANIPULATE else ToolCapability.PLANNED, requiresQualification = true)
    val openPdf = PdfTool("open-pdf", "Open PDF", ToolCategory.CREATE, ToolCapability.SELECT_PDF, R.drawable.ic_shell_folder)
    private val scan = PdfTool("scan", "Scan to PDF", ToolCategory.CREATE, ToolCapability.SCAN, icon = R.drawable.ic_shell_scan)
    private val blank = PdfTool("create-blank", "Create blank PDF", ToolCategory.CREATE)

    private fun security(id: String, label: String) = PdfTool(id, label, ToolCategory.SECURITY,
        if (BuildConfig.STRUCTURAL_TOOLS) ToolCapability.SECURITY else ToolCapability.PLANNED,
        requiresQualification = true)

    val all = listOf(
        scan, openPdf, blank,
        convert("image-to-pdf", "Images to PDF", ToolCategory.CREATE),
        PdfTool("import", "Import documents", ToolCategory.CREATE),
        PdfTool("edit-pdf", "Edit text and images", ToolCategory.EDIT,
            if (BuildConfig.STRUCTURAL_TOOLS) ToolCapability.CONTENT else ToolCapability.PLANNED,
            requiresQualification = true),
        structural("merge", "Merge PDFs"),
        structural("split", "Split PDF"),
        structural("extract-pages", "Extract pages"),
        structural("organise", "Organise pages"),
        structural("reorder", "Reorder pages"),
        structural("rotate", "Rotate pages"),
        structural("crop", "Crop pages"),
        structural("resize", "Resize pages"),
        structural("delete-pages", "Delete pages"),
        structural("duplicate-pages", "Duplicate pages"),
        structural("compress", "Compress PDF", ToolCategory.CONVERT),
        convert("pdf-to-images", "Convert from PDF", ToolCategory.CONVERT),
        convert("text-to-pdf", "Text to PDF", ToolCategory.CONVERT),
        convert("office", "Convert Office documents", ToolCategory.CONVERT),
        convert("pdf-to-office", "Convert PDF to Office", ToolCategory.CONVERT),
        convert("extract-text", "Export PDF text", ToolCategory.CONVERT),
        convert("extract-images", "Extract embedded images", ToolCategory.CONVERT),
        review("annotate", "Annotate PDF"),
        review("highlight", "Highlight an area"),
        review("fill", "Fill forms"),
        review("sign", "Signature Studio"),
        PdfTool("compare", "Compare documents", ToolCategory.REVIEW),
        security("inspect", "Inspect PDF security"),
        security("protect", "Password protection"),
        security("change", "Change passwords"),
        security("lock", "Application lock"),
        security("remove-password", "Remove authorised passwords"),
        security("redact", "Permanent redaction"),
        security("sanitise", "Document sanitisation"),
        security("vault", "Private vault"),
        ocr("ocr", "Recognise text offline"),
        ocr("searchable", "Create a searchable PDF"),
        PdfTool("repair", "PDF repair", ToolCategory.PROFESSIONAL),
        PdfTool("pdfa", "PDF/A", ToolCategory.PROFESSIONAL),
        review("digital-signatures", "Inspect PDF signatures", ToolCategory.PROFESSIONAL),
        PdfTool("batch", "Batch processing", ToolCategory.PROFESSIONAL),
        PdfTool("automate", "Automated workflows", ToolCategory.PROFESSIONAL),
    )
    val byCategory = all.groupBy(PdfTool::category)
    private val byId = all.associateBy(PdfTool::id)
    val defaultQuickTools = listOf("edit-pdf", "merge", "compress", "office")

    fun quickTools(ids: List<String> = defaultQuickTools): List<PdfTool> =
        ids.distinct().mapNotNull(byId::get)
}
