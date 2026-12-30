package app.egpt.android.data

import android.content.Context
import app.egpt.android.net.parseDiary
import app.egpt.android.net.parseDiaryMonth
import app.egpt.android.notes.DiaryItem
import java.time.LocalDate
import java.time.YearMonth

/** The node's last answers for the latest days' timelines and months, for the diary when it does not answer. */
object DiaryCache {
    private const val KEEP = 14
    private const val KEEP_MONTHS = 24

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("diarycache", Context.MODE_PRIVATE)
    private fun months(c: Context) = c.applicationContext.getSharedPreferences("diarymonths", Context.MODE_PRIVATE)

    fun save(c: Context, date: LocalDate, raw: String) = put(prefs(c), date.toString(), raw, KEEP)

    /** Keeps [key] and the latest others, [keep] in all. */
    private fun put(p: android.content.SharedPreferences, key: String, raw: String, keep: Int) {
        val e = p.edit().putString(key, raw)
        p.all.keys.filter { it != key }.sortedDescending().drop(keep - 1).forEach { e.remove(it) }
        e.apply()
    }

    fun saveMonth(c: Context, month: YearMonth, raw: String) = put(months(c), month.toString(), raw, KEEP_MONTHS)

    fun loadMonth(c: Context, month: YearMonth): Set<LocalDate> =
        months(c).getString(month.toString(), null)?.let { try { parseDiaryMonth(it) } catch (_: Exception) { null } }.orEmpty()

    fun load(c: Context, date: LocalDate): List<DiaryItem>? =
        prefs(c).getString(date.toString(), null)?.let { try { parseDiary(it) } catch (_: Exception) { null } }
}
