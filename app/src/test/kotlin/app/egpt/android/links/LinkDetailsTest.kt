package app.egpt.android.links

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkDetailsTest {
    private val utc = ZoneId.of("UTC")
    private val d = LocalDate.of(2026, 12, 19)
    private val id = "links-2026-12-19"
    private val node = """# Links 2026-12-19
- 23:22 https://youtube.com/watch?v=abc (via YouTube)
  - title: Name of the video · Channel
  - sent: 2026-12-19 23:25 · Dario · whatsapp
  - sent: 2026-12-19 23:31 · HQX · whatsapp
  - got: 2026-12-18 10:02 · Ada · HQX · telegram
  - colour: red
- 23:40 https://b.com/
"""

    @Test fun parsesDetails() {
        val e = LinksLog.parse(id, node, utc)
        assertEquals(2, e.size)
        assertEquals("Name of the video · Channel", e[0].title)
        assertEquals(listOf("Dario · whatsapp", "HQX · whatsapp"), e[0].sent.map { it.rest })
        assertEquals(listOf("Ada · HQX · telegram"), e[0].got.map { it.rest })
        assertEquals(1797722700000L, e[0].sent[0].at)
        assertEquals("YouTube", e[0].source)
        assertNull(e[1].title)
        assertTrue(e[1].sent.isEmpty())
    }

    @Test fun orphanAndMalformedDetailsAreIgnored() {
        val t = "  - title: Orphan\n# Links\n- 09:00 https://a.com/\n  - sent: not a date · X · y\n  - sent: 2026-12-19 09:01\n  - title:   \n  garbage\n"
        val e = LinksLog.parse(id, t, utc)
        assertEquals(1, e.size)
        assertNull(e[0].title)
        assertTrue(e[0].sent.isEmpty())
    }

    @Test fun oldNotesParseAsBefore() {
        val e = LinksLog.parse(id, "# Links 2026-12-19\n- 09:05 https://a.com/ (via Chrome)\n", utc)
        assertEquals(LinkEntry("https://a.com/", e[0].ts, "Chrome"), e[0])
    }

    @Test fun appendKeepsNodeLinesAndAddsAtTheEnd() {
        val t = LinksLog.append(node, d, LocalTime.of(23, 50), "https://c.com/", null)
        assertEquals(node + "- 23:50 https://c.com/\n", t)
        assertEquals(t, LinksLog.appendAll(t, d, LocalTime.of(23, 50), listOf("https://c.com/"), null))
        val again = LinksLog.appendAll(node, d, LocalTime.of(23, 22), listOf("https://youtube.com/watch?v=abc"), "YouTube")
        assertEquals(node, again)
    }

    @Test fun mergeBothAdded() {
        val phone = "# Links 2026-12-19\n- 23:22 https://youtube.com/watch?v=abc (via YouTube)\n- 23:45 https://p.com/ (via Chrome)\n"
        val m = LinksLog.merge(node, phone)
        assertEquals(node + "- 23:45 https://p.com/ (via Chrome)\n", m)
    }

    @Test fun mergeSameLinkOnBothKeepsNodeDetails() {
        val phone = "# Links 2026-12-19\n- 23:40 https://b.com/ (via X)\n"
        assertEquals(node, LinksLog.merge(node, phone))
    }

    @Test fun mergeIsIdempotentAndLosesNothing() {
        val phone = "# Links 2026-12-19\n- 08:00 https://p1.com/\n- 08:01 https://p2.com/\n  - title: kept\n- 08:00 https://p1.com/\n"
        val m = LinksLog.merge(node, phone)
        assertEquals(m, LinksLog.merge(m, phone))
        assertTrue(m.startsWith(node))
        assertEquals(setOf("https://youtube.com/watch?v=abc", "https://b.com/", "https://p1.com/", "https://p2.com/"),
            LinksLog.parse(id, m, utc).map { it.url }.toSet())
        assertEquals(4, LinksLog.parse(id, m, utc).size)
        assertEquals("kept", LinksLog.parse(id, m, utc)[3].title)
    }

    @Test fun mergeWithEmptyNodeTakesPhone() {
        assertEquals("x\n", LinksLog.merge("", "x\n"))
    }

    @Test fun allEntriesPrefersTheCopyWithDetails() {
        val plain = "# Links 2026-12-19\n- 23:22 https://youtube.com/watch?v=abc\n"
        val all = LinksLog.allEntries(listOf("links-2026-12-19-conflict-x-1" to plain, id to node), utc)
        assertEquals(2, all.size)
        assertEquals("Name of the video · Channel", all.first { it.url.contains("youtube") }.title)
    }

    @Test fun displayText() {
        val e = LinksLog.parse(id, node, utc)[0]
        assertEquals("Dario (WhatsApp, 23:25) · HQX (WhatsApp, 23:31)", LinkDisplay.sentText(e, utc))
        assertEquals("Ada in HQX (Telegram, Dec 18)", LinkDisplay.gotText(e, utc))
        assertNull(LinkDisplay.sentText(LinksLog.parse(id, node, utc)[1], utc))
        assertEquals("WhatsApp", LinkDisplay.network("whatsapp"))
        assertEquals("Signal", LinkDisplay.network("SIGNAL"))
        assertEquals("Matrix", LinkDisplay.network("matrix"))
    }

    @Test fun searchIgnoresCaseAndAccents() {
        val e = LinksLog.parse(id, node.replace("Dario", "Inés"), utc)[0]
        assertTrue(LinkDisplay.matches(e, "ines"))
        assertTrue(LinkDisplay.matches(e, "CHANNEL video"))
        assertTrue(LinkDisplay.matches(e, "youtube.com"))
        assertTrue(LinkDisplay.matches(e, "ada"))
        assertTrue(LinkDisplay.matches(e, ""))
        assertFalse(LinkDisplay.matches(e, "whatsapp")) // networks are not searched
        assertFalse(LinkDisplay.matches(e, "zzz"))
    }

    @Test fun noteRoundTripsUnderItsLink() {
        val t = LinksLog.setNote(node, LocalTime.of(23, 40), "https://b.com/", "for the talk")
        assertEquals(node.replace("- 23:40 https://b.com/\n", "- 23:40 https://b.com/\n  - note: for the talk\n"), t)
        val e = LinksLog.parse(id, t, utc)
        assertEquals("for the talk", e[1].note)
        assertNull(e[0].note)
        assertEquals("Name of the video · Channel", e[0].title)
        assertTrue(e[1].hasDetails)
    }

    @Test fun noteIsAddedAfterTheDetailLinesAndReplacedOnASecondSave() {
        val one = LinksLog.setNote(node, LocalTime.of(23, 22), "https://youtube.com/watch?v=abc", "first")
        assertTrue(one.contains("  - colour: red\n  - note: first\n- 23:40"))
        val two = LinksLog.setNote(one, LocalTime.of(23, 22), "https://youtube.com/watch?v=abc", "second")
        assertEquals("second", LinksLog.parse(id, two, utc)[0].note)
        assertEquals(1, Regex("  - note:").findAll(two).count())
        assertEquals(node, LinksLog.setNote(two, LocalTime.of(23, 22), "https://youtube.com/watch?v=abc", "  "))
    }

    @Test fun noteForAnUnknownLinkChangesNothing() {
        assertEquals(node, LinksLog.setNote(node, LocalTime.of(1, 1), "https://zzz.com/", "x"))
    }

    @Test fun noteKeepsMarkdownCharactersAndNewlines() {
        val raw = "# idea\n- [ ] call *Ada* \\ `x`\n\n  - title: fake\nend: 1"
        val t = LinksLog.setNote(node, LocalTime.of(23, 40), "https://b.com/", raw)
        assertEquals(node.lines().size + 1, t.lines().size) // one extra line: the note stays on one line
        val e = LinksLog.parse(id, t, utc)
        assertEquals(2, e.size)
        assertEquals(raw, e[1].note)
        assertNull(e[1].title)
    }

    @Test fun oldEntriesHaveNoNote() {
        assertTrue(LinksLog.parse(id, node, utc).all { it.note == null })
        assertNull(LinksLog.parse(id, "# Links\n- 09:05 https://a.com/\n  - note:   \n", utc)[0].note)
    }

    @Test fun mergeKeepsAPhoneNoteForALinkTheNodeHasWithoutOne() {
        val phone = "# Links 2026-12-19\n- 23:22 https://youtube.com/watch?v=abc (via YouTube)\n  - note: mine\n"
        val m = LinksLog.merge(node, phone)
        assertEquals("mine", LinksLog.parse(id, m, utc)[0].note)
        assertEquals("Name of the video · Channel", LinksLog.parse(id, m, utc)[0].title)
        assertEquals(m, LinksLog.merge(m, phone))
        val noted = node.replace("  - colour: red", "  - note: node's\n  - colour: red")
        assertEquals("node's", LinksLog.parse(id, LinksLog.merge(noted, phone), utc)[0].note)
    }

    @Test fun notesAreSearchedAndGrouped() {
        val t = LinksLog.setNote(node, LocalTime.of(23, 40), "https://b.com/", "Remember Inés")
        val e = LinksLog.parse(id, t, utc)
        assertTrue(LinkDisplay.matches(e[1], "ines remember"))
        assertFalse(LinkDisplay.matches(e[0], "remember"))
        val g = groupLinks(e).first { it.url.contains("b.com") }
        assertEquals(listOf("Remember Inés"), g.notes)
        assertTrue(LinkDisplay.matches(g, "INES"))
    }
}
