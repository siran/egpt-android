package app.egpt.android.links

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkGroupTest {
    private val utc = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 12, 20)

    private fun at(day: Int, h: Int, m: Int) = LocalDateTime.of(2026, 12, day, h, m).atZone(utc).toInstant().toEpochMilli()

    private val day19 = """# Links 2026-12-19
- 23:22 https://youtube.com/watch?v=abc (via YouTube)
  - sent: 2026-12-19 23:25 · Dando · whatsapp.1234
- 23:37 https://youtube.com/watch?v=abc&is=xyz (via Chrome)
  - title: Video · Channel
  - sent: 2026-12-19 23:25 · Dando · whatsapp.1234
  - got: 2026-12-19 23:40 · Ana · Club · telegram
"""
    private val day20 = """# Links 2026-12-20
- 00:10 https://youtube.com/watch?v=abc (via YouTube)
  - sent: 2026-12-20 00:10 · Club · whatsapp.1234
- 00:20 https://other.com/page
"""

    private fun groups() = groupLinks(LinksLog.allEntries(listOf("links-2026-12-19" to day19, "links-2026-12-20" to day20), utc))

    @Test fun threeSharesAreOneRow() {
        val g = groups()
        assertEquals(2, g.size)
        assertEquals("https://other.com/page", g[0].url) // newest time first
        val v = g[1]
        assertEquals("https://youtube.com/watch?v=abc", v.url) // the old parameter is gone
        assertEquals(at(20, 0, 10), v.ts)
        assertEquals(
            listOf(LinkShare(at(20, 0, 10), "YouTube"), LinkShare(at(19, 23, 37), "Chrome"), LinkShare(at(19, 23, 22), "YouTube")),
            v.shares
        )
    }

    @Test fun titleComesFromAnOlderShare() {
        val v = groups()[1]
        assertEquals("Video · Channel", v.title)
        assertNull(groups()[0].title)
    }

    @Test fun marksAreUnitedWithoutRepeatsNewestFirst() {
        val v = groups()[1]
        assertEquals(listOf("Club · whatsapp.1234", "Dando · whatsapp.1234"), v.sent.map { it.rest })
        assertEquals(listOf("Ana · Club · telegram"), v.got.map { it.rest })
    }

    @Test fun differentUrlsStayApart() {
        val e = listOf(LinkEntry("https://a.com/x", 1, null), LinkEntry("https://a.com/y", 2, null))
        assertEquals(listOf("https://a.com/y", "https://a.com/x"), groupLinks(e).map { it.url })
        assertTrue(groupLinks(emptyList()).isEmpty())
    }

    private fun g(
        shares: List<LinkShare> = listOf(LinkShare(at(20, 0, 10), "YouTube")),
        sent: List<String> = emptyList(),
        got: List<String> = emptyList(),
        url: String = "https://www.example.com/x?y=1"
    ) = LinkGroup(url, shares.first().ts, emptyList(), shares, sent.map { LinkMark(1, it) }, got.map { LinkMark(1, it) })

    private fun line(x: LinkGroup) = LinkDisplay.foldedLine(x, utc, today)

    @Test fun foldedLineTimeToday() = assertEquals("YouTube · 00:10", line(g()))

    @Test fun foldedLineOtherDay() =
        assertEquals("YouTube · Dec 19", line(g(shares = listOf(LinkShare(at(19, 23, 22), "YouTube")))))

    @Test fun foldedLineCountsShares() {
        val s = listOf(LinkShare(at(20, 0, 10), "YouTube"), LinkShare(at(19, 23, 37), "Chrome"), LinkShare(at(19, 23, 22), "YouTube"))
        assertEquals("YouTube · 00:10 · ×3", line(g(shares = s)))
    }

    @Test fun foldedLineWithoutAppUsesTheSite() = assertEquals("example.com · 00:10", line(g(shares = listOf(LinkShare(at(20, 0, 10), null)))))

    @Test fun foldedLineSentGotBothNone() {
        assertEquals("YouTube · 00:10 · → Dando", line(g(sent = listOf("Dando · whatsapp.1"))))
        assertEquals("YouTube · 00:10 · ← Ana", line(g(got = listOf("Ana · Club · telegram"))))
        assertEquals("YouTube · 00:10 · → Dando · ← Ana", line(g(sent = listOf("Dando · whatsapp.1"), got = listOf("Ana · Club · telegram"))))
    }

    @Test fun foldedLineMoreThanOne() {
        val sent = listOf("Dando · whatsapp.1", "Club · whatsapp.1", "Other · signal", "Dando · whatsapp.1")
        assertEquals("YouTube · 00:10 · → Dando +2", line(g(sent = sent)))
        assertEquals("YouTube · 00:10 · ← Ana +1", line(g(got = listOf("Ana · A · telegram", "Bo · A · telegram"))))
    }

    @Test fun labelAndLines() {
        val v = groups()[1]
        assertEquals("Video · Channel", LinkDisplay.label(v))
        assertEquals("youtube.com/other", LinkDisplay.label(g(url = "https://youtube.com/other")))
        assertEquals(listOf("Dec 20, 00:10 · YouTube", "Dec 19, 23:37 · Chrome", "Dec 19, 23:22 · YouTube"), LinkDisplay.shareLines(v, utc))
        assertEquals(listOf("Club (WhatsApp, Dec 20, 00:10)", "Dando (WhatsApp, Dec 19, 23:25)"), LinkDisplay.sentLines(v, utc))
        assertEquals(listOf("Ana in Club (Telegram, Dec 19, 23:40)"), LinkDisplay.gotLines(v, utc))
    }

    @Test fun networkNameDropsTheAccount() {
        assertEquals("WhatsApp", LinkDisplay.network("whatsapp.5551234"))
        assertEquals("WhatsApp", LinkDisplay.network("WhatsApp"))
        assertEquals("Telegram", LinkDisplay.network("telegram.abc"))
        assertEquals("Matrix", LinkDisplay.network("matrix"))
    }

    @Test fun searchFindsAGroupByAnyShare() {
        val v = groups()[1]
        assertTrue(LinkDisplay.matches(v, "channel")) // title of an older share
        assertTrue(LinkDisplay.matches(v, "dando"))   // mark of an older share
        assertTrue(LinkDisplay.matches(v, "ana club"))
        assertTrue(LinkDisplay.matches(v, "youtube.com"))
        assertTrue(LinkDisplay.matches(v, ""))
        assertFalse(LinkDisplay.matches(v, "whatsapp"))
        assertFalse(LinkDisplay.matches(v, "zzz"))
    }
}
