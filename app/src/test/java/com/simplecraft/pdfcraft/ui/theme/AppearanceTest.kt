package com.simplecraft.pdfcraft.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    @Test fun legacyAccentAndFeedbackChoicesSurviveThemeChanges() {
        ThemeMode.entries.forEach { mode ->
            val restored = restoreAppearance(mapOf("mode" to mode.name, "accent" to "BLUE", "haptics" to false))
            assertEquals(mode, restored.mode)
            assertEquals(Accent.BLUE, restored.accent)
            assertEquals(false, restored.haptics)
        }
    }
    @Test fun customAccentMeetsTextContrastOnEachSurface() {
        val surfaces = listOf(Color(0xffe8eddf), Color(0xff283129), Color.Black)
        val colors = listOf(Color.White, Color.Black, Color(0xff00ff00), Color(0xffff0000), Color(0xff3457c4))
        surfaces.forEachIndexed { index, surface ->
            colors.forEach { raw ->
                val accent = readableAccent(raw, surface, dark = index != 0)
                assertTrue("Accent $accent on $surface", contrastRatio(accent, surface) >= 4.5f)
            }
        }
    }
    @Test fun parsesOpaqueHexColors() {
        assertEquals(0xff12abef.toInt(), parseAccent("#12aBeF"))
        assertEquals(0xff000000.toInt(), parseAccent("000000"))
    }

    @Test fun rejectsMalformedColors() {
        listOf("", "123", "1234567", "gggggg", " 12345").forEach { assertNull(parseAccent(it)) }
    }

    @Test fun appearanceDefaultsAreStable() {
        assertEquals(ThemeMode.SYSTEM, Appearance().mode)
        assertEquals(Accent.HERBARIUM, Appearance().accent)
        assertEquals(false, Appearance().reducedMotion)
    }

    @Test fun restoresAllPreferencesAndForcesOpaqueColor() {
        val restored = restoreAppearance(mapOf("mode" to "AMOLED", "accent" to "DYNAMIC", "customAccent" to 0x123456, "reducedMotion" to true))
        assertEquals(Appearance(ThemeMode.AMOLED, Accent.DYNAMIC, 0xff123456.toInt(), true), restored)
    }

    @Test fun invalidPreferencesFallBackSafely() {
        assertEquals(Appearance(), restoreAppearance(mapOf("mode" to "missing", "accent" to "unknown", "customAccent" to "bad", "reducedMotion" to 1)))
        assertEquals(Appearance(), restoreAppearance(emptyMap<String, Any>()))
    }
}
