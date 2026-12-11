package com.simplecraft.pdfcraft.ui.shell

import androidx.annotation.DrawableRes
import com.simplecraft.pdfcraft.R
import com.simplecraft.pdfcraft.BuildConfig
import com.simplecraft.pdfcraft.structural.Manipulation

internal enum class ToolCategory(val label: String, @get:DrawableRes val icon: Int) {
    CREATE("Create and scan", R.drawable.ic_shell_add),
    EDIT("Edit and organise", R.drawable.ic_shell_edit),
    CONVERT("Convert and optimise", R.drawable.ic_shell_convert),
    REVIEW("Review and sign", R.drawable.ic_shell_sign),
    SECURITY("Security", R.drawable.ic_shell_lock),
    PROFESSIONAL("Professional utilities", R.drawable.ic_shell_tools),
}

internal enum class ToolCapability { PLANNED, SELECT_PDF, MANIPULATE, SCAN }

internal data class PdfTool(
    val id: String,
    val label: String,
    val category: ToolCategory,
    val capability: ToolCapability = ToolCapability.PLANNED,
    @get:DrawableRes val icon: Int = category.icon,
    val requiresQualification: Boolean = false,
)

internal object ToolRegistry {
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
    val homeActions = listOf(scan.copy(label = "Scan document"), openPdf, blank.copy(label = "Create PDF"))

    val all = listOf(
        scan, openPdf, blank,
        PdfTool("image-to-pdf", "Image to PDF", ToolCategory.CREATE),
        PdfTool("import", "Import documents", ToolCategory.CREATE),
        PdfTool("edit-pdf", "Edit text and images", ToolCategory.EDIT),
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
        PdfTool("pdf-to-images", "PDF to images", ToolCategory.CONVERT),
        PdfTool("office", "Convert Office documents", ToolCategory.CONVERT),
        PdfTool("extract-text", "Extract text", ToolCategory.CONVERT),
        PdfTool("extract-images", "Extract images", ToolCategory.CONVERT),
        PdfTool("annotate", "Annotate PDF", ToolCategory.REVIEW),
        PdfTool("highlight", "Highlight text", ToolCategory.REVIEW),
        PdfTool("fill", "Fill forms", ToolCategory.REVIEW),
        PdfTool("sign", "Sign PDF", ToolCategory.REVIEW),
        PdfTool("compare", "Compare documents", ToolCategory.REVIEW),
        PdfTool("protect", "Password protection", ToolCategory.SECURITY),
        PdfTool("remove-password", "Remove authorised passwords", ToolCategory.SECURITY),
        PdfTool("redact", "Permanent redaction", ToolCategory.SECURITY),
        PdfTool("sanitise", "Document sanitisation", ToolCategory.SECURITY),
        PdfTool("vault", "Private vault", ToolCategory.SECURITY),
        PdfTool("ocr", "OCR", ToolCategory.PROFESSIONAL),
        PdfTool("searchable", "Searchable PDFs", ToolCategory.PROFESSIONAL),
        PdfTool("repair", "PDF repair", ToolCategory.PROFESSIONAL),
        PdfTool("pdfa", "PDF/A", ToolCategory.PROFESSIONAL),
        PdfTool("digital-signatures", "Digital signatures", ToolCategory.PROFESSIONAL),
        PdfTool("batch", "Batch processing", ToolCategory.PROFESSIONAL),
        PdfTool("automate", "Automated workflows", ToolCategory.PROFESSIONAL),
    )
    val byCategory = all.groupBy(PdfTool::category)
    private val byId = all.associateBy(PdfTool::id)
    val defaultQuickTools = listOf("edit-pdf", "merge", "compress", "office")

    fun quickTools(ids: List<String> = defaultQuickTools): List<PdfTool> =
        ids.distinct().mapNotNull(byId::get)
}
