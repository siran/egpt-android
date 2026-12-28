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
        assertEquals(1, ThemeLogic.nightMode("arabic"))
        assertEquals(2, ThemeLogic.nightMode("vienna"))
        assertEquals(0x1C1B1F, ThemeLogic.windowBackground("dark", false))
        assertEquals(0xFFFBFE, ThemeLogic.windowBackground("system", false))
        assertEquals(0x1C1B1F, ThemeLogic.windowBackground("system", true))
        assertEquals(0xF7ECD9, ThemeLogic.windowBackground("french-toast", true))
    }

    @Test fun theCoffeeLooksAreLightOrDarkByThemselves() {
        assertEquals(listOf("system", "light", "french-toast", "arabic", "vienna", "italian", "dark"), ThemeLogic.modes)
        assertFalse(ThemeLogic.isDark("french-toast", true))
        assertFalse(ThemeLogic.isDark("arabic", true))
        assertTrue(ThemeLogic.isDark("vienna", false))
        assertTrue(ThemeLogic.isDark("italian", false))
        ThemeLogic.modes.forEach { assertEquals(it, ThemeLogic.mode(it)) }
        assertEquals("system", ThemeLogic.mode("mocha"))
    }

    @Test fun contrastInTheCoffeeLooks() {
        for ((name, l) in ThemeLogic.looks) {
            fun atLeast(min: Double, fg: Int, vararg on: Int) = on.forEach { assertTrue("$name ${ThemeLogic.toHex(fg)} on ${ThemeLogic.toHex(it)}", ThemeLogic.contrast(fg, it) >= min) }
            atLeast(4.5, l.text, l.panel, l.field, l.card)
            atLeast(4.5, l.link, l.panel, l.field, l.card)
            atLeast(4.5, l.onAccent, l.accent, l.link)
            atLeast(4.5, l.onAccent2, l.accent2)
            atLeast(4.5, l.error, l.panel, l.errorBack)
            atLeast(3.0, l.muted, l.panel, l.field, l.card)
            atLeast(3.0, l.accent, l.panel)
            atLeast(3.0, l.accent2, l.panel)
            atLeast(3.0, l.ok, l.panel, l.field)
            atLeast(3.0, l.warn, l.panel, l.field)
        }
    }

    @Test fun aPickedAccentIsMovedOnlyAsFarAsItReads() {
        for (l in ThemeLogic.looks.values) ThemeLogic.palette.forEach {
            assertTrue(ThemeLogic.contrast(ThemeLogic.readable(ThemeLogic.toInt(it), l.panel, 3.0), l.panel) >= 3.0)
        }
        assertEquals(0x000080, ThemeLogic.readable(0x000080, 0xFFFFFF, 4.5))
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
        assertEquals("{\"mode\":\"light\",\"look\":\"french-toast\"}", ThemeLogic.json("french-toast", "", ""))
        assertEquals("{\"mode\":\"dark\",\"look\":\"italian\"}", ThemeLogic.json("italian", "", ""))
    }

    @Test fun mutedTextReadsOnCardAndBackgroundInEveryLook() {
        for ((name, l) in ThemeLogic.looks) {
            val muted = ThemeLogic.mutedOn(l.muted, l.field, l.panel)
            for (on in listOf(l.field, l.panel)) assertTrue(name, ThemeLogic.contrast(muted, on) >= 4.5)
            assertTrue(name, ThemeLogic.contrast(l.text, l.card) >= 4.5)
            assertTrue(name, ThemeLogic.contrast(l.onAccent, l.accent) >= 4.5)
        }
    }
}
