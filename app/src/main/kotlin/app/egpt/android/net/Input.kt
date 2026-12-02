package app.egpt.android.net

const val FALLBACK_PORT = 8443

fun hasScheme(input: String) = input.contains("://")

/** A URL with a scheme is kept as typed (https://host means port 443); a bare host becomes https://host. */
fun normalizeUrl(input: String): String {
    val s = input.trim().trimEnd('/')
    if (s.isEmpty()) return ""
    return if (hasScheme(s)) s else "https://$s"
}

/** For a bare host only: the second URL to try when https://host does not answer. */
fun fallbackUrl(input: String): String? {
    val s = input.trim().trimEnd('/')
    if (s.isEmpty() || hasScheme(s)) return null
    val authority = s.substringBefore('/')
    if (Regex(""":\d+$""").containsMatchIn(authority)) return null
    return "https://" + authority + ":$FALLBACK_PORT" + s.removePrefix(authority)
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
