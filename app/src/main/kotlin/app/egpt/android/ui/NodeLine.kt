package app.egpt.android.ui

/** The words on a node card's second line. */
object NodeLine {
    /** "v1.2.3" for a version with or without its own "v"; null when there is none. */
    fun version(v: String?): String? = v?.trim()?.takeIf { it.isNotEmpty() }?.let { "v" + it.removePrefix("v") }

    /** "health ok", or how many checks are not; null when the node reports none (a guest sees no health). */
    fun health(h: Map<String, String>, ok: String = "health ok", notOk: String = "%d not ok"): String? = when {
        h.isEmpty() -> null
        h.values.all { it == "ok" } -> ok
        else -> notOk.format(h.values.count { it != "ok" })
    }

    fun detail(state: String, version: String?, health: String?, host: String): String =
        listOfNotNull(state, version, health, host).joinToString(" \u00b7 ")
}
