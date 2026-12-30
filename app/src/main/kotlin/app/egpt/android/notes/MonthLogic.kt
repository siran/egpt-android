package app.egpt.android.notes

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.WeekFields
import java.util.Locale

/** The diary calendar's grid. */
object MonthLogic {
    /** A language chosen with no region takes [region], the phone's. */
    fun firstDay(locale: Locale, region: String = ""): DayOfWeek =
        WeekFields.of(if (locale.country.isEmpty() && region.isNotEmpty()) Locale(locale.language, region) else locale).firstDayOfWeek

    fun weekdays(first: DayOfWeek): List<DayOfWeek> = (0L..6L).map { first.plus(it) }

    /** Whole weeks from [first]; null before the 1st and after the last day. */
    fun weeks(month: YearMonth, first: DayOfWeek): List<List<LocalDate?>> {
        val lead = (month.atDay(1).dayOfWeek.value - first.value + 7) % 7
        val cells = List<LocalDate?>(lead) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
        return cells.chunked(7).map { w -> w + List<LocalDate?>(7 - w.size) { null } }
    }
}
