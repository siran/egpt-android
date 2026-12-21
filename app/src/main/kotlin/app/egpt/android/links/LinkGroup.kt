package app.egpt.android.links

/** One time a link was shared, and the app it came from. */
data class LinkShare(val ts: Long, val source: String?)

/** Every share of one cleaned URL, as the Links page shows it: one row. */
data class LinkGroup(
    val url: String,
    val ts: Long,
    val titles: List<String>,
    val shares: List<LinkShare>,
    val sent: List<LinkMark>,
    val got: List<LinkMark>,
    val notes: List<String> = emptyList()
) {
    val title: String? get() = titles.firstOrNull()
}

/** Entries with the same cleaned URL become one, newest first; the entries themselves are not changed. */
fun groupLinks(entries: List<LinkEntry>): List<LinkGroup> =
    entries.groupBy { LinkCleaner.clean(it.url) }.map { (url, all) ->
        val es = all.sortedByDescending { it.ts }
        LinkGroup(
            url = url,
            ts = es.first().ts,
            titles = es.mapNotNull { it.title }.distinct(),
            shares = es.groupBy { it.ts }.map { (ts, same) -> LinkShare(ts, same.firstNotNullOfOrNull { it.source }) },
            sent = es.flatMap { it.sent }.distinct().sortedByDescending { it.at },
            got = es.flatMap { it.got }.distinct().sortedByDescending { it.at },
            notes = es.mapNotNull { it.note }.distinct()
        )
    }.sortedByDescending { it.ts }
