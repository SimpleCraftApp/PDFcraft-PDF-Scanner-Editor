package com.simplecraft.pdfcraft.structural

import org.junit.Assert.*
import org.junit.Test

class PageAssemblyTest {
    @Test fun groupMovesPreserveOrderAndIdentityAcrossUndoAndRedo() {
        val layout = PageAssembly(4, 5)
        val originals = layout.pages
        layout.select(listOf(0..0, 2..2))
        assertFalse(layout.moveRelative(layout.selected, originals[2].id, true))
        assertTrue(layout.moveRelative(layout.selected, originals[3].id, true))
        assertEquals(listOf(1, 3, 0, 2, 4).map(originals::get), layout.pages)
        assertEquals(setOf(originals[0].id, originals[2].id), layout.selected)
        layout.undo()
        assertEquals(originals, layout.pages)
        assertFalse(layout.dirty)
        layout.redo()
        assertTrue(layout.dirty)
        assertTrue(layout.move(layout.selected, 0))
        layout.undo()
        assertTrue(layout.reverse(false))
        assertFalse(layout.canRedo)
    }

    @Test fun insertDuplicateAndDeleteKeepDistinctPageInstances() {
        val layout = PageAssembly(0, 3)
        val originals = layout.pages
        assertTrue(layout.insert(listOf(AssemblyOrigin.Source(1, 1), AssemblyOrigin.Blank(Paper(595, 842))), 1))
        val inserted = layout.selected
        assertTrue(layout.duplicate(2))
        assertEquals(9, layout.pages.size)
        assertEquals(9, layout.pages.map { it.id }.toSet().size)
        assertEquals(4, layout.selected.size)
        assertFalse(layout.selected.any(inserted::contains))
        assertTrue(layout.delete())
        assertEquals(5, layout.pages.size)
        layout.select(SelectionMode.ALL)
        assertFalse(layout.delete())
        assertTrue(layout.pages.containsAll(originals))
    }

    @Test fun rotationComposesWithVisualCropAndUndoRestoresBoth() {
        val layout = PageAssembly(0, 1)
        val id = layout.pages.single().id
        val margin = PageCrop(1, 2, 3, 4)
        layout.replace(setOf(id)) { it.copy(crop = margin) }
        layout.replace(setOf(id)) { it.rotated(90) }
        assertEquals(PageCrop(4, 1, 2, 3), layout.pages.single().crop)
        assertEquals(Paper(294, 196), layout.pages.single().crop.visible(Paper(200, 300).rotated(90)))
        layout.undo()
        assertEquals(margin, layout.pages.single().crop)
        layout.redo()
        assertEquals(90, layout.pages.single().rotation)
        layout.replace(setOf(id)) { it.rotated(270) }
        assertEquals(margin, layout.pages.single().crop)
        assertEquals(0, layout.pages.single().rotation)
        layout.markSaved(layout.pages)
        assertFalse(layout.dirty)
        layout.undo()
        assertTrue(layout.dirty)
    }

    @Test fun planCapsAndInvalidReferencesFailBeforeCrossingBinder() {
        val source = AssemblyPage(PageRef(0, 0))
        val plan = Operation.Assemble(listOf(source, AssemblyPage(null, 90, blank = Paper(612, 792))))
            .plan(listOf(3)).single()
        assertEquals(2, plan.outputCount)
        assertEquals(2 * ASSEMBLY_STRIDE, plan.wire().size)
        assertEquals(-1, plan.wire()[ASSEMBLY_STRIDE])
        for (invalid in listOf(
            listOf(source.copy(ref = PageRef(1, 0))),
            listOf(source.copy(rotation = -90)),
            listOf(source.copy(resize = PageResize(Paper(500, 500), 250, ResizeMode.CANVAS))),
            listOf(AssemblyPage(null, crop = PageCrop(right = 20), blank = Paper(25, 25))),
            List(MAX_PAGES + 1) { source },
        )) {
            val error = runCatching { Operation.Assemble(invalid).plan(listOf(1)) }.exceptionOrNull()
            assertEquals(StructuralError.INVALID_REQUEST, (error as? StructuralException)?.error)
        }
        val full = PageAssembly(0, MAX_PAGES)
        assertFalse(full.insert(listOf(AssemblyOrigin.Blank(Paper(612, 792))), 1))
        full.select(SelectionMode.ALL)
        assertFalse(full.duplicate(1))
    }
}
