package app.egpt.android.notes

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MonthLogicTest {
    private val december = YearMonth.of(2026, 12)

    @Test fun wholeWeeksFromTheFirstDayOfTheWeek() {
        val monday = MonthLogic.weeks(december, DayOfWeek.MONDAY)
        assertEquals(listOf(null, LocalDate.of(2026, 12, 1)), monday[0].take(2))
        assertEquals(5, monday.size)
        assertEquals(List(5) { 7 }, monday.map { it.size })
        assertEquals(LocalDate.of(2026, 12, 31), monday[4][3])
        assertNull(monday[4][4])
        val sunday = MonthLogic.weeks(december, DayOfWeek.SUNDAY)
        assertEquals(LocalDate.of(2026, 12, 1), sunday[0][2])
        assertEquals(31, sunday.flatten().filterNotNull().size)
    }

    @Test fun theWeekStartsAsTheLocaleDoes() {
        assertEquals(DayOfWeek.SUNDAY, MonthLogic.firstDay(Locale.US))
        assertEquals(DayOfWeek.MONDAY, MonthLogic.firstDay(Locale("es", "ES")))
        assertEquals(DayOfWeek.MONDAY, MonthLogic.firstDay(Locale("en"), "GB"))
        assertEquals(DayOfWeek.SUNDAY, MonthLogic.firstDay(Locale.US, "ES"))
        assertEquals(listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY), MonthLogic.weekdays(DayOfWeek.SUNDAY).take(2))
    }
}
