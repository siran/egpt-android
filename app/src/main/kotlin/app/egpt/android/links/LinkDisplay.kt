package app.egpt.android.links

import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Text shown for a link's details, and the search over them. Pure, so it is tested without a screen. */
object LinkDisplay {
    private const val SEP = " \u00b7 "

    fun network(n: String): String {
        val t = n.trim()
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

    /** "Dando (WhatsApp, 23:25) · HFM (WhatsApp, 23:31)", or null with nothing sent. */
    fun sentText(e: LinkEntry, zone: ZoneId = ZoneId.systemDefault()): String? {
        if (e.sent.isEmpty()) return null
        val day = Instant.ofEpochMilli(e.ts).atZone(zone).toLocalDate()
        return e.sent.joinToString(SEP) { m ->
            val (names, net) = fields(m.rest)
            names.joinToString(SEP) + tail(net, when_(m.at, day, zone))
        }
    }

    /** "Ana in HFM (Telegram, Dec 18)", or null with nothing received. */
    fun gotText(e: LinkEntry, zone: ZoneId = ZoneId.systemDefault()): String? {
        if (e.got.isEmpty()) return null
        val day = Instant.ofEpochMilli(e.ts).atZone(zone).toLocalDate()
        return e.got.joinToString(SEP) { m ->
            val (names, net) = fields(m.rest)
            val who = if (names.size >= 2) names[0] + " in " + names.drop(1).joinToString(SEP) else names.joinToString(SEP)
            who + tail(net, when_(m.at, day, zone))
        }
    }

    /** Lower case, without accents. */
    fun fold(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase(Locale.ROOT)

    /** Every word of the query must occur in the title, URL or a name; case and accents do not matter. */
    fun matches(e: LinkEntry, query: String): Boolean {
        val words = fold(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val hay = fold(buildString {
            append(e.title.orEmpty()).append('\n').append(e.url)
            for (m in e.sent + e.got) { append('\n'); append(fields(m.rest).first.joinToString(SEP)) }
        })
        return words.all { it in hay }
    }
}
