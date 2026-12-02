package app.egpt.android.net

const val DEFAULT_PORT = 8443

/** Bare host -> https://host:8443; keeps a typed scheme, port and path. */
fun normalizeUrl(input: String): String {
    var s = input.trim().trimEnd('/')
    if (s.isEmpty()) return ""
    if (!s.contains("://")) s = "https://$s"
    val schemeEnd = s.indexOf("://") + 3
    val pathStart = s.indexOf('/', schemeEnd).let { if (it < 0) s.length else it }
    val authority = s.substring(schemeEnd, pathStart)
    val hasPort = Regex(""":\d+$""").containsMatchIn(authority)
    return if (hasPort) s else s.substring(0, pathStart) + ":$DEFAULT_PORT" + s.substring(pathStart)
}

data class PairReply(val code: String?, val url: String?)

/** Extracts the 8-digit code and node URL from the node's /pair reply. */
fun parsePairReply(text: String): PairReply {
    val code = Regex("""pairing code:\s*(\d{8})""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
        ?: Regex("""(?<!\d)(\d{8})(?!\d)""").find(text)?.groupValues?.get(1)
    val url = Regex("""node URL:\s*(\S+)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
        ?: Regex("""https?://\S+""").find(text)?.value
    return PairReply(code, url)
}

fun looksLikePairReply(text: String): Boolean {
    val r = parsePairReply(text)
    return r.code != null && (r.url != null || text.contains("pairing code", true))
}

fun describeError(e: Throwable): String = when (e) {
    is ApiException -> e.message ?: "HTTP ${e.code}"
    else -> "${e.javaClass.simpleName}: ${e.message ?: "(no message)"}"
}
