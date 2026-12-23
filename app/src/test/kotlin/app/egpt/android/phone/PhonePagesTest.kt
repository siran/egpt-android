package app.egpt.android.phone

import app.egpt.android.phone.PhonePages.Open
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhonePagesTest {
    private fun parse(vararg kv: Pair<String, Any?>) = PhonePages.parse(mapOf(*kv))

    @Test fun aWhitelistedPage() {
        assertEquals(Open.Page("wifi", null), parse("page" to "wifi"))
        assertEquals(Open.Page("app_permissions", "com.example.fake"), parse("page" to "app_permissions", "package" to "com.example.fake"))
        assertEquals(Open.Page("notifications", null), parse("page" to "notifications"))
    }

    @Test fun anAppByNameOrPackage() {
        assertEquals(Open.App("Fake Maps"), parse("app" to " Fake Maps "))
        assertEquals(Open.App("com.example.fake"), parse("app" to "com.example.fake"))
    }

    @Test fun nothingOutsideTheWhitelist() {
        assertTrue((parse("page" to "root_shell") as Open.Err).message.contains("unknown page"))
        assertTrue(parse("page" to "wifi", "app" to "x") is Open.Err)
        assertTrue(parse() is Open.Err)
        assertTrue(parse("page" to "wifi", "package" to "com.example.fake") is Open.Err)
        assertTrue(parse("page" to "app_permissions", "package" to "not a package; rm") is Open.Err)
        assertTrue(parse("page" to "app_permissions", "package" to "../../etc") is Open.Err)
        assertTrue(parse("app" to "x".repeat(101)) is Open.Err)
    }

    @Test fun packageNames() {
        assertTrue(PhonePages.isPackage("com.example.fake_app2"))
        assertTrue(!PhonePages.isPackage("single"))
        assertTrue(!PhonePages.isPackage("com..x"))
        assertTrue(!PhonePages.isPackage("com.example.fake/Activity"))
    }

    @Test fun recipePagesAndKnownFixPagesAreInTheList() {
        val all = PhonePages.IDS.toSet()
        assertEquals(PhonePages.IDS.size, all.size)
        ScreenLogic.RECIPES.flatMap { it.steps }.filterIsInstance<ScreenLogic.Step.Open>().mapNotNull { it.page }.forEach { assertTrue(it, it in all) }
        listOf("storage", "battery", "wifi", "network", "about", "location", "airplane", "sound", "date", "security", "developer", "battery_saver",
            "notifications", "battery_optimization", "app_permissions", "usage_access", "write_settings", "dnd_access", "accessibility").forEach { assertTrue(it, it in all) }
    }
}
