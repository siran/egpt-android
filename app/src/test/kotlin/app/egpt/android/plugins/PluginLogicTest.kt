package app.egpt.android.plugins

import app.egpt.android.ui.sameOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginLogicTest {
    @Test fun rowWithoutNameIsDropped() {
        assertNull(PluginLogic.info(null, "T", 1, true))
        assertNull(PluginLogic.info("  ", "T", 1, true))
    }

    @Test fun missingFieldsGetDefaults() {
        assertEquals(PluginInfo("crm", "crm", 0, false), PluginLogic.info("crm", null, null, null))
        assertEquals(PluginInfo("crm", "CRM", 0, true), PluginLogic.info("crm", " CRM ", -3, true))
    }

    @Test fun onlyAKnownRiseCounts() {
        assertTrue(PluginLogic.increased(2, 3))
        assertFalse(PluginLogic.increased(3, 3))
        assertFalse(PluginLogic.increased(4, 3))
        assertFalse(PluginLogic.increased(null, 3))
    }

    @Test fun notificationText() {
        assertEquals("Hoy: 3 pending", PluginLogic.pendingText("Hoy", 3))
        assertEquals("Hoy: 1 pending", PluginLogic.pendingText("Hoy", 1))
    }

    @Test fun tabKeys() {
        assertEquals("plugin:crm", PluginLogic.tabKey("crm"))
        assertEquals("crm", PluginLogic.pluginOf("plugin:crm"))
        assertNull(PluginLogic.pluginOf("Chats"))
        assertNull(PluginLogic.pluginOf("plugin:"))
    }

    @Test fun missingPluginTabFallsBackToDefault() {
        val built = listOf("Notes", "Chats")
        assertEquals("Chats", PluginLogic.validTab("Chats", built, emptyList(), "Notes"))
        assertEquals("plugin:crm", PluginLogic.validTab("plugin:crm", built, listOf("crm"), "Notes"))
        assertEquals("Notes", PluginLogic.validTab("plugin:crm", built, listOf("other"), "Notes"))
        assertEquals("Notes", PluginLogic.validTab("Bogus", built, listOf("crm"), "Notes"))
        assertEquals("Notes", PluginLogic.validTab(null, built, listOf("crm"), "Notes"))
    }

    @Test fun aSavedNodeTabOpensSettings() {
        val built = listOf("Notes", "Settings")
        assertEquals("Settings", PluginLogic.validTab("Node", built, emptyList(), "Notes"))
        assertEquals("Settings", PluginLogic.validTab("Settings", built, emptyList(), "Notes"))
        assertEquals("Notes", PluginLogic.validTab("plugin:Node", built, emptyList(), "Notes"))
    }

    @Test fun fullUrlStaysOnTheNode() {
        assertEquals("https://n.example:8443/p/crm/?k=1", PluginLogic.fullUrl("https://n.example:8443/", "/p/crm/?k=1"))
        assertEquals("https://n.example/p", PluginLogic.fullUrl("https://n.example", "p"))
        assertNull(PluginLogic.fullUrl("https://n.example", "https://evil.example/x"))
        assertNull(PluginLogic.fullUrl("https://n.example", "//evil.example/x"))
        assertNull(PluginLogic.fullUrl("https://n.example", ""))
    }

    @Test fun passExpiredCodes() {
        assertTrue(PluginLogic.passExpired(401))
        assertTrue(PluginLogic.passExpired(404))
        assertFalse(PluginLogic.passExpired(500))
        assertFalse(PluginLogic.passExpired(200))
    }

    @Test fun externalSchemes() {
        assertTrue(PluginLogic.externalAllowed("https://a.com/x"))
        assertTrue(PluginLogic.externalAllowed("mailto:a@b.com"))
        assertFalse(PluginLogic.externalAllowed("javascript:alert(1)"))
        assertFalse(PluginLogic.externalAllowed("intent://x#Intent;end"))
        assertFalse(PluginLogic.externalAllowed("file:///etc/passwd"))
    }

    @Test fun thePluginViewStaysOnPluginPages() {
        val base = "https://her.example.org:9443"
        assertTrue(PluginLogic.insidePlugin("https://her.example.org:9443/app/p/abc/api/tarjetas", base))
        assertFalse(PluginLogic.insidePlugin("https://her.example.org:9443/app/ui/", base))
        assertFalse(PluginLogic.insidePlugin("https://her.example.org/app/p/abc/", base))
        assertFalse(PluginLogic.insidePlugin("https://evil.example.org:9443/app/p/abc/", base))
    }

    @Test fun sameOriginDecidesWhatStaysInTheWebView() {
        val base = "https://n.example:8443"
        assertTrue(sameOrigin("https://n.example:8443/p/crm/x", base))
        assertTrue(sameOrigin("https://N.EXAMPLE:8443/", base))
        assertFalse(sameOrigin("https://n.example/p", base))
        assertFalse(sameOrigin("http://n.example:8443/p", base))
        assertFalse(sameOrigin("https://other.example:8443/p", base))
    }
}
