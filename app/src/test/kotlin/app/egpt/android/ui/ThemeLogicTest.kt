package app.egpt.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeLogicTest {
    @Test fun systemFollowsThePhoneAndExplicitModesWin() {
        assertTrue(ThemeLogic.isDark("system", true))
        assertFalse(ThemeLogic.isDark("system", false))
        assertFalse(ThemeLogic.isDark("light", true))
        assertTrue(ThemeLogic.isDark("dark", false))
        assertFalse(ThemeLogic.isDark("nonsense", false))
        assertTrue(ThemeLogic.isDark("", true))
    }

    @Test fun modeMapsToUiModeManagerConstants() {
        assertEquals(0, ThemeLogic.nightMode("system"))
        assertEquals(1, ThemeLogic.nightMode("light"))
        assertEquals(2, ThemeLogic.nightMode("dark"))
        assertEquals(0, ThemeLogic.nightMode("nonsense"))
        assertEquals(0x1C1B1F, ThemeLogic.windowBackground(true))
        assertEquals(0xFFFBFE, ThemeLogic.windowBackground(false))
    }

    @Test fun hexIsValidatedAndNormalised() {
        assertEquals("#2b67e8", ThemeLogic.hex("#2B67E8"))
        assertEquals("", ThemeLogic.hex("2b67e8"))
        assertEquals("", ThemeLogic.hex("#fff"))
        assertEquals("", ThemeLogic.hex("#gg0000"))
        assertEquals("", ThemeLogic.hex("#2b67e8; x"))
        assertEquals("", ThemeLogic.hex(""))
        ThemeLogic.palette.forEach { assertEquals(it, ThemeLogic.hex(it)) }
    }

    @Test fun lightenMixesTowardWhite() {
        assertEquals(0xFFFFFF, ThemeLogic.lighten(0xFFFFFF))
        assertEquals(0x595959, ThemeLogic.lighten(0x000000))
        assertEquals(0x000000, ThemeLogic.lighten(0x000000, 0f))
        assertEquals(0xFFFFFF, ThemeLogic.lighten(0x123456, 1f))
        assertEquals(null, ThemeLogic.accentFor("", true))
        assertEquals(0x2b67e8, ThemeLogic.accentFor("#2b67e8", false))
        assertEquals(ThemeLogic.lighten(0x2b67e8), ThemeLogic.accentFor("#2b67e8", true))
    }

    @Test fun onColorPicksTheReadableOne() {
        assertEquals(0x000000, ThemeLogic.onColor(0xFFD700)) // yellow
        assertEquals(0x000000, ThemeLogic.onColor(0xd99a00)) // amber
        assertEquals(0xFFFFFF, ThemeLogic.onColor(0x000080)) // navy
        assertEquals(0xFFFFFF, ThemeLogic.onColor(0x4f46e5)) // indigo
    }

    @Test fun jsonLeavesOutDefaults() {
        assertEquals("{}", ThemeLogic.json("system", "", ""))
        assertEquals("{}", ThemeLogic.json("bogus", "bad", "#12"))
        assertEquals("{\"mode\":\"dark\"}", ThemeLogic.json("dark", "", ""))
        assertEquals("{\"accent\":\"#2b67e8\"}", ThemeLogic.json("system", "#2B67E8", ""))
        assertEquals(
            "{\"mode\":\"light\",\"accent\":\"#2b67e8\",\"accent2\":\"#e0457b\"}",
            ThemeLogic.json("light", "#2b67e8", "#e0457b")
        )
    }
}
