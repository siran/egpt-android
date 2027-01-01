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

    private fun at(day: Int, h: Int, m: Int) = LocalDateTime.of(2026, 12, day, h, m).atZone(utc).toInstant().toEpochMilli()

    private val day19 = """# Links 2026-12-19
- 23:22 https://youtube.com/watch?v=abc (via YouTube)
  - sent: 2026-12-19 23:25 · Dario · whatsapp.1234
- 23:37 https://youtube.com/watch?v=abc&is=xyz (via Chrome)
  - title: Video · Channel
  - sent: 2026-12-19 23:25 · Dario · whatsapp.1234
  - got: 2026-12-19 23:40 · Ada · Cora · telegram
"""
    private val day20 = """# Links 2026-12-20
- 00:10 https://youtube.com/watch?v=abc (via YouTube)
  - sent: 2026-12-20 00:10 · Cora · whatsapp.1234
- 00:20 https://other.com/page
"""

    private fun groups() = groupLinks(LinksLog.allEntries(listOf("links-2026-12-19" to day19, "links-2026-12-20" to day20), utc))

    @Test fun aLinkIsSharedWithItsNotes() {
        val g = groups()[0]
        assertEquals("https://other.com/page", LinkDisplay.shared(g))
        assertEquals("fake soup\nfor lunch\nhttps://other.com/page", LinkDisplay.shared(g.copy(notes = listOf("fake soup", "for lunch", "fake soup"))))
    }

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
        assertEquals(listOf("Cora · whatsapp.1234", "Dario · whatsapp.1234"), v.sent.map { it.rest })
        assertEquals(listOf("Ada · Cora · telegram"), v.got.map { it.rest })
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

    private fun line(x: LinkGroup) = LinkDisplay.foldedLine(x)

    @Test fun foldedLineNamesTheApp() = assertEquals("YouTube", line(g()))

    @Test fun foldedLineCountsShares() {
        val s = listOf(LinkShare(at(20, 0, 10), "YouTube"), LinkShare(at(19, 23, 37), "Chrome"), LinkShare(at(19, 23, 22), "YouTube"))
        assertEquals("YouTube · ×3", line(g(shares = s)))
    }

    @Test fun foldedLineWithoutAppUsesTheSite() = assertEquals("example.com", line(g(shares = listOf(LinkShare(at(20, 0, 10), null)))))

    @Test fun foldedLineSentGotBothNone() {
        assertEquals("YouTube · → Dario", line(g(sent = listOf("Dario · whatsapp.1"))))
        assertEquals("YouTube · ← Ada", line(g(got = listOf("Ada · Cora · telegram"))))
        assertEquals("YouTube · → Dario · ← Ada", line(g(sent = listOf("Dario · whatsapp.1"), got = listOf("Ada · Cora · telegram"))))
    }

    @Test fun foldedLineMoreThanOne() {
        val sent = listOf("Dario · whatsapp.1", "Cora · whatsapp.1", "Other · signal", "Dario · whatsapp.1")
        assertEquals("YouTube · → Dario +2", line(g(sent = sent)))
        assertEquals("YouTube · ← Ada +1", line(g(got = listOf("Ada · A · telegram", "Bo · A · telegram"))))
    }

    @Test fun theTileShowsTheSite() {
        assertTrue(LinkDisplay.isYouTube("https://m.youtube.com/watch?v=x"))
        assertTrue(LinkDisplay.isYouTube("https://youtu.be/x"))
        assertFalse(LinkDisplay.isYouTube("https://notyoutube.com/x"))
        assertEquals("E", LinkDisplay.initial("https://www.example.com/x"))
        assertEquals("?", LinkDisplay.initial(""))
    }

    @Test fun labelAndLines() {
        val v = groups()[1]
        assertEquals("Video · Channel", LinkDisplay.label(v))
        assertEquals("youtube.com/other", LinkDisplay.label(g(url = "https://youtube.com/other")))
        assertEquals(listOf("Dec 20, 00:10 · YouTube", "Dec 19, 23:37 · Chrome", "Dec 19, 23:22 · YouTube"), LinkDisplay.shareLines(v, utc))
        assertEquals(listOf("Cora (WhatsApp, Dec 20, 00:10)", "Dario (WhatsApp, Dec 19, 23:25)"), LinkDisplay.sentLines(v, utc))
        assertEquals(listOf("Ada in Cora (Telegram, Dec 19, 23:40)"), LinkDisplay.gotLines(v, utc))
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
        assertTrue(LinkDisplay.matches(v, "dario"))   // mark of an older share
        assertTrue(LinkDisplay.matches(v, "ada cora"))
        assertTrue(LinkDisplay.matches(v, "youtube.com"))
        assertTrue(LinkDisplay.matches(v, ""))
        assertFalse(LinkDisplay.matches(v, "whatsapp"))
        assertFalse(LinkDisplay.matches(v, "zzz"))
    }
}
