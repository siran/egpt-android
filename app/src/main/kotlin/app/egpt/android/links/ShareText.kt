package app.egpt.android.links

/** What a share carries as text, turned into clean text and the links in it. Pure, so it is tested without Android. */
object ShareText {
    class Prepared(val text: String, val urls: List<String>)

    /**
     * [text] is EXTRA_TEXT. When it holds no link, the first link of each of [others] (subject, html text,
     * clip items, intent data) is added on lines after it. Text that already holds a link is returned as it is.
     */
    fun merge(text: String?, others: List<String?>): String? {
        val base = text?.takeIf { it.isNotBlank() }
        if (base != null && LinkCleaner.urls(LinkCleaner.addSchemes(base)).isNotEmpty()) return text
        val found = others.mapNotNull { o -> o?.let { LinkCleaner.urls(LinkCleaner.addSchemes(it)).firstOrNull() } }.distinct()
        if (found.isEmpty()) return text
        return (listOfNotNull(base) + found).joinToString("\n")
    }

    /** Text with bare links given a scheme and every link cleaned, and those links. Text without links comes back unchanged. */
    fun prepare(text: String): Prepared {
        val cleaned = LinkCleaner.cleanText(LinkCleaner.addSchemes(text))
        return Prepared(cleaned, LinkCleaner.urls(cleaned))
    }
}
