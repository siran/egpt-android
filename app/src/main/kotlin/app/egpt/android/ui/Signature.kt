package app.egpt.android.ui

private const val TAGS = "[\\x{E0000}-\\x{E007F}]"
private const val EMOJI = "[\\p{So}\\p{Sk}\\u200D\\uFE0F]"
private val trailing = Regex("\\s*$EMOJI*$TAGS+\\s*$")
private val strayTags = Regex(TAGS)

/** Strips legacy "<emoji> <handle>: " prefix and "<emoji><tag chars>" suffix from a being's message. */
fun cleanBeingText(text: String, handle: String): String {
    var t = text.replaceFirst(Regex("^\\s*$EMOJI+\\s*${Regex.escape(handle)}:\\s*", RegexOption.IGNORE_CASE), "")
    t = t.replace(trailing, "")
    return strayTags.replace(t, "").trim()
}
