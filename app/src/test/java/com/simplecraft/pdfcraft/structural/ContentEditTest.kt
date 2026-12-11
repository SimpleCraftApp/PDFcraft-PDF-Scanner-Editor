package com.simplecraft.pdfcraft.structural

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentEditTest {
    @Test fun visibleTextRejectsUnqualifiedGlyphs() {
        val operation = ContentChange(ContentAction.INSERT_TEXT, 0, width = 12, text = "café")
        assertEquals(StructuralError.INVALID_REQUEST, assertThrows(StructuralException::class.java) {
            contentWire(listOf(operation))
        }.error)
    }

    @Test fun ocrCorrectionTransportsValidatedUtf16() {
        val word = "café हि 📝"
        val changes = listOf(ContentChange(ContentAction.CORRECT_OCR, 0, id = 750, text = word))
        assertEquals(word.length, contentWire(changes)[12])
        assertEquals(word.map(Char::code), contentWire(changes).drop(13))
        assertThrows(StructuralException::class.java) {
            contentWire(listOf(changes.single().copy(text = "\uD800")))
        }
    }

    @Test fun inspectionValidatesExactFraming() {
        fun packet(vararg fields: String) = fields.joinToString("") {
            it.toByteArray().size.toString() + ":" + it
        }.toByteArray()
        val valid = packet("1", "0", "0", "3", "café", "Searchable text", "500", "700", "300", "500", "0", "0", "0", "0")
        val result = readContentPage(valid)
        assertEquals("café", result.objects.single().text)
        assertEquals(ContentKind.OCR_WORD, result.objects.single().kind)
        assertThrows(StructuralException::class.java) { readContentPage(valid + 0.toByte()) }
        assertThrows(StructuralException::class.java) { readContentPage(valid.dropLast(1).toByteArray()) }
    }

    @Test fun importPlanRequiresSingleCarrierPage() {
        val operation = Operation.EditContent(listOf(ContentChange(ContentAction.INSERT_IMAGE, 0)), importedImage = true)
        val plan = operation.plan(listOf(3, 1)).single()
        assertTrue(plan.pages.all { it.document == 0 })
        assertEquals(3, plan.pages.size)
        assertThrows(StructuralException::class.java) { operation.plan(listOf(3, 2)) }
    }
}
