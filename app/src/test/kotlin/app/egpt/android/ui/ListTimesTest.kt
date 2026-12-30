package app.egpt.android.ui

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListTimesTest {
    private val utc = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 12, 27)
    private fun at(year: Int, month: Int, day: Int) = LocalDateTime.of(year, month, day, 19, 3).atZone(utc).toInstant().toEpochMilli()
    private fun short(ts: Long, locale: Locale = Locale.ENGLISH) = ListTimes.short(ts, today, utc, locale, "Yesterday")

    @Test fun theShortTime() {
        assertEquals("19:03", short(at(2026, 12, 27)))
        assertEquals("Yesterday", short(at(2026, 12, 26)))
        assertEquals("under its own title", "19:03", ListTimes.short(at(2026, 12, 26), today, utc, Locale.ENGLISH, null))
        assertEquals("Dec 25", short(at(2026, 12, 25)))
        assertEquals("Dec 25, 2025", short(at(2025, 12, 25)))
        assertTrue(short(at(2026, 12, 25), Locale("es")).startsWith("25 dic"))
    }

    @Test fun pinnedFirstThenByDayWeekAndMonth() {
        val items = listOf(at(2026, 12, 4), at(2026, 12, 27), at(2026, 12, 26), at(2026, 12, 21), at(2026, 12, 20), at(2025, 11, 2))
        val groups = ListTimes.group(items, { it }, today, utc) { it == items[0] }
        assertEquals(
            listOf(
                ListTimes.Group.Pinned, ListTimes.Group.Today, ListTimes.Group.Yesterday, ListTimes.Group.Week,
                ListTimes.Group.Month(2026, 12), ListTimes.Group.Month(2025, 11)
            ),
            groups.map { it.first }
        )
        assertEquals("November 2025", ListTimes.monthTitle(ListTimes.Group.Month(2025, 11), today, Locale.ENGLISH))
    }

    @Test fun theDiaryHeader() {
        assertEquals("Sunday, December 27", ListTimes.dayTitle(today, today, Locale.ENGLISH))
        assertEquals("Saturday, December 27, 2025", ListTimes.dayTitle(today.minusYears(1), today, Locale.ENGLISH))
    }
}
