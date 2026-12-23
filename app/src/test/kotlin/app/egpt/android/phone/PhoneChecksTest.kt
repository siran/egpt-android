package app.egpt.android.phone

import app.egpt.android.phone.PhoneChecks.Facts
import app.egpt.android.phone.PhoneChecks.Level
import java.io.File
import java.time.LocalDate
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class PhoneChecksTest {
    private val today = LocalDate.of(2026, 12, 23)
    private val gb = 1024L * 1024 * 1024
    private val ownFine = PhoneChecks.Own(
        notificationsAllowed = true, batteryExempt = true, mirrorOn = false, listenerGranted = true,
        locationOn = false, locationPermission = true, locationAlways = true, cameraOn = false, photoAccess = true, photoLocation = true,
        usageAccess = true, writeSettings = true, dndAccess = true, screenService = true
    )

    private fun facts(
        free: Long? = 100 * gb, total: Long? = 256 * gb, battery: PhoneChecks.Battery? = PhoneChecks.Battery(80, false, "good", 30.0, 200),
        net: PhoneChecks.Net? = PhoneChecks.Net("wifi", true, false), patch: String? = "2026-11-01", locationOn: Boolean? = true,
        airplane: Boolean? = false, ringer: String? = "normal", dnd: String? = "off", autoTime: Boolean? = true, screenLock: Boolean? = true,
        dev: Boolean? = false, usb: Boolean? = false, saver: Boolean? = false, own: PhoneChecks.Own = ownFine,
        camera: CameraDiagnosis.Verdict? = null, lowMemory: Boolean? = false
    ) = Facts(free, total, battery, 4 * gb, 8 * gb, lowMemory, net, "15", 35, patch, today, locationOn, airplane, ringer, dnd, autoTime, screenLock, dev, usb, saver, own, camera)

    private fun find(f: Facts, id: String) = PhoneChecks.findings(f).firstOrNull { it.id == id }

    @Test fun aHealthyPhoneHasNoProblemsOrNotices() {
        val all = PhoneChecks.findings(facts())
        assertTrue(all.toString(), all.none { it.level != Level.OK })
        assertTrue(all.any { it.id == "android" })
    }

    @Test fun storageLevels() {
        assertEquals(Level.OK, find(facts(), "storage")!!.level)
        assertEquals(Level.NOTICE, find(facts(free = 30 * gb), "storage")!!.level)
        assertEquals(Level.PROBLEM, find(facts(free = 8 * gb), "storage")!!.level)
        assertEquals(Level.PROBLEM, find(facts(free = gb / 2, total = 8 * gb), "storage")!!.level)
        assertEquals("storage", find(facts(free = 8 * gb), "storage")!!.fix)
        assertNull(find(facts(free = null), "storage"))
    }

    @Test fun batteryLevelsDependOnCharging() {
        assertEquals(Level.PROBLEM, find(facts(battery = PhoneChecks.Battery(4, false, "good", 30.0, null)), "battery")!!.level)
        assertEquals(Level.NOTICE, find(facts(battery = PhoneChecks.Battery(12, false, "good", 30.0, null)), "battery")!!.level)
        assertEquals(Level.OK, find(facts(battery = PhoneChecks.Battery(12, true, "good", 30.0, null)), "battery")!!.level)
        assertEquals(Level.PROBLEM, find(facts(battery = PhoneChecks.Battery(80, false, "overheat", 30.0, null)), "battery_health")!!.level)
        assertEquals(Level.NOTICE, find(facts(battery = PhoneChecks.Battery(80, false, "cold", 5.0, null)), "battery_health")!!.level)
        assertEquals(Level.PROBLEM, find(facts(battery = PhoneChecks.Battery(80, false, "good", 51.0, null)), "battery_temp")!!.level)
        assertEquals(Level.NOTICE, find(facts(battery = PhoneChecks.Battery(80, false, "good", 43.0, null)), "battery_temp")!!.level)
        assertNull(find(facts(battery = PhoneChecks.Battery(80, false, null, null, null)), "battery_temp"))
        assertNull(find(facts(battery = PhoneChecks.Battery(80, false, "good", 30.0, null)), "battery_cycles"))
    }

    @Test fun networkNoneUnvalidatedAndVpn() {
        assertEquals(Level.PROBLEM, find(facts(net = PhoneChecks.Net("none", null, false)), "network")!!.level)
        assertEquals(Level.PROBLEM, find(facts(net = PhoneChecks.Net("wifi", false, false)), "network")!!.level)
        assertEquals("Connected by wifi with working internet.", find(facts(), "network")!!.text)
        assertNull(find(facts(), "vpn"))
        assertEquals("A VPN is on.", find(facts(net = PhoneChecks.Net("cellular", true, true)), "vpn")!!.text)
    }

    @Test fun patchAge() {
        assertEquals(52L, PhoneChecks.patchAgeDays("2026-11-01", today))
        assertNull(PhoneChecks.patchAgeDays("not a date", today))
        assertNull(PhoneChecks.patchAgeDays(null, today))
        assertEquals(Level.OK, find(facts(patch = "2026-11-01"), "security_patch")!!.level)
        assertEquals(Level.NOTICE, find(facts(patch = "2026-06-01"), "security_patch")!!.level)
        assertEquals(Level.PROBLEM, find(facts(patch = "2025-12-01"), "security_patch")!!.level)
        assertEquals("about", find(facts(patch = "2025-12-01"), "security_patch")!!.fix)
        assertNull(find(facts(patch = null), "security_patch"))
    }

    @Test fun settingsThatNeedAttentionPointToTheirPage() {
        assertEquals("location", find(facts(locationOn = false), "location")!!.fix)
        assertEquals("airplane", find(facts(airplane = true), "airplane")!!.fix)
        assertEquals("sound", find(facts(ringer = "silent"), "ringer")!!.fix)
        assertEquals("sound", find(facts(dnd = "priority"), "dnd")!!.fix)
        assertEquals("date", find(facts(autoTime = false), "auto_time")!!.fix)
        assertEquals(Level.PROBLEM, find(facts(screenLock = false), "screen_lock")!!.level)
        assertEquals("security", find(facts(screenLock = false), "screen_lock")!!.fix)
        assertEquals("developer", find(facts(dev = true), "developer")!!.fix)
        assertEquals("developer", find(facts(usb = true), "usb_debugging")!!.fix)
        assertEquals("battery_saver", find(facts(saver = true), "battery_saver")!!.fix)
        assertEquals(Level.OK, find(facts(dev = false), "developer")!!.level)
    }

    @Test fun ownStateAndWhatTheSwitchesNeed() {
        assertEquals("notifications", find(facts(own = ownFine.copy(notificationsAllowed = false)), "own_notifications")!!.fix)
        assertEquals("battery_optimization", find(facts(own = ownFine.copy(batteryExempt = false)), "own_battery")!!.fix)
        val missing = find(facts(own = ownFine.copy(mirrorOn = true, listenerGranted = false, locationOn = true, locationAlways = false)), "own_missing")!!
        assertTrue(missing.text, missing.text.contains("notification access") && missing.text.contains("location all the time"))
        assertEquals("app_permissions", missing.fix)
        assertNull(find(facts(), "own_missing"))
        assertEquals("usage_access", find(facts(own = ownFine.copy(usageAccess = false)), "own_access")!!.fix)
        assertEquals("accessibility", find(facts(own = ownFine.copy(screenService = false)), "own_access")!!.fix)
        assertNull(find(facts(), "own_access"))
    }

    @Test fun cameraCheckIsOneFindingFromItsVerdict() {
        assertNull(find(facts(), "camera"))
        assertEquals(Level.OK, find(facts(camera = CameraDiagnosis.Verdict.PHOTOS_HAVE_GPS), "camera")!!.level)
        val bad = find(facts(camera = CameraDiagnosis.Verdict.LOCATION_OFF), "camera")!!
        assertEquals(Level.PROBLEM, bad.level)
        assertEquals("location", bad.fix)
        assertTrue(bad.text.contains(CameraDiagnosis.summary(CameraDiagnosis.Verdict.LOCATION_OFF)))
        assertEquals(Level.NOTICE, find(facts(camera = CameraDiagnosis.Verdict.NO_PHOTOS), "camera")!!.level)
    }

    @Test fun problemsComeFirstThenNoticesThenFine() {
        val f = PhoneChecks.findings(facts(free = 5 * gb, locationOn = false, screenLock = false))
        val levels = f.map { it.level.ordinal }
        assertEquals(levels.sortedDescending(), levels)
        assertEquals(Level.PROBLEM, f.first().level)
        assertEquals(Level.OK, f.last().level)
    }

    @Test fun jsonHasIdLevelTextAndFix() {
        val j = find(facts(locationOn = false), "location")!!.json()
        assertEquals("location", j["id"]); assertEquals("notice", j["level"]); assertEquals("location", j["fix_page"])
        assertTrue((j["text"] as String).isNotEmpty())
        assertTrue(!find(facts(), "location")!!.json().containsKey("fix_page"))
    }

    @Test fun noFindingCarriesANameAnAddressOrACoordinate() {
        val text = PhoneChecks.findings(facts(net = PhoneChecks.Net("wifi", false, true), screenLock = false)).joinToString(" ") { it.text }
        assertTrue(!Regex("\\d+\\.\\d+\\.\\d+\\.\\d+").containsMatchIn(text))
    }

    @Test fun everyFixPageExists() {
        val worst = facts(
            free = gb / 2, battery = PhoneChecks.Battery(3, false, "dead", 55.0, 2000), net = PhoneChecks.Net("wifi", false, true), patch = "2024-01-01",
            locationOn = false, airplane = true, ringer = "silent", dnd = "total", autoTime = false, screenLock = false, dev = true, usb = true, saver = true,
            own = ownFine.copy(notificationsAllowed = false, batteryExempt = false, mirrorOn = true, listenerGranted = false, usageAccess = false),
            camera = CameraDiagnosis.Verdict.NO_PHOTO_ACCESS, lowMemory = true
        )
        PhoneChecks.findings(worst).mapNotNull { it.fix }.forEach { assertTrue(it, it in PhonePages.IDS) }
    }

    // ---- the sentences exist in both languages, with the same placeholders ----

    private fun strings(dir: String): Map<String, String> {
        val f = File("src/main/res/$dir/strings.xml").let { if (it.exists()) it else File("app/src/main/res/$dir/strings.xml") }
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
        val nodes = doc.getElementsByTagName("string")
        return (0 until nodes.length).associate { (nodes.item(it) as Element).getAttribute("name") to nodes.item(it).textContent }
    }

    private fun placeholders(s: String) = Regex("%\\d\\$[sd]").findAll(s).map { it.value }.sorted().toList()

    @Test fun everyCodeHasAnEnglishAndASpanishSentenceWithTheSameArguments() {
        val en = strings("values")
        val es = strings("values-es")
        for ((code, text) in PhoneChecks.TEXT) {
            val key = "chk_" + code.replace('.', '_')
            assertTrue("missing $key in English", key in en)
            assertTrue("missing $key in Spanish", key in es)
            val args = Regex("%s").findAll(text).count()
            assertEquals("$key placeholders", (1..args).map { "%$it\$s" }, placeholders(en.getValue(key)))
            assertEquals("$key placeholders (es)", placeholders(en.getValue(key)), placeholders(es.getValue(key)))
        }
    }

    @Test fun everyEmittedCodeIsInTheTextTable() {
        val worst = PhoneChecks.findings(facts(free = gb / 2, camera = CameraDiagnosis.Verdict.LAST_PHOTO_NO_GPS, net = PhoneChecks.Net("none", null, null)))
        worst.forEach { assertTrue(it.code, it.code in PhoneChecks.TEXT) }
    }
}
