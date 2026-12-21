package app.egpt.android.data

import android.content.Context
import app.egpt.android.net.parseDiary
import app.egpt.android.notes.DiaryItem
import java.time.LocalDate

/** The last timeline fetched for each of the latest days, as the node sent it, for the diary when the node does not answer. */
object DiaryCache {
    private const val KEEP = 14

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("diarycache", Context.MODE_PRIVATE)

    fun save(c: Context, date: LocalDate, raw: String) {
        val p = prefs(c)
        val e = p.edit().putString(date.toString(), raw)
        p.all.keys.filter { it != date.toString() }.sortedDescending().drop(KEEP - 1).forEach { e.remove(it) }
        e.apply()
    }

    fun load(c: Context, date: LocalDate): List<DiaryItem>? =
        prefs(c).getString(date.toString(), null)?.let { try { parseDiary(it) } catch (_: Exception) { null } }
}
