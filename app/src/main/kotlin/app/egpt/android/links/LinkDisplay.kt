package app.egpt.android.links

import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A chat links came from or went to, to filter them by. */
data class LinkChat(val key: String, val label: String)

/** Text shown for a link's details, and the search over them. Pure, so it is tested without a screen. */
object LinkDisplay {
    private const val SEP = " \u00b7 "

    /** The network without the account behind it: "whatsapp.<number>" reads "WhatsApp". */
    fun network(n: String): String {
        val t = n.trim().substringBefore('.')
        return when (t.lowercase(Locale.ROOT)) {
            "whatsapp" -> "WhatsApp"
            "telegram" -> "Telegram"
            "signal" -> "Signal"
            else -> t.replaceFirstChar { it.uppercase() }
        }
    }

    /** The mark's fields: the last one is the network, the ones before it are names (a name may itself hold " · "). */
    private fun fields(rest: String): Pair<List<String>, String?> {
        val parts = rest.split(SEP).map { it.trim() }.filter { it.isNotEmpty() }
        return if (parts.size >= 2) parts.dropLast(1) to parts.last() else parts to null
    }

    private fun when_(at: Long, day: java.time.LocalDate, zone: ZoneId): String {
        val z = Instant.ofEpochMilli(at).atZone(zone)
        return if (z.toLocalDate() == day) z.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
        else z.format(DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH))
    }

    private fun tail(net: String?, w: String) = if (net != null) " (${network(net)}, $w)" else " ($w)"

    private fun sentOf(m: LinkMark, w: String): String {
        val (names, net) = fields(m.rest)
        return names.joinToString(SEP) + tail(net, w)
    }

    private fun gotOf(m: LinkMark, w: String): String {
        val (names, net) = fields(m.rest)
        val who = if (names.size >= 2) names[0] + " in " + names.drop(1).joinToString(SEP) else names.joinToString(SEP)
        return who + tail(net, w)
    }

    /** "Dario (WhatsApp, 23:25) · HQX (WhatsApp, 23:31)", or null with nothing sent. */
    fun sentText(e: LinkEntry, zone: ZoneId = ZoneId.systemDefault()): String? {
        if (e.sent.isEmpty()) return null
        val day = Instant.ofEpochMilli(e.ts).atZone(zone).toLocalDate()
        return e.sent.joinToString(SEP) { sentOf(it, when_(it.at, day, zone)) }
    }

    /** "Ada in HQX (Telegram, Dec 18)", or null with nothing received. */
    fun gotText(e: LinkEntry, zone: ZoneId = ZoneId.systemDefault()): String? {
        if (e.got.isEmpty()) return null
        val day = Instant.ofEpochMilli(e.ts).atZone(zone).toLocalDate()
        return e.got.joinToString(SEP) { gotOf(it, when_(it.at, day, zone)) }
    }

    private fun stamp(at: Long, zone: ZoneId) =
        Instant.ofEpochMilli(at).atZone(zone).format(DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.ENGLISH))

    /** One line per share of the group: "Dec 19, 23:22 · YouTube". */
    fun shareLines(g: LinkGroup, zone: ZoneId = ZoneId.systemDefault()): List<String> =
        g.shares.map { stamp(it.ts, zone) + (it.source?.let { s -> SEP + s } ?: "") }

    /** One line per destination, with its own date and time: "Dario (WhatsApp, Dec 19, 23:25)". */
    fun sentLines(g: LinkGroup, zone: ZoneId = ZoneId.systemDefault()): List<String> =
        g.sent.map { sentOf(it, stamp(it.at, zone)) }

    fun gotLines(g: LinkGroup, zone: ZoneId = ZoneId.systemDefault()): List<String> =
        g.got.map { gotOf(it, stamp(it.at, zone)) }

    /** All its notes, one a line; "" when it has none. */
    fun note(g: LinkGroup): String = g.notes.distinct().joinToString("\n")

    /** What leaves when it is shared: the note, then the link. */
    fun shared(g: LinkGroup): String = listOf(note(g), g.url).filter { it.isNotBlank() }.joinToString("\n")

    /** The URL without its scheme. */
    fun bare(url: String): String = url.replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "")

    /** What the folded row shows as its title. */
    fun label(g: LinkGroup): String = g.title ?: bare(g.url)

    private fun host(url: String): String =
        bare(url).substringBefore('/').substringBefore('?').substringBefore('#').removePrefix("www.")

    /** "first +n" for the distinct values; "" when there are none. */
    private fun firstPlus(values: List<String>): String {
        val d = values.distinct()
        return if (d.isEmpty()) "" else d[0] + if (d.size > 1) " +${d.size - 1}" else ""
    }

    /** The folded row's muted line, its time apart: "YouTube · ×3 · → Dario +2 · ← Ada". */
    fun foldedLine(g: LinkGroup): String {
        val parts = mutableListOf(g.shares.firstOrNull()?.source ?: host(g.url))
        if (g.shares.size > 1) parts += "\u00d7${g.shares.size}"
        if (g.sent.isNotEmpty()) parts += "\u2192 " + firstPlus(g.sent.map { fields(it.rest).first.joinToString(SEP) })
        if (g.got.isNotEmpty()) parts += "\u2190 " + firstPlus(g.got.map { fields(it.rest).first.firstOrNull().orEmpty() })
        return parts.joinToString(SEP)
    }

    private fun site(url: String): String = host(url).lowercase(Locale.ROOT).removePrefix("m.")

    fun isYouTube(url: String): Boolean = site(url).let { it == "youtu.be" || it == "youtube.com" || it.endsWith(".youtube.com") }

    /** The site's first letter, for the row's tile; nothing is fetched for it. */
    fun initial(url: String): String = site(url).firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"

    /** Lower case, without accents. */
    fun fold(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase(Locale.ROOT)

    /** Every word of the query must occur in the title, URL, note or a name; case and accents do not matter. */
    fun matches(e: LinkEntry, query: String): Boolean = matchesAll(listOfNotNull(e.title.orEmpty(), e.url, e.note), e.sent + e.got, query)

    /** The same over a grouped link: every title it ever had, its URL, and the names of every share. */
    fun matches(g: LinkGroup, query: String): Boolean = matchesAll(g.titles + g.url + g.notes, g.sent + g.got, query)

    /** Every word of the query occurs in [text]; case and accents do not matter. */
    fun hasWords(text: String, query: String): Boolean {
        val words = fold(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val hay = fold(text)
        return words.all { it in hay }
    }

    private data class Heard(val name: String, val net: String?, val at: Long) {
        val key get() = "$name\n${net.orEmpty()}"
    }

    /** A got: in a group is the group's, in a 1:1 the sender's; a sent: is its destination's. */
    private fun heard(g: LinkGroup): List<Heard> {
        fun of(m: LinkMark, got: Boolean): Heard {
            val (names, net) = fields(m.rest)
            val name = (if (got && names.size >= 2) names.drop(1) else names).joinToString(SEP)
            return Heard(name, net?.let { network(it) }, m.at)
        }
        return (g.got.map { of(it, true) } + g.sent.map { of(it, false) }).filter { it.name.isNotEmpty() }
    }

    fun chatKeys(g: LinkGroup): Set<String> = heard(g).map { it.key }.toSet()

    /** The chats of [groups], the one heard last first; two of the same name are told apart by their network. */
    fun chatsOf(groups: List<LinkGroup>): List<LinkChat> {
        val seen = groups.flatMap { heard(it) }.sortedByDescending { it.at }.distinctBy { it.key }
        val twice = seen.groupingBy { it.name }.eachCount()
        return seen.map { LinkChat(it.key, if (it.net != null && twice[it.name] != 1) "${it.name}$SEP${it.net}" else it.name) }
    }

    private fun matchesAll(texts: List<String>, marks: List<LinkMark>, query: String): Boolean =
        hasWords((texts + marks.map { fields(it.rest).first.joinToString(SEP) }).joinToString("\n"), query)
}
