package app.egpt.android.notes

/** A run of inline text with its styling; [link] is the target when the run is a link. */
data class Span(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val link: String? = null
)

sealed class Block {
    data class Heading(val level: Int, val spans: List<Span>) : Block()
    data class Para(val spans: List<Span>) : Block()
    data class Bullet(val indent: Int, val spans: List<Span>) : Block()
    data class Numbered(val indent: Int, val number: String, val spans: List<Span>) : Block()
    /** [line] is the 0-based source line, for toggling. */
    data class Check(val indent: Int, val checked: Boolean, val line: Int, val spans: List<Span>) : Block()
    data class Quote(val spans: List<Span>) : Block()
    data class Code(val text: String) : Block()
    /** An image alone on its line; [url] is the link target as written. */
    data class Image(val alt: String, val url: String) : Block()
    object Rule : Block()
}

object MarkdownParse {
    private val heading = Regex("^(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val check = Regex("^(\\s*)[-*+]\\s+\\[([ xX])\\]\\s+(.*)$")
    private val bullet = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val numbered = Regex("^(\\s*)(\\d{1,9})[.)]\\s+(.*)$")
    private val rule = Regex("^\\s{0,3}([-*_])(\\s*\\1){2,}\\s*$")
    private val quote = Regex("^\\s{0,3}>\\s?(.*)$")
    private val image = Regex("^\\s*!\\[([^\\]]*)\\]\\((.+)\\)\\s*$")
    private val fence = Regex("^\\s{0,3}(```|~~~)")

    private fun indentOf(ws: String) = ws.replace("\t", "    ").length / 2

    fun blocks(src: String): List<Block> {
        val out = mutableListOf<Block>()
        val lines = src.replace("\r\n", "\n").split("\n")
        val para = mutableListOf<String>()
        fun flush() {
            if (para.isNotEmpty()) out += Block.Para(inline(para.joinToString("\n")))
            para.clear()
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val f = fence.find(line)
            if (f != null) {
                flush()
                val mark = f.groupValues[1]
                val body = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith(mark)) { body += lines[i]; i++ }
                out += Block.Code(body.joinToString("\n"))
                i++
                continue
            }
            val h = heading.find(line)
            val c = check.find(line)
            val b = bullet.find(line)
            val n = numbered.find(line)
            val q = quote.find(line)
            val im = image.find(line)?.takeIf { !it.groupValues[2].contains("![") }
            when {
                line.isBlank() -> flush()
                im != null -> { flush(); out += Block.Image(im.groupValues[1].trim(), im.groupValues[2].trim()) }
                h != null -> { flush(); out += Block.Heading(h.groupValues[1].length, inline(h.groupValues[2])) }
                rule.matches(line) -> { flush(); out += Block.Rule }
                c != null -> { flush(); out += Block.Check(indentOf(c.groupValues[1]), c.groupValues[2] != " ", i, inline(c.groupValues[3])) }
                b != null -> { flush(); out += Block.Bullet(indentOf(b.groupValues[1]), inline(b.groupValues[2])) }
                n != null -> { flush(); out += Block.Numbered(indentOf(n.groupValues[1]), n.groupValues[2], inline(n.groupValues[3])) }
                q != null -> {
                    flush()
                    val prev = out.lastOrNull()
                    val spans = inline(q.groupValues[1])
                    if (prev is Block.Quote && lines.getOrNull(i - 1)?.let { quote.matches(it) } == true)
                        out[out.size - 1] = Block.Quote(prev.spans + Span("\n") + spans)
                    else out += Block.Quote(spans)
                }
                else -> para += line.trim()
            }
            i++
        }
        flush()
        return out
    }

    /** Flips the checkbox on 0-based [line]; returns [src] unchanged if that line has none. */
    fun toggleCheck(src: String, line: Int): String {
        val lines = src.split("\n").toMutableList()
        val l = lines.getOrNull(line) ?: return src
        val m = check.find(l.trimEnd('\r')) ?: return src
        val open = l.indexOf('[', m.groupValues[1].length)
        if (open < 0 || open + 2 >= l.length) return src
        lines[line] = l.substring(0, open + 1) + (if (m.groupValues[2] == " ") "x" else " ") + l.substring(open + 2)
        return lines.joinToString("\n")
    }

    fun inline(s: String): List<Span> = inline(s, bold = false, italic = false)

    private fun isWordChar(c: Char) = c.isLetterOrDigit()

    private fun inline(s: String, bold: Boolean, italic: Boolean, link: String? = null): List<Span> {
        val out = mutableListOf<Span>()
        val buf = StringBuilder()
        fun flush() {
            if (buf.isNotEmpty()) out += Span(buf.toString(), bold, italic, false, link)
            buf.setLength(0)
        }
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length && !s[i + 1].isLetterOrDigit() && !s[i + 1].isWhitespace()) {
                buf.append(s[i + 1]); i += 2; continue
            }
            if (ch == '`') {
                val end = s.indexOf('`', i + 1)
                if (end > i + 1) {
                    flush()
                    out += Span(s.substring(i + 1, end), bold, italic, true, link)
                    i = end + 1; continue
                }
            }
            if ((s.startsWith("**", i) || s.startsWith("__", i)) && (ch == '*' || i == 0 || !isWordChar(s[i - 1]))) {
                val mark = s.substring(i, i + 2)
                val end = s.indexOf(mark, i + 2)
                if (end > i + 2 && !s[i + 2].isWhitespace()) {
                    flush()
                    out += inline(s.substring(i + 2, end), true, italic, link)
                    i = end + 2; continue
                }
            }
            if ((ch == '*' || ch == '_') && i + 1 < s.length && !s[i + 1].isWhitespace() && s[i + 1] != ch &&
                (ch == '*' || i == 0 || !isWordChar(s[i - 1]))
            ) {
                var end = s.indexOf(ch, i + 1)
                while (end > 0 && (s[end - 1].isWhitespace() || (ch == '_' && end + 1 < s.length && isWordChar(s[end + 1])))) end = s.indexOf(ch, end + 1)
                if (end > i + 1) {
                    flush()
                    out += inline(s.substring(i + 1, end), bold, true, link)
                    i = end + 1; continue
                }
            }
            if (ch == '!' && link == null && s.startsWith("![", i)) {
                val close = s.indexOf("](", i + 2)
                val paren = if (close > 0) s.indexOf(')', close + 2) else -1
                if (paren > close + 2) {
                    flush()
                    val alt = s.substring(i + 2, close).trim().ifEmpty { "image" }
                    out += Span("\uD83D\uDDBC " + alt, bold, italic, false, s.substring(close + 2, paren).trim())
                    i = paren + 1; continue
                }
            }
            if (ch == '[' && link == null) {
                val close = s.indexOf("](", i + 1)
                val paren = if (close > 0) s.indexOf(')', close + 2) else -1
                if (close > i && paren > close + 2) {
                    flush()
                    val url = s.substring(close + 2, paren).trim()
                    out += inline(s.substring(i + 1, close), bold, italic, url)
                    i = paren + 1; continue
                }
            }
            if (link == null && (s.startsWith("http://", i) || s.startsWith("https://", i)) && (i == 0 || !isWordChar(s[i - 1]))) {
                var end = i
                while (end < s.length && !s[end].isWhitespace()) end++
                while (end > i && s[end - 1] in ".,;:!?)\"'") end--
                flush()
                val url = s.substring(i, end)
                out += Span(url, bold, italic, false, url)
                i = end; continue
            }
            buf.append(ch); i++
        }
        flush()
        return out
    }
}
