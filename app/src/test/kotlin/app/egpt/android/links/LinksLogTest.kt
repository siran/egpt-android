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

    @Test fun parseReadsWhatAppendWroteForAwkwardUrlsAndSources() {
        val urls = listOf("https://en.wikipedia.org/wiki/Foo_(bar)", "https://a.com/x?q=(1)&r=2", "https://b.com/(")
        val sources = listOf("Chrome (beta)", "A)B", "(via x)", null)
        var t: String? = null
        var n = 0
        for (u in urls) for (s in sources) { t = LinksLog.append(t, d, LocalTime.of(9, n++ % 60), u, s) }
        val e = LinksLog.parse("links-2026-12-17", t!!, utc)
        assertEquals(urls.size * sources.size, e.size)
        assertEquals(urls.flatMap { u -> sources.map { u } }, e.map { it.url })
        assertEquals(urls.flatMap { sources.map { s -> s?.trim() } }, e.map { it.source })
    }

    @Test fun lineSeparatorsInSourceOrUrlCannotBreakTheLine() {
        val t = LinksLog.append(null, d, LocalTime.of(9, 5), "https://a.com/x\u2028y", "Fo\u0085o\nbar")
        val e = LinksLog.parse("links-2026-12-17", t, utc)
        assertEquals(1, e.size)
        assertEquals("https://a.com/xy", e[0].url)
        assertEquals("Fo o bar", e[0].source)
    }

    @Test fun appendAllAddsEachLinkAndSkipsTheSameShareHandledTwice() {
        val once = LinksLog.appendAll(null, d, LocalTime.of(9, 5), listOf("https://a.com/", "https://b.com/", "https://a.com/"), "Chrome")
        assertEquals("# Links 2026-12-17\n- 09:05 https://a.com/ (via Chrome)\n- 09:05 https://b.com/ (via Chrome)\n", once)
        assertEquals(once, LinksLog.appendAll(once, d, LocalTime.of(9, 5), listOf("https://a.com/", "https://b.com/"), "Chrome"))
        val later = LinksLog.appendAll(once, d, LocalTime.of(9, 6), listOf("https://a.com/"), null)
        assertEquals(once + "- 09:06 https://a.com/\n", later)
    }

    @Test fun appendAllOnNoNoteStartsAFreshNote() {
        assertEquals("# Links 2026-12-17\n- 09:05 https://a.com/\n", LinksLog.appendAll(null, d, LocalTime.of(9, 5), listOf("https://a.com/"), null))
    }

    @Test fun lineIsWrittenWithAsciiDigitsInAnyLocale() {
        val old = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG-u-nu-arab"))
            val t = LinksLog.append(null, d, LocalTime.of(9, 5), "https://a.com/", null)
            assertEquals(1, LinksLog.parse("links-2026-12-17", t, utc).size)
        } finally {
            java.util.Locale.setDefault(old)
        }
    }

    private val h = "# Links 2026-12-17\n"
    private val a = "- 09:05 https://a.com/ (via Chrome)\n"
    private val b = "- 10:00 https://b.com/\n"

    @Test fun mergeWithoutBaseOnlyAddsAMissingNote() {
        val node = h + a + "  - title: A\n"
        val phone = h + a + "  - note: mine\n"
        assertEquals(h + a + "  - note: mine\n  - title: A\n", LinksLog.merge(node, phone))
        // both have one: the node's stays, as before
        assertEquals(h + a + "  - note: theirs\n", LinksLog.merge(h + a + "  - note: theirs\n", h + a + "  - note: mine\n"))
    }

    @Test fun aNoteEditedOnThePhoneSurvivesTheNodeAddingATitle() {
        val base = h + a + "  - note: old\n"
        val phone = h + a + "  - note: new\n"
        val node = h + a + "  - note: old\n  - title: A\n"
        assertEquals(h + a + "  - note: new\n  - title: A\n", LinksLog.merge(node, phone, base))
    }

    @Test fun aNoteRemovedOnThePhoneStaysRemoved() {
        val base = h + a + "  - note: old\n"
        val phone = h + a
        val node = h + a + "  - note: old\n  - title: A\n"
        assertEquals(h + a + "  - title: A\n", LinksLog.merge(node, phone, base))
    }

    @Test fun aNoteAddedOnThePhoneIsPutUnderTheLink() {
        val base = h + a
        val phone = h + a + "  - note: new\n"
        val node = h + a + "  - title: A\n" + b
        assertEquals(h + a + "  - note: new\n  - title: A\n" + b, LinksLog.merge(node, phone, base))
    }

    @Test fun whenBothChangedTheNoteTheNodesTextIsKeptBelowThePhones() {
        val base = h + a + "  - note: old\n"
        val phone = h + a + "  - note: phone\n"
        val node = h + a + "  - note: node\n"
        val m = LinksLog.merge(node, phone, base)
        assertEquals(h + a + "  - note: phone\n  - note: node\n", m)
        assertEquals("phone", LinksLog.parse("links-2026-12-17", m, utc)[0].note)
    }

    @Test fun aNoteTheNodeChangedAndThePhoneDidNotIsTheNodes() {
        val base = h + a + "  - note: old\n"
        assertEquals(h + a + "  - note: node\n", LinksLog.merge(h + a + "  - note: node\n", base, base))
    }

    @Test fun mergeWithBaseIsStable() {
        val base = h + a + "  - note: old\n"
        val phone = h + a + "  - note: new\n" + b
        val node = h + a + "  - note: old\n  - title: A\n"
        val once = LinksLog.merge(node, phone, base)
        assertEquals(once, LinksLog.merge(once, phone, base))
    }

    @Test fun parseTimedKeepsTheClockTimeOfTheLine() {
        val t = LinksLog.parseTimed("links-2026-12-17", h + a + b, utc)
        assertEquals(listOf(LocalTime.of(9, 5), LocalTime.of(10, 0)), t.map { it.time })
    }
}
