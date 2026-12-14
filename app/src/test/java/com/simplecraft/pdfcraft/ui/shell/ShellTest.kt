package com.simplecraft.pdfcraft.ui.shell

import com.simplecraft.pdfcraft.ui.theme.Accent
import com.simplecraft.pdfcraft.ui.theme.ThemeMode
import com.simplecraft.pdfcraft.ui.theme.restoreAppearance
import org.junit.Assert.*
import org.junit.Test

class ShellTest {
    @Test fun captureOwnersCannotBeOverridden() {
        for (owners in 0..3) for (paused in listOf(true, false)) for (choice in listOf(true, false)) {
            assertEquals(owners > 0 || paused || choice,
                com.simplecraft.pdfcraft.requiresProtection(paused, choice, owners))
        }
    }

    @Test fun licenceBackChainAndSearchIsolation() {
        val licences = ShellNavigation().open(Panel.LICENCES)
        assertEquals(Panel.ABOUT, licences.back()?.panel)
        assertEquals(ShellNavigation(Destination.SETTINGS), licences.back()?.back())
        assertFalse(Panel.SEARCH.showsNavigation)
        assertEquals(discoverTools(""), discoverTools("  "))
        assertTrue(discoverTools("no such tool here").isEmpty())
    }

    @Test fun toolGridAdaptsToWidthAndFontScale() {
        assertEquals(4, toolColumns(320f, 1f))
        assertEquals(3, toolColumns(280f, 1f))
        assertEquals(2, toolColumns(320f, 2f))
        assertEquals(6, toolColumns(1200f, 1f))
    }

    @Test fun savedModesStayDistinctFromPublicHistory() {
        val saved = libraryModes(Destination.SAVED)
        assertEquals(listOf("FAVOURITES", "BOOKMARKS", "COLLECTION"), saved.map { it.name })
        assertTrue(saved.intersect(libraryModes(Destination.RECENT).toSet()).isEmpty())
    }

    @Test fun libraryIsTheRootAndSettingsIsSecondary() {
        assertEquals(listOf("files", "recent", "saved", "tools"), primaryDestinations.map { it.route })
        assertEquals(Destination.FILES, ShellNavigation.restore("home", false).destination)
        assertEquals(Destination.SAVED, ShellNavigation.restore("saved", false).destination)
    }

    @Test fun discoveryRespectsEngineGatesAndCategorySearch() {
        assertTrue(discoverTools(" SCAN ").any { it.id == "scan" })
        assertEquals(com.simplecraft.pdfcraft.BuildConfig.STRUCTURAL_TOOLS, discoverTools("vault").any { it.id == "vault" })
        val privateTools = ToolRegistry.all.filter { it.category == ToolCategory.SECURITY }
        assertEquals(8, privateTools.size)
        assertFalse(privateTools.any { it.rememberUsage })
        assertTrue(ToolRegistry.openPdf.rememberUsage)
        assertFalse(discoverTools("").any { it.capability == ToolCapability.PLANNED })
        assertEquals(com.simplecraft.pdfcraft.BuildConfig.OCR_TOOLS, discoverTools("ocr").any { it.id == "ocr" })
    }

    @Test fun allPrimaryDestinationsRestoreAndBackReturnsFiles() {
        Destination.entries.forEach { destination ->
            val selected = ShellNavigation().select(destination)
            assertEquals(selected, ShellNavigation.restore(selected.route, debug = false))
            assertEquals(if (destination == Destination.FILES) null else ShellNavigation(), selected.back())
        }
    }

    @Test fun panelsRestoreTheirParentAndBackPopsOneLevel() {
        Panel.entries.forEach { panel ->
            val route = ShellNavigation().open(panel)
            assertEquals(route, ShellNavigation.restore(route.route, debug = true))
            assertEquals(ShellNavigation(panel.parent, Panel.ABOUT.takeIf { panel == Panel.LICENCES }), route.back())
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
