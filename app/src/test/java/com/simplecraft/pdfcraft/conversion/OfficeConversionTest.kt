package com.simplecraft.pdfcraft.conversion

import com.simplecraft.pdfcraft.reader.PdfBox
import com.simplecraft.pdfcraft.reader.PdfPositionedWord
import org.junit.Assert.*
import org.junit.Test

class OfficeConversionTest {
    @Test fun csvPreservesQuotedValuesAndEmptyFields() {
        val rows = readCsv("City;Note;Code\r\nPune;\"Line 1\r\nLine \"\"2\"\"\";001\r\nKolkata;;\r\n", ';')
        assertEquals(listOf("Pune", "Line 1\r\nLine \"2\"", "001"), rows[1].map { it.text })
        assertEquals(listOf("Kolkata", "", ""), rows[2].map { it.text })
        assertThrows(IllegalArgumentException::class.java) { readCsv("City,\"Incomplete", ',') }
    }

    @Test fun csvProtectsLiteralFormulaLikeTextAndPreservesTypedNumbers() {
        assertEquals("'  +literal" to true, csvCellValue(OfficeCell("  +literal")))
        assertEquals("-7" to false, csvCellValue(OfficeCell("-7", OfficeCellType.NUMBER)))
        assertEquals("'\tcity" to true, csvCellValue(OfficeCell("\tcity")))
        assertEquals("Pune" to false, csvCellValue(OfficeCell("Pune")))
    }

    @Test fun tableRequiresAlignedUnambiguousRows() {
        fun rows(positions: List<List<Float>>): List<PdfPositionedWord> = positions.flatMapIndexed { row, x ->
            val y = 20f + row * 16
            x.mapIndexed { column, left -> PdfPositionedWord("$row,$column", PdfBox(left, y, left + 12, y + 8)) }
        }
        val words = rows(List(4) { listOf(50f, 160f, 240f) })
        assertEquals(listOf("2,0", "2,1", "2,2"), extractAlignedTable(words)?.get(2)?.map { it.text })
        assertNull(extractAlignedTable(rows(listOf(listOf(50f, 160f), listOf(50f, 130f), listOf(50f, 185f)))))
        assertNull(extractAlignedTable(rows(List(4) { listOf(50f, 70f, 90f, 110f) })))
        assertNull(extractAlignedTable(words + words.map { it.copy(box = it.box.copy(top = it.box.top + 280, bottom = it.box.bottom + 280)) }))
    }
}
