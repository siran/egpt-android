package app.egpt.android.links

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

/** A "sent:" or "got:" detail: when, and the rest of the value as the node wrote it (` · `-separated, network last). */
data class LinkMark(val at: Long, val rest: String)

data class LinkEntry(
    val url: String,
    val ts: Long,
    val source: String?,
    val title: String? = null,
    val sent: List<LinkMark> = emptyList(),
    val got: List<LinkMark> = emptyList()
) {
    val hasDetails: Boolean get() = title != null || sent.isNotEmpty() || got.isNotEmpty()
}

/** The daily "Links YYYY-MM-DD" note: one markdown line per shared link, `- HH:mm <url> (via <app>)`. */
object LinksLog {
    const val ID_PREFIX = "links-"
    private val lineRe = Regex("""^- (\d{2}):(\d{2}) (\S+?)(?: \(via (.*)\))?\s*$""")
    /** An indented detail line the node adds under a link: `  - key: value`. */
    private val detailRe = Regex("""^ {2,}- ([A-Za-z][\w-]*):[ \t]*(.*?)\s*$""")
    private val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

    fun noteId(date: LocalDate) = "$ID_PREFIX$date"

    fun isLinksNote(id: String) = dateOfId(id) != null

    /** Also matches conflict copies such as links-2026-12-17-conflict-<device>-<ts>. */
    fun dateOfId(id: String): LocalDate? =
        if (!id.startsWith(ID_PREFIX) || id.length < ID_PREFIX.length + 10) null
        else try { LocalDate.parse(id.substring(ID_PREFIX.length, ID_PREFIX.length + 10)) } catch (_: Exception) { null }

    /** Every kind of line break, including the ones Kotlin's lines() and the regex's `.` do not treat as such. */
    private val lineBreaks = Regex("[\\r\\n\\u0085\\u2028\\u2029]+")

    /** ASCII digits whatever the phone's language: [lineRe] reads `\d` as ASCII only. */
    private fun head(time: LocalTime, url: String) = "- %02d:%02d %s".format(Locale.ROOT, time.hour, time.minute, url.replace(lineBreaks, ""))

    fun append(existing: String?, date: LocalDate, time: LocalTime, url: String, source: String?): String {
        val base = existing?.takeIf { it.isNotBlank() }?.trimEnd('\n') ?: "# Links $date\n"
        val via = source?.replace(lineBreaks, " ")?.trim()?.takeIf { it.isNotEmpty() }?.let { " (via $it)" }.orEmpty()
        return base.trimEnd('\n') + "\n" + head(time, url) + via + "\n"
    }

    /** [append] for several links; one already written for the same minute (the same share handled twice) is not added again. */
    fun appendAll(existing: String?, date: LocalDate, time: LocalTime, urls: List<String>, source: String?): String {
        var body = existing
        for (u in urls.distinct()) {
            val h = head(time, u)
            val known = body?.lineSequence()?.any { it == h || it.startsWith("$h (via ") } == true
            if (!known) body = append(body, date, time, u, source)
        }
        return body ?: "# Links $date\n"
    }

    private class Draft(val url: String, val ts: Long, val source: String?) {
        var title: String? = null
        val sent = mutableListOf<LinkMark>()
        val got = mutableListOf<LinkMark>()
        fun done() = LinkEntry(url, ts, source, title, sent, got)
    }

    private fun mark(value: String, zone: ZoneId): LinkMark? {
        val at = value.substringBefore(" \u00b7 ")
        val rest = if (" \u00b7 " in value) value.substringAfter(" \u00b7 ") else ""
        if (rest.isBlank()) return null
        val t = try { LocalDateTime.parse(at.trim(), stamp) } catch (_: Exception) { return null }
        return LinkMark(t.atZone(zone).toInstant().toEpochMilli(), rest.trim())
    }

    fun parse(id: String, body: String, zone: ZoneId = ZoneId.systemDefault()): List<LinkEntry> {
        val date = dateOfId(id) ?: return emptyList()
        val out = mutableListOf<LinkEntry>()
        var cur: Draft? = null
        for (l in body.lineSequence()) {
            val m = lineRe.find(l)
            if (m != null) {
                cur?.let { out += it.done() }
                cur = null
                val (h, mi, url, src) = m.destructured
                val t = try { LocalTime.of(h.toInt(), mi.toInt()) } catch (_: Exception) { continue }
                cur = Draft(url, LocalDateTime.of(date, t).atZone(zone).toInstant().toEpochMilli(), src.ifBlank { null })
                continue
            }
            val d = cur ?: continue
            val dm = detailRe.find(l)
            if (dm == null) { if (l.isNotBlank() && !l.startsWith(" ")) { out += d.done(); cur = null }; continue }
            val (key, value) = dm.destructured
            when (key.lowercase(Locale.ROOT)) {
                "title" -> if (value.isNotBlank() && d.title == null) d.title = value
                "sent" -> mark(value, zone)?.let { d.sent += it }
                "got" -> mark(value, zone)?.let { d.got += it }
            }
        }
        cur?.let { out += it.done() }
        return out
    }

    /** Key of a link line (minute and URL), the identity used to tell whether two copies hold the same link. */
    private fun keyOf(line: String): String? = lineRe.find(line)?.let { "${it.groupValues[1]}:${it.groupValues[2]} ${it.groupValues[3]}" }

    /**
     * Merge for a links note both the node and the phone changed: the node's body as it is (its detail lines
     * included), then, at the end, each of the phone's links that is not in it yet, with the phone's own detail lines.
     * Same input again gives the same output.
     */
    fun merge(node: String, phone: String): String {
        if (node.isBlank()) return phone
        val have = node.lineSequence().mapNotNull { keyOf(it) }.toMutableSet()
        val add = mutableListOf<String>()
        var block = mutableListOf<String>()
        var key: String? = null
        fun flush() {
            val k = key
            if (k != null && have.add(k)) add += block
            block = mutableListOf(); key = null
        }
        for (l in phone.lineSequence()) {
            val k = keyOf(l)
            when {
                k != null -> { flush(); key = k; block.add(l) }
                key != null && l.startsWith(" ") && l.isNotBlank() -> block.add(l)
                else -> flush()
            }
        }
        flush()
        return if (add.isEmpty()) node else node.trimEnd('\n') + "\n" + add.joinToString("\n") + "\n"
    }

    /** Entries of every links note, newest first, one per (url, time). */
    fun allEntries(notes: List<Pair<String, String>>, zone: ZoneId = ZoneId.systemDefault()): List<LinkEntry> =
        notes.flatMap { (id, body) -> parse(id, body, zone) }
            .sortedByDescending { it.hasDetails } // a copy without the node's details never hides the one with them
            .distinctBy { it.url to it.ts }.sortedByDescending { it.ts }
}
