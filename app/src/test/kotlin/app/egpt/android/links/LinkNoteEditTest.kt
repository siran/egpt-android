package app.egpt.android.links

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkNoteEditTest {
    private val utc = ZoneId.of("UTC")
    private val day1 = "links-2026-12-17"
    private val day2 = "links-2026-12-18"
    private val h1 = "# Links 2026-12-17\n"
    private val h2 = "# Links 2026-12-18\n"
    private val url = "https://example.com/page"

    @Test fun noEntryNoTarget() {
        assertNull(LinkNoteEdit.target(listOf(day1 to h1 + "- 09:05 https://other.example/\n"), url, utc))
        assertNull(LinkNoteEdit.target(listOf("not-links" to "- 09:05 $url\n"), url, utc))
    }

    @Test fun aLinkSharedOnceHasItsOneEntry() {
        val t = LinkNoteEdit.target(listOf(day1 to h1 + "- 09:05 $url (via Chrome)\n"), url, utc)!!
        assertEquals(listOf(day1), t.noteIds)
        assertEquals(LocalTime.of(9, 5), t.time)
        assertEquals(url, t.url)
        assertNull(t.current)
    }

    @Test fun theNewestEntryWithANoteIsEdited() {
        val d1 = h1 + "- 09:05 $url\n  - note: older note\n"
        val d2 = h2 + "- 11:30 $url\n"
        val t = LinkNoteEdit.target(listOf(day2 to d2, day1 to d1), url, utc)!!
        assertEquals(listOf(day1), t.noteIds)
        assertEquals("older note", t.current)
    }

    @Test fun withNoNoteAnywhereTheNewestEntryIsEdited() {
        val t = LinkNoteEdit.target(listOf(day1 to h1 + "- 09:05 $url\n", day2 to h2 + "- 11:30 $url\n"), url, utc)!!
        assertEquals(listOf(day2), t.noteIds)
        assertEquals(LocalTime.of(11, 30), t.time)
    }

    @Test fun withSeveralNotesTheNewestNoteIsEdited() {
        val d1 = h1 + "- 09:05 $url\n  - note: one\n"
        val d2 = h2 + "- 11:30 $url\n  - note: two\n"
        assertEquals("two", LinkNoteEdit.target(listOf(day1 to d1, day2 to d2), url, utc)!!.current)
    }

    @Test fun aConflictCopyOfTheDayIsWrittenToo() {
        val copy = "$day1-conflict-phone-1766400000000"
        val main = h1 + "- 09:05 $url\n"
        val withNote = h1 + "- 09:05 $url\n  - note: from the copy\n"
        val t = LinkNoteEdit.target(listOf(day1 to main, copy to withNote), url, utc)!!
        assertEquals(listOf(day1, copy), t.noteIds)
        assertEquals("from the copy", t.current)
    }

    @Test fun theLineIsFoundByItsClockTimeWhateverTheZone() {
        val t = LinkNoteEdit.target(listOf(day1 to h1 + "- 02:30 $url\n"), url, ZoneId.of("America/New_York"))!!
        assertEquals(LocalTime.of(2, 30), t.time)
        val body = LinksLog.setNote(h1 + "- 02:30 $url\n", t.time, t.url, "hello")
        assertEquals(h1 + "- 02:30 $url\n  - note: hello\n", body)
    }

    @Test fun anEmptyNoteRemovesIt() {
        val body = h1 + "- 09:05 $url\n  - note: gone\n  - title: T\n"
        assertEquals(h1 + "- 09:05 $url\n  - title: T\n", LinksLog.setNote(body, LocalTime.of(9, 5), url, "  "))
    }
}
