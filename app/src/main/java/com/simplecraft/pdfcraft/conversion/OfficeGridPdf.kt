package com.simplecraft.pdfcraft.conversion

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.text.StaticLayout
import androidx.core.graphics.withTranslation
import com.simplecraft.pdfcraft.structural.Paper
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

internal suspend fun writeOfficeGridPdf(output: File, sheets: List<OfficeSheet>, request: ConversionRequest): List<Paper> {
    val paper = request.dimensions(595, 842)
    val left = request.margin.toFloat()
    val right = paper.width - left
    val top = request.margin + 24f
    val bottom = paper.height - request.margin - if (request.pageNumbers) 16f else 0f
    val contentWidth = (right - left).toInt()
    require(contentWidth >= 100 && bottom - top >= 80) { "The page is too small for a spreadsheet." }
    val ink = if (request.background == Color.BLACK) Color.WHITE else Color.BLACK
    val paint = conversionTextPaint(request, ink)
    val border = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 0.5f; color = ink }
    val colsPerPage = (contentWidth / 85).coerceIn(1, 8)
    var pages = 0
    val pdf = PdfDocument()
    try {
        for (sheet in sheets) {
            if (sheet.rows.none { row -> row.any { it.text.isNotBlank() } }) continue
            val totalColumns = sheet.rows.maxOf(List<OfficeCell>::size)
            for (start in 0 until totalColumns step colsPerPage) {
                val count = minOf(colsPerPage, totalColumns - start)
                val width = contentWidth / count
                fun layout(row: List<OfficeCell>) = List(count) { offset ->
                    val value = row.getOrNull(start + offset)?.text.orEmpty()
                    StaticLayout.Builder.obtain(value, 0, value.length, paint, width - 12).build()
                }
                fun height(cells: List<StaticLayout>) = cells.maxOf { it.height } + 10
                fun draw(canvas: Canvas, cells: List<StaticLayout>, y: Float, height: Int) {
                    for ((index, cell) in cells.withIndex()) {
                        val x = left + index * width
                        canvas.withTranslation(x + 6, y + 5) { cell.draw(this) }
                        if (request.officeGrid) canvas.drawRect(x, y, x + width, y + height, border)
                    }
                }
                val header = if (request.officeHeaders) layout(sheet.rows.first()) else null
                val headerHeight = header?.let(::height) ?: 0
                require(headerHeight <= (bottom - top) / 2) { "The repeated header is too tall for the selected page." }
                var row = if (header != null) 1 else 0
                do {
                    currentCoroutineContext().ensureActive()
                    require(++pages <= 256) { "The spreadsheet would generate more than 256 pages." }
                    val page = pdf.startPage(PdfDocument.PageInfo.Builder(paper.width, paper.height, pages).create())
                    try {
                        val canvas = page.canvas
                        canvas.drawColor(request.background)
                        val title = "${sheet.name} · Columns ${start + 1}–${start + count}"
                        val titleLayout = StaticLayout.Builder.obtain(title, 0, title.length, paint, contentWidth).setMaxLines(1).build()
                        canvas.withTranslation(left, request.margin.toFloat()) { titleLayout.draw(this) }
                        var y = top
                        if (header != null) { draw(canvas, header, y, headerHeight); y += headerHeight }
                        val first = row
                        while (row < sheet.rows.size) {
                            currentCoroutineContext().ensureActive()
                            val cells = layout(sheet.rows[row])
                            val height = height(cells)
                            if (y + height > bottom) break
                            draw(canvas, cells, y, height)
                            y += height
                            row++
                        }
                        require(row > first || row == sheet.rows.size) { "A spreadsheet cell is too tall for the selected page." }
                        if (request.pageNumbers) canvas.drawText(pages.toString(), left, (paper.height - request.margin).toFloat(), paint)
                    } finally { pdf.finishPage(page) }
                } while (row < sheet.rows.size)
            }
        }
        require(pages > 0) { "No populated table was found." }
        output.outputStream().use { pdf.writeTo(it); it.fd.sync() }
    } finally { pdf.close() }
    return List(pages) { paper }
}
