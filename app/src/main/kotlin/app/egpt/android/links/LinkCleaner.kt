package app.egpt.android.links

import java.net.URLDecoder

/** Pure URL cleaning: strips tracking parameters and unwraps redirect wrappers, keeps the rest as written. */
object LinkCleaner {
    private val urlRe = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    /** A link written without its scheme: www.example.com/x or youtu.be/x, not part of a longer word or URL. */
    private val bareRe = Regex("""(?<![\w/.@:%#=&?-])(?:www\.[\w-]+\.|youtu\.be/)[^\s<>"']+""", RegexOption.IGNORE_CASE)

    private val alwaysDrop = setOf(
        "fbclid", "gclid", "dclid", "msclkid", "igsh", "igshid", "mc_cid", "mc_eid", "_hsenc", "_hsmi", "yclid", "ref_src"
    )
    private val siHosts = setOf("youtube.com", "youtu.be", "spotify.com", "spotify.link")
    private val refHosts = setOf("amazon", "twitter.com", "x.com", "medium.com", "producthunt.com", "substack.com")

    /** Every URL in the text, without trailing sentence punctuation. */
    fun urls(text: String): List<String> = urlRe.findAll(text).map { trimEnd(it.value) }.filter { it.length > 8 }.toList()

    /** The text with https:// put in front of each bare www. or youtu.be link, so the rest treats them as URLs. */
    fun addSchemes(text: String): String = bareRe.replace(text) { "https://" + it.value }

    /** The text with each URL in it replaced by its clean form. */
    fun cleanText(text: String): String = urlRe.replace(text) { m ->
        val raw = m.value
        val url = trimEnd(raw)
        clean(url) + raw.substring(url.length)
    }

    fun clean(url: String): String {
        var cur = url
        repeat(3) {
            val next = unwrap(cur) ?: return strip(cur)
            cur = next
        }
        return strip(cur)
    }

    private fun trimEnd(u: String): String {
        var s = u
        while (s.isNotEmpty()) {
            val c = s.last()
            val drop = c in ".,;:!?'\"" ||
                (c == ')' && s.count { it == '(' } < s.count { it == ')' }) ||
                (c == ']' && s.count { it == '[' } < s.count { it == ']' })
            if (!drop) break
            s = s.dropLast(1)
        }
        return s
    }

    private class Parts(val base: String, val query: String?, val fragment: String?, val host: String, val path: String)

    private fun split(url: String): Parts? {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return null
        var rest = url
        var fragment: String? = null
        rest.indexOf('#').let { if (it >= 0) { fragment = rest.substring(it + 1); rest = rest.substring(0, it) } }
        var query: String? = null
        rest.indexOf('?').let { if (it >= 0) { query = rest.substring(it + 1); rest = rest.substring(0, it) } }
        val afterScheme = rest.substring(schemeEnd + 3)
        val authority = afterScheme.substringBefore('/')
        val path = if (afterScheme.contains('/')) "/" + afterScheme.substringAfter('/') else ""
        val host = authority.substringAfterLast('@').substringBefore(':').lowercase().removePrefix("www.")
        return Parts(rest, query, fragment, host, path)
    }

    private fun hostIs(host: String, name: String) = host == name || host.endsWith(".$name")

    private fun param(query: String?, vararg names: String): String? {
        if (query == null) return null
        for (p in query.split('&')) {
            val k = p.substringBefore('=')
            if (k in names && p.contains('=')) return p.substringAfter('=')
        }
        return null
    }

    private fun decode(v: String): String? = try { URLDecoder.decode(v.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { null }

    /** The target of a redirect wrapper, or null if this is not one. t.co is not unwrapped: that needs the network. */
    private fun unwrap(url: String): String? {
        val p = split(url) ?: return null
        val target = when {
            (p.host == "l.facebook.com" || p.host == "lm.facebook.com") && p.path == "/l.php" -> param(p.query, "u")
            p.host == "google.com" && p.path == "/url" -> param(p.query, "q", "url")
            else -> null
        } ?: return null
        val d = decode(target) ?: return null
        return d.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    }

    private fun isTracking(name: String, host: String): Boolean {
        val k = name.lowercase()
        return when {
            k.startsWith("utm_") || k in alwaysDrop -> true
            k == "si" -> siHosts.any { hostIs(host, it) }
            k == "is" -> hostIs(host, "youtube.com") || hostIs(host, "youtu.be")   // YouTube's share id, formerly si
            k == "ref" -> refHosts.any { if (it == "amazon") host.contains("amazon.") else hostIs(host, it) }
            else -> false
        }
    }

    private fun strip(url: String): String {
        val p = split(url) ?: return url
        val parts = (p.query ?: return url).split('&')
        val kept = parts.filter { it.isEmpty() || !isTracking(it.substringBefore('='), p.host) }
        if (kept.size == parts.size) return url
        return p.base + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + (p.fragment?.let { "#$it" } ?: "")
    }
}
