package app.egpt.android.ui

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The time groups of the Notes and Links lists, and the short time at a row's right. No Android classes. */
internal object ListTimes {
    sealed class Group {
        object Pinned : Group()
        object Today : Group()
        object Yesterday : Group()
        /** The five days before yesterday. */
        object Week : Group()
        data class Month(val year: Int, val month: Int) : Group()
    }

    private fun at(ts: Long, zone: ZoneId): LocalDateTime = Instant.ofEpochMilli(ts).atZone(zone).toLocalDateTime()

    fun groupOf(ts: Long, today: LocalDate, zone: ZoneId): Group {
        val day = at(ts, zone).toLocalDate()
        val ago = ChronoUnit.DAYS.between(day, today)
        return when {
            ago <= 0 -> Group.Today
            ago == 1L -> Group.Yesterday
            ago < 7 -> Group.Week
            else -> Group.Month(day.year, day.monthValue)
        }
    }

    /** [items] in their order, under their group titles; [pinned] ones first under their own. */
    fun <T> group(items: List<T>, ts: (T) -> Long, today: LocalDate, zone: ZoneId, pinned: (T) -> Boolean = { false }): List<Pair<Group, List<T>>> =
        items.groupBy { if (pinned(it)) Group.Pinned else groupOf(ts(it), today, zone) }.toList()

    private fun dayMonth(locale: Locale) = if (locale.language == "es") "d MMM" else "MMM d"

    /** "19:03", [yesterday] (null, under a title that says it: the time), "Dec 26", and with its year when that is not today's. */
    fun short(ts: Long, today: LocalDate, zone: ZoneId, locale: Locale, yesterday: String?): String {
        val t = at(ts, zone)
        val day = t.toLocalDate()
        val pattern = when {
            day == today -> "HH:mm"
            day == today.minusDays(1) -> if (yesterday != null) return yesterday else "HH:mm"
            day.year == today.year -> dayMonth(locale)
            else -> dayMonth(locale) + (if (locale.language == "es") " yyyy" else ", yyyy")
        }
        return t.format(DateTimeFormatter.ofPattern(pattern, locale))
    }

    fun monthTitle(m: Group.Month, today: LocalDate, locale: Locale): String =
        LocalDate.of(m.year, m.month, 1).format(DateTimeFormatter.ofPattern(if (m.year == today.year) "LLLL" else "LLLL yyyy", locale))
            .replaceFirstChar { it.titlecase(locale) }

    /** The diary's header: the day, short enough to leave room for its buttons; another year takes the weekday's place. */
    fun dayTitle(day: LocalDate, today: LocalDate, locale: Locale): String {
        val es = locale.language == "es"
        val pattern = if (day.year == today.year) (if (es) "EEE, d MMM" else "EEE, MMM d") else (if (es) "d MMM yyyy" else "MMM d, yyyy")
        return day.format(DateTimeFormatter.ofPattern(pattern, locale)).replaceFirstChar { it.titlecase(locale) }
    }
}
