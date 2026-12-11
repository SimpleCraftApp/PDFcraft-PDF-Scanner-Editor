package com.simplecraft.pdfcraft.ui.shell

import com.simplecraft.pdfcraft.ui.theme.Accent
import com.simplecraft.pdfcraft.ui.theme.ThemeMode
import com.simplecraft.pdfcraft.ui.theme.restoreAppearance
import org.junit.Assert.*
import org.junit.Test

class ShellTest {
    @Test fun allPrimaryDestinationsRestoreAndBackReturnsHome() {
        Destination.entries.forEach { destination ->
            val selected = ShellNavigation().select(destination)
            assertEquals(selected, ShellNavigation.restore(selected.route, debug = false))
            assertEquals(if (destination == Destination.HOME) null else ShellNavigation(), selected.back())
        }
    }

    @Test fun panelsRestoreTheirParentAndBackPopsOneLevel() {
        Panel.entries.forEach { panel ->
            val route = ShellNavigation().open(panel)
            assertEquals(route, ShellNavigation.restore(route.route, debug = true))
            assertEquals(ShellNavigation(panel.parent), route.back())
        }
        assertEquals(ShellNavigation(), ShellNavigation.restore("unrecognised", debug = false))
        assertEquals(ShellNavigation(Destination.SETTINGS), ShellNavigation.restore(Panel.CATALOGUE.route, debug = false))
    }

    @Test fun selectingADifferentTabClosesItsPredecessorsPanel() {
        val search = ShellNavigation().open(Panel.SEARCH)
        assertEquals(ShellNavigation(Destination.TOOLS), search.select(Destination.TOOLS))
        assertEquals(ShellNavigation(Destination.FILES), search.select(Destination.FILES))
    }

    @Test fun catalogueIdsAreUniqueAndStructuralToolsRequireAnExplicitBuildFlag() {
        val all = ToolRegistry.all
        assertEquals(all.size, all.map(PdfTool::id).toSet().size)
        assertEquals(ToolCategory.entries.toSet(), ToolRegistry.byCategory.keys)
        assertEquals(listOf(ToolRegistry.openPdf), all.filter { it.capability == ToolCapability.SELECT_PDF })
        assertEquals("scan", all.single { it.capability == ToolCapability.SCAN }.id)
        assertEquals(if (com.simplecraft.pdfcraft.BuildConfig.STRUCTURAL_TOOLS) 11 else 0,
            all.count { it.capability == ToolCapability.MANIPULATE })
        assertTrue(all.all { it.icon != 0 })
        assertEquals(listOf("compress", "merge"), ToolRegistry.quickTools(listOf("compress", "stale", "compress", "merge")).map(PdfTool::id))
        assertTrue(ToolRegistry.quickTools().size < all.size)
    }

    @Test fun restoredAppearanceDrivesTheSettingsSummaryAndPredictiveFeedback() {
        val restored = restoreAppearance(mapOf("mode" to ThemeMode.AMOLED.name, "accent" to Accent.CUSTOM.name, "reducedMotion" to true))
        assertEquals("AMOLED · Custom color · Reduced motion", appearanceSummary(restored))
        assertEquals(1f, backContentAlpha(0.8f, restored.reducedMotion, true), 0f)
        assertEquals(1f, backContentAlpha(0.8f, false, false), 0f)
        assertTrue(backContentAlpha(0.8f, false, true) < 1f)
    }

    @Test fun railAdaptsToWideAndShortWindows() {
        assertFalse(useNavigationRail(360f, 800f))
        assertFalse(useNavigationRail(540f, 600f))
        assertTrue(useNavigationRail(540f, 420f))
        assertTrue(useNavigationRail(600f, 800f))
    }
}
