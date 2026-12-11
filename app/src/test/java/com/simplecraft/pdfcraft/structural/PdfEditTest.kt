package com.simplecraft.pdfcraft.structural

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PdfEditTest {
    @Test fun editPayloadPreservesPageAndUtf8() {
        val wire = editWire(listOf(PdfEdit(EditKind.NOTE, 3, listOf(EditPoint(0, 0), EditPoint(100, 200)), text = "é")))
        assertEquals(listOf(1, 8, 3, 0x162c57, 2, 2, -1, 2, 0, 0, 100, 200, 195, 169), wire.toList())
    }

    @Test fun rejectsTruncatedOrOversizedResponse() {
        assertThrows(StructuralException::class.java) { readEditFields("1:14:Hi".encodeToByteArray()) }
        assertThrows(StructuralException::class.java) { readEditFields(ByteArray(24_001)) }
    }

    @Test fun rejectsOutOfBoundsCoordinates() {
        assertThrows(StructuralException::class.java) {
            editWire(listOf(PdfEdit(EditKind.INK, 0, listOf(EditPoint(-1, 0), EditPoint(50, 50)))))
        }
    }
}
