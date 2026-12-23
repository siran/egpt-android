package app.egpt.android.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppsLogicTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L
    private fun app(
        pkg: String, size: Long? = 100L shl 20, last: Long? = now - day, screen: Long? = 0, perms: Set<String> = emptySet(), roles: Set<String> = emptySet(), apk: Boolean = false
    ) = AppsLogic.App(pkg, pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }, size, apk, last, screen, perms, roles)

    private val apps = listOf(
        app("com.example.big", size = 900L shl 20, last = now - 2 * day, screen = 3_600_000, perms = setOf("camera", "location")),
        app("com.example.small", size = 5L shl 20, last = 0, screen = 0),
        app("com.example.stale", size = 50L shl 20, last = now - 200 * day, screen = 0, perms = setOf("location", "background_location")),
        app("com.example.busy", size = 60L shl 20, last = now, screen = 7_200_000, roles = setOf("accessibility")),
        app("com.egpt.own", size = 999L shl 20)
    )

    private fun q(sort: String = "size", n: Int = 20, f: String? = null) = AppsLogic.Query(sort, n, f)

    @Test fun argumentsAndTheirDefaults() {
        assertEquals(AppsLogic.Query("size", 20, null), AppsLogic.parse(emptyMap()).first)
        assertEquals(AppsLogic.Query("unused", 5, "camera"), AppsLogic.parse(mapOf("sort" to "Unused", "n" to 5, "permission" to "camera")).first)
        assertTrue(AppsLogic.parse(mapOf("sort" to "alphabet")).second!!.contains("size|unused|used"))
        assertTrue(AppsLogic.parse(mapOf("n" to 0)).second!!.contains("1 to 100"))
        assertTrue(AppsLogic.parse(mapOf("n" to 101)).second!!.contains("1 to 100"))
        assertTrue(AppsLogic.parse(mapOf("n" to "ten")).second!!.contains("whole number"))
        assertTrue(AppsLogic.parse(mapOf("permission" to "contacts_all")).second!!.contains("permission"))
        assertEquals(50, AppsLogic.parse(mapOf("n" to 50.0)).first!!.n)
    }

    @Test fun sortBySizeUnusedAndUsed() {
        assertEquals(listOf("big", "busy", "stale", "small"), AppsLogic.select(apps, q("size"), "com.egpt.own").map { it.label.lowercase() })
        assertEquals(listOf("small", "stale", "big", "busy"), AppsLogic.select(apps, q("unused"), "com.egpt.own").map { it.label.lowercase() })
        assertEquals(listOf("busy", "big", "small", "stale"), AppsLogic.select(apps, q("used"), "com.egpt.own").map { it.label.lowercase() })
    }

    @Test fun theOwnAppIsLeftOutAndNCutsTheList() {
        assertTrue(AppsLogic.select(apps, q(), "com.egpt.own").none { it.pkg == "com.egpt.own" })
        assertEquals(2, AppsLogic.select(apps, q(n = 2), "com.egpt.own").size)
    }

    @Test fun filterByPermissionOrRole() {
        assertEquals(setOf("big", "stale"), AppsLogic.select(apps, q(f = "location"), "x").map { it.label.lowercase() }.toSet())
        assertEquals(listOf("stale"), AppsLogic.select(apps, q(f = "background_location"), "x").map { it.label.lowercase() })
        assertEquals(listOf("busy"), AppsLogic.select(apps, q(f = "accessibility"), "x").map { it.label.lowercase() })
        assertTrue(AppsLogic.select(apps, q(f = "sms"), "x").isEmpty())
    }

    @Test fun withoutUsageAccessTheUnknownsSortLastAndAreLeftOutOfTheJson() {
        val blind = listOf(app("com.example.a", last = null, screen = null, size = 10L shl 20, apk = true), app("com.example.b", last = null, screen = null, size = 20L shl 20, apk = true))
        assertEquals(listOf("b", "a"), AppsLogic.select(blind, q("size"), "x").map { it.label.lowercase() })
        val j = AppsLogic.json(blind[0], now)
        assertEquals("apk_only", j["size_kind"])
        assertFalse(j.containsKey("last_used_days")); assertFalse(j.containsKey("screen_min_7d"))
    }

    @Test fun jsonFields() {
        val j = AppsLogic.json(apps[0], now)
        assertEquals("com.example.big", j["package"]); assertEquals(900L, j["size_mb"]); assertEquals(2L, j["last_used_days"]); assertEquals(60L, j["screen_min_7d"])
        assertEquals(listOf("camera", "location"), j["permissions"])
        assertFalse(j.containsKey("roles"))
        assertNull(AppsLogic.json(apps[1], now)["last_used_days"])
        assertTrue(AppsLogic.json(apps[1], now).containsKey("last_used_days"))
    }

    @Test fun theAnswerIsCutToFitTheLimitAndSaysSo() {
        val many = (1..300).map { app("com.example.app$it", size = (it.toLong() shl 20)) }
        val head = mapOf<String, Any?>("sort" to "size", "missing" to emptyList<String>())
        val full = AppsLogic.answer(head, many.take(3), now)
        assertEquals(3, full["shown"]); assertEquals(false, full["truncated"])
        val cut = AppsLogic.answer(head, many, now, limit = 4000)
        assertTrue((cut["shown"] as Int) in 1 until 300)
        assertEquals(true, cut["truncated"])
        assertTrue(JsonText.bytes(cut) <= 4000)
        val big = AppsLogic.answer(head, many, now)
        assertTrue(JsonText.bytes(big) <= AppsLogic.ANSWER_MAX_BYTES)
        assertEquals("size", cut["sort"])
    }
}
