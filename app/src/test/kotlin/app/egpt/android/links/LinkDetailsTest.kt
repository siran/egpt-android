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
  - sent: 2026-12-19 23:25 · Dando · whatsapp
  - sent: 2026-12-19 23:31 · HFM · whatsapp
  - got: 2026-12-18 10:02 · Ana · HFM · telegram
  - colour: red
- 23:40 https://b.com/
"""

    @Test fun parsesDetails() {
        val e = LinksLog.parse(id, node, utc)
        assertEquals(2, e.size)
        assertEquals("Name of the video · Channel", e[0].title)
        assertEquals(listOf("Dando · whatsapp", "HFM · whatsapp"), e[0].sent.map { it.rest })
        assertEquals(listOf("Ana · HFM · telegram"), e[0].got.map { it.rest })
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
        assertEquals("Dando (WhatsApp, 23:25) · HFM (WhatsApp, 23:31)", LinkDisplay.sentText(e, utc))
        assertEquals("Ana in HFM (Telegram, Dec 18)", LinkDisplay.gotText(e, utc))
        assertNull(LinkDisplay.sentText(LinksLog.parse(id, node, utc)[1], utc))
        assertEquals("WhatsApp", LinkDisplay.network("whatsapp"))
        assertEquals("Signal", LinkDisplay.network("SIGNAL"))
        assertEquals("Matrix", LinkDisplay.network("matrix"))
    }

    @Test fun searchIgnoresCaseAndAccents() {
        val e = LinksLog.parse(id, node.replace("Dando", "José"), utc)[0]
        assertTrue(LinkDisplay.matches(e, "jose"))
        assertTrue(LinkDisplay.matches(e, "CHANNEL video"))
        assertTrue(LinkDisplay.matches(e, "youtube.com"))
        assertTrue(LinkDisplay.matches(e, "ana"))
        assertTrue(LinkDisplay.matches(e, ""))
        assertFalse(LinkDisplay.matches(e, "whatsapp")) // networks are not searched
        assertFalse(LinkDisplay.matches(e, "zzz"))
    }
}
