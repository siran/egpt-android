package app.egpt.android.notes

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class DiaryLogicTest {
    private val d = LocalDate.of(2026, 12, 21)

    @Test fun idComesFromTheDateAndReadsBack() {
        assertEquals("diary-2026-12-21", DiaryLogic.noteId(d))
        assertEquals(d, DiaryLogic.dateOfId("diary-2026-12-21"))
        assertEquals(d, DiaryLogic.dateOfId("diary-2026-12-21-conflict-pixel-1797498300000"))
        assertNull(DiaryLogic.dateOfId("links-2026-12-21"))
        assertNull(DiaryLogic.dateOfId("diary-2026-13-40"))
        assertNull(DiaryLogic.dateOfId("diary-today"))
    }

    @Test fun firstSectionMakesTheNote() {
        assertEquals("# 2026-12-21\n\n## 09:05\nbuy bread\n", DiaryLogic.appendSection(null, d, LocalTime.of(9, 5), "buy bread"))
        assertEquals("# 2026-12-21\n\n## 09:05\nbuy bread\n", DiaryLogic.appendSection("  \n", d, LocalTime.of(9, 5), " buy bread \n"))
    }

    @Test fun sectionsFollowEachOtherAndKeepTheUsersOwnText() {
        val a = DiaryLogic.appendSection("# 2026-12-21\n\nwoke up early\n", d, LocalTime.of(9, 5), "one")
        assertEquals("# 2026-12-21\n\nwoke up early\n\n## 09:05\none\n", a)
        assertEquals(a + "\n## 17:30\ntwo\nlines\n", DiaryLogic.appendSection(a, d, LocalTime.of(17, 30), "two\r\nlines"))
    }

    @Test fun theSameSectionAgainIsNotAddedTwice() {
        val a = DiaryLogic.appendSection(null, d, LocalTime.of(9, 5), "one")
        assertEquals(a, DiaryLogic.appendSection(a, d, LocalTime.of(9, 5), "one"))
        val b = DiaryLogic.appendSection(a, d, LocalTime.of(10, 0), "two")
        assertEquals(b, DiaryLogic.appendSection(b, d, LocalTime.of(9, 5), "one"))
        assertEquals(b, DiaryLogic.appendSection(b, d, LocalTime.of(10, 0), "two"))
    }

    @Test fun aLongerEntryOfTheSameMinuteIsNotTakenForTheSame() {
        val a = DiaryLogic.appendSection(null, d, LocalTime.of(9, 5), "one\nmore")
        val b = DiaryLogic.appendSection(a, d, LocalTime.of(9, 5), "one")
        assertEquals(a + "\n## 09:05\none\n", b)
    }

    @Test fun blankTextAddsNothing() {
        val a = DiaryLogic.appendSection(null, d, LocalTime.of(9, 5), "one")
        assertEquals(a, DiaryLogic.appendSection(a, d, LocalTime.of(10, 0), " \n "))
    }

    @Test fun timeIsTwoDigitsWhateverThePhonesLanguage() {
        assertEquals("# 2026-12-21\n\n## 07:03\nx\n", DiaryLogic.appendSection(null, d, LocalTime.of(7, 3), "x"))
    }

    @Test fun tzIsMinutesEastOfUtcAtThatDate() {
        assertEquals(0, DiaryLogic.tzMinutes(d, ZoneId.of("UTC")))
        assertEquals(-240, DiaryLogic.tzMinutes(d, ZoneId.of("America/Caracas")))
        assertEquals(60, DiaryLogic.tzMinutes(d, ZoneId.of("Europe/Madrid")))
        assertEquals(120, DiaryLogic.tzMinutes(LocalDate.of(2026, 7, 1), ZoneId.of("Europe/Madrid")))
    }

    @Test fun aConversationIdIsNoAppChat() {
        assertTrue(DiaryLogic.isAppChat("app:egpt"))
        assertFalse(DiaryLogic.isAppChat("telegram/123"))
    }

    @Test fun theChatsOfADayOnceEachLastHeardFirst() {
        fun of(ts: Long, title: String?, id: String?) = DiaryItem(ts, "media", "x", chatTitle = title, chatId = id)
        val items = listOf(of(10, "Club", "telegram/1"), of(20, "Ada", "whatsapp/2"), of(30, "Club", "telegram/1"), of(5, null, null))
        assertEquals(listOf(DiaryChat("telegram/1", "Club"), DiaryChat("whatsapp/2", "Ada")), DiaryLogic.chatsOf(items))
        val same = listOf(of(10, "Ada", "telegram/3"), of(20, "Ada", "whatsapp/2"))
        assertEquals(listOf("Ada \u00b7 WhatsApp", "Ada \u00b7 Telegram"), DiaryLogic.chatsOf(same).map { it.label })
        assertEquals("Club", DiaryLogic.chatKey(of(1, "Club", null)))
    }

    @Test fun timelineIsNewestFirstAndDaysShift() {
        val items = listOf(DiaryItem(10, "link", "a"), DiaryItem(30, "media", "b"), DiaryItem(20, "note", "c"))
        assertEquals(listOf("b", "c", "a"), DiaryLogic.newestFirst(items).map { it.title })
        assertEquals(LocalDate.of(2026, 12, 20), DiaryLogic.shift(d, -1))
        assertEquals(LocalDate.of(2027, 1, 1), DiaryLogic.shift(d, 11))
    }
}
