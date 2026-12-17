package app.egpt.android.links

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

data class LinkEntry(val url: String, val ts: Long, val source: String?)

/** The daily "Links YYYY-MM-DD" note: one markdown line per shared link, `- HH:mm <url> (via <app>)`. */
object LinksLog {
    const val ID_PREFIX = "links-"
    private val lineRe = Regex("""^- (\d{2}):(\d{2}) (\S+?)(?: \(via (.*)\))?\s*$""")

    fun noteId(date: LocalDate) = "$ID_PREFIX$date"

    fun isLinksNote(id: String) = dateOfId(id) != null

    /** Also matches conflict copies such as links-2026-12-17-conflict-<device>-<ts>. */
    fun dateOfId(id: String): LocalDate? =
        if (!id.startsWith(ID_PREFIX) || id.length < ID_PREFIX.length + 10) null
        else try { LocalDate.parse(id.substring(ID_PREFIX.length, ID_PREFIX.length + 10)) } catch (_: Exception) { null }

    fun append(existing: String?, date: LocalDate, time: LocalTime, url: String, source: String?): String {
        val base = existing?.takeIf { it.isNotBlank() }?.trimEnd('\n') ?: "# Links $date\n"
        val via = source?.replace(Regex("[\\r\\n]+"), " ")?.trim()?.takeIf { it.isNotEmpty() }?.let { " (via $it)" }.orEmpty()
        val line = "- %02d:%02d %s%s".format(time.hour, time.minute, url, via)
        return base.trimEnd('\n') + "\n" + line + "\n"
    }

    fun parse(id: String, body: String, zone: ZoneId = ZoneId.systemDefault()): List<LinkEntry> {
        val date = dateOfId(id) ?: return emptyList()
        return body.lineSequence().mapNotNull { l ->
            val m = lineRe.find(l) ?: return@mapNotNull null
            val (h, mi, url, src) = m.destructured
            val t = try { LocalTime.of(h.toInt(), mi.toInt()) } catch (_: Exception) { return@mapNotNull null }
            LinkEntry(url, LocalDateTime.of(date, t).atZone(zone).toInstant().toEpochMilli(), src.ifBlank { null })
        }.toList()
    }

    /** Entries of every links note, newest first, one per (url, time). */
    fun allEntries(notes: List<Pair<String, String>>, zone: ZoneId = ZoneId.systemDefault()): List<LinkEntry> =
        notes.flatMap { (id, body) -> parse(id, body, zone) }.distinctBy { it.url to it.ts }.sortedByDescending { it.ts }
}
