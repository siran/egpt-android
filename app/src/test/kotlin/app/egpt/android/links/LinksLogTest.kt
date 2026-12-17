package app.egpt.android.links

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksLogTest {
    private val d = LocalDate.of(2026, 12, 17)
    private val utc = ZoneId.of("UTC")

    @Test fun appendCreatesHeaderThenAddsLines() {
        val a = LinksLog.append(null, d, LocalTime.of(9, 5), "https://a.com/", "Chrome")
        assertEquals("# Links 2026-12-17\n- 09:05 https://a.com/ (via Chrome)\n", a)
        val b = LinksLog.append(a, d, LocalTime.of(14, 30), "https://b.com/x", null)
        assertEquals(a + "- 14:30 https://b.com/x\n", b)
    }

    @Test fun parseRoundTrips() {
        var t: String? = null
        t = LinksLog.append(t, d, LocalTime.of(9, 5), "https://a.com/", "Chrome")
        t = LinksLog.append(t, d, LocalTime.of(14, 30), "https://b.com/x", null)
        val e = LinksLog.parse("links-2026-12-17", t, utc)
        assertEquals(listOf("https://a.com/", "https://b.com/x"), e.map { it.url })
        assertEquals(listOf("Chrome", null), e.map { it.source })
        assertEquals(1797498300000L, e[0].ts)
    }

    @Test fun allEntriesNewestFirstAndDeduped() {
        val a = LinksLog.append(null, d, LocalTime.of(9, 5), "https://a.com/", null)
        val b = LinksLog.append(null, d.plusDays(1), LocalTime.of(8, 0), "https://b.com/", null)
        val all = LinksLog.allEntries(listOf("links-2026-12-17" to a, "links-2026-12-17-conflict-x-1" to a, "links-2026-12-18" to b), utc)
        assertEquals(listOf("https://b.com/", "https://a.com/"), all.map { it.url })
    }

    @Test fun idRecognition() {
        assertEquals("links-2026-12-17", LinksLog.noteId(d))
        assertTrue(LinksLog.isLinksNote("links-2026-12-17-conflict-dev-9"))
        assertNull(LinksLog.dateOfId("links-notadate"))
        assertTrue(!LinksLog.isLinksNote("5f0c2d1e-aaaa"))
    }
}
