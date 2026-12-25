package app.egpt.android.call

import app.egpt.android.ui.cleanBeingText

/** A being's text turned into what is said aloud: no markup, links, code, tables, emoji or signature, one sentence at a time. */
object SpeakText {
    private val sourcesHeading = Regex("(?im)^[ \\t]*#{0,6}[ \\t]*\\**[ \\t]*(sources?|citations?|references?|fuentes?)[ \\t]*:?[ \\t]*\\**[ \\t]*$")
    private val fence = Regex("```[\\s\\S]*?(```|$)")
    private val image = Regex("!\\[[^\\]]*]\\([^)]*\\)")
    private val link = Regex("\\[([^\\]]*)]\\([^)]*\\)")
    private val openLink = Regex("]\\([^)\\n]*$")
    private val url = Regex("(?i)\\b(?:https?://|www\\.)\\S+")
    private val emoji = Regex("[\\x{1F000}-\\x{1FAFF}\\u2190-\\u21FF\\u2300-\\u23FF\\u25A0-\\u25FF\\u2600-\\u27BF\\u2900-\\u297F\\u2B00-\\u2BFF\\u3030\\u303D\\u3297\\u3299\\uFE0F\\u200D\\u20E3]")
    private val inlineCode = Regex("`([^`\\n]*)`")
    private val plainCode = Regex("^[\\p{L}\\p{N} ._-]{1,30}$")
    private val rule = Regex("^[-*_= ]{3,}$")
    private val tableSep = Regex("^[|\\s:\\-]+$")
    private val bullet = Regex("^[-*+\u2022]\\s+")
    private val numbered = Regex("^(\\d+)[.)]\\s+")
    private val slug = Regex("\\s*\\[[^\\]]*]")
    private val marks = Regex("[*~`#>|]+")
    private val spaces = Regex("[ \\t\\u00A0]+")
    private const val ENDS = ".!?\u2026:;"
    private val abbreviations = setOf("sr", "sra", "srta", "dr", "dra", "mr", "mrs", "ms", "vs", "etc", "ej", "aprox", "num", "pág", "pag", "cf")

    /**
     * The words to say, one sentence or list item to a line. While the text is still coming ([final] false) the last line
     * is left as it is: it may be cut mid-word, so nothing is added to it.
     */
    fun clean(raw: String, handle: String, final: Boolean): String {
        var t = cleanBeingText(raw, handle)
        sourcesHeading.find(t)?.let { t = t.substring(0, it.range.first) }
        t = fence.replace(t, "\n")
        t = image.replace(t, "")
        t = link.replace(t, "$1")
        t = openLink.replace(t, "")
        t = url.replace(t, "")
        t = emoji.replace(t, "")
        t = inlineCode.replace(t) { m -> if (plainCode.matches(m.groupValues[1])) m.groupValues[1] else "" }
        val lines = t.split("\n")
        val out = ArrayList<String>()
        for ((i, raw0) in lines.withIndex()) {
            var l = raw0.trim()
            if (l.isEmpty() || rule.matches(l)) continue
            val terminated = i < lines.size - 1 || final
            if (l.startsWith("|") || l.count { it == '|' } >= 2) {
                if (tableSep.matches(l) && l.contains('-')) continue
                l = l.trim('|').split('|').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
            } else {
                l = l.replace(Regex("^#{1,6}\\s*"), "").replace(Regex("^>+\\s?"), "")
                l = bullet.replace(l, "")
                val n = numbered.find(l)
                if (n != null) l = n.groupValues[1] + ", " + slug.replace(l.substring(n.range.last + 1), "")
            }
            l = marks.replace(l, "").replace('_', ' ')
            l = spaces.replace(l, " ").trim()
            if (l.isEmpty()) continue
            if (terminated && l.last() !in ENDS) l += "."
            out.add(l)
        }
        return out.joinToString("\n")
    }

    class Split(val complete: List<String>, val tail: String)

    /** The sentences of a [clean]ed text that are over, and what is left after the last of them. */
    fun split(clean: String): Split {
        val done = ArrayList<String>()
        val cur = StringBuilder()
        var i = 0
        fun flush() { val s = cur.toString().trim(); if (s.isNotEmpty()) done.add(s); cur.setLength(0) }
        while (i < clean.length) {
            val c = clean[i]
            if (c == '\n') { flush(); i++; continue }
            cur.append(c)
            val next = clean.getOrNull(i + 1)
            if (c in ".!?\u2026" && next != null) {
                var j = i + 1
                while (j < clean.length && clean[j] in "\"')]\u00BB\u201D\u2019") { cur.append(clean[j]); j++ }
                val after = clean.getOrNull(j)
                if (after == null) { i = j; continue }
                if (after.isWhitespace() && !(c == '.' && abbreviated(cur.toString()))) { flush(); i = j; continue }
                i = j
                continue
            }
            if (c in ",;:" && next == ' ' && cur.length >= 200) flush()
            i++
        }
        return Split(done, cur.toString().trim())
    }

    private fun abbreviated(sofar: String): Boolean {
        val word = Regex("([\\p{L}]+)\\.$").find(sofar.trimEnd())?.groupValues?.get(1)?.lowercase() ?: return false
        return word.length == 1 || word in abbreviations
    }

    /** What compares two sentences: letters and digits only, folded. */
    fun key(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

    private val esWords = ("el la los las de que y en un una es por con para se su al lo como más pero sus ya este porque esta entre cuando muy sin sobre también hasta " +
        "hay donde desde todo nos todos uno les ni contra otros ese eso ante antes qué yo otro tanto estos mucho nada cual poco ella estar algo mi mis tu te ti tus " +
        "estoy está están voy vas va puedo puedes hola gracias bien sí claro vale ahora aquí así quiero tengo tienes tiene hacer hecho cómo cuál dónde quién").split(" ").toSet()
    private val enWords = ("the and is are was were to of in that it for you with this have not but what your can will just be do does from they there which would " +
        "about when how if or an on at by as my we she his her yes okay hello thanks please here now then also more some all one get got let it's i'm don't i " +
        "you're that's what's there's can't").split(" ").toSet()
    private val words = Regex("[\\p{L}']+")

    /** "es" or "en" for a text that shows it, null when it does not (a name, a number, one word both share). */
    fun lang(text: String): String? {
        val (es, en) = score(text)
        return when {
            es > en -> "es"
            en > es -> "en"
            else -> null
        }
    }

    /** The voice for a [sentence] of an answer in [answer]: the other one only when the sentence is long enough and plainly in it. */
    fun voice(sentence: String, answer: String): String {
        if (words.findAll(sentence).count() < CLEAR_WORDS) return answer
        val (es, en) = score(sentence)
        return if (es - en >= CLEAR_LEAD) "es" else if (en - es >= CLEAR_LEAD) "en" else answer
    }

    private const val CLEAR_WORDS = 4
    private const val CLEAR_LEAD = 2
    private const val ES_LETTERS = "\u00F1\u00E1\u00E9\u00ED\u00F3\u00FA\u00FC\u00D1\u00C1\u00C9\u00CD\u00D3\u00DA"

    private fun score(text: String): Pair<Int, Int> {
        var es = 2 * text.count { it == '\u00BF' || it == '\u00A1' }
        var en = 0
        for (m in words.findAll(text)) {
            if (isName(text, m)) continue
            val w = m.value.lowercase()
            if (w in esWords) es++
            if (w in enWords) en++
            es += 2 * m.value.count { it in ES_LETTERS }
        }
        return es to en
    }

    /** A capital inside a sentence is a name, which says nothing about the language ("I" apart). */
    private fun isName(text: String, m: MatchResult): Boolean {
        if (!m.value[0].isUpperCase() || m.value == "I" || m.value.startsWith("I'")) return false
        val before = text.substring(0, m.range.first).trimEnd(' ', '"', '(', '\u00AB', '\u201C')
        return before.isNotEmpty() && before.last() !in ".!?\u2026:\u00BF\u00A1\n"
    }
}

/**
 * One message of the being, as it grows: [update] is told the whole text each time and hands back only the sentences that
 * are over and were not handed out before. An edit never makes what was said come again: what follows the last sentence
 * already said is new, and a text with none of them is another answer, said whole.
 */
class SpeechPlanner(private val handle: String) {
    private val handed = ArrayList<String>()   // the keys of the sentences, in the order they were handed out
    private val said = HashSet<String>()

    fun update(raw: String, final: Boolean): List<String> {
        val s = SpeakText.split(SpeakText.clean(raw, handle, final))
        val all = (if (final && s.tail.isNotEmpty()) s.complete + s.tail else s.complete)
            .map { SpeakText.key(it) to it }.filter { it.first.isNotEmpty() }
        val keys = all.map { it.first }
        val grows = keys.size >= handed.size && keys.subList(0, handed.size) == handed
        val from = if (grows) handed.size else keys.indexOfLast { it in handed } + 1
        val out = ArrayList<String>()
        for ((key, sentence) in all.drop(from)) {
            if (sentence.split(' ').size >= 3 && !said.add(key)) continue
            out.add(sentence)
        }
        if (grows || from < all.size) { handed.clear(); handed.addAll(keys) }
        return out
    }
}
