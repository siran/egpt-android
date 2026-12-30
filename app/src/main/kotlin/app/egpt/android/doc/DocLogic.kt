package app.egpt.android.doc

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

enum class DocKind { Markdown, Html, Code, Plain }

enum class Enc { Utf8, Utf16Le, Utf16Be, Cp1252 }

/** [Mixed] text keeps its own endings in the editor, so that saving changes none of them. */
enum class Eol(val chars: String) { Lf("\n"), CrLf("\r\n"), Cr("\r"), Mixed("\n") }

data class TextFormat(val enc: Enc = Enc.Utf8, val bom: Boolean = false, val eol: Eol = Eol.Lf)

data class Decoded(val text: String, val format: TextFormat)

/** The pure rules of a document: its kind, its bytes and its limits. */
object DocLogic {
    /** Bytes read; a longer file shows its start only. */
    const val VIEW_BYTES = 4 * 1024 * 1024
    /** The text field lays out all of its text at every change, and undo keeps up to 200 copies of it. */
    const val EDIT_CHARS = 100_000
    /** Above this the text is drawn lazily in blocks, and selection stays within a block. */
    const val WHOLE_CHARS = 20_000
    const val BLOCK_CHARS = 4_000
    const val MARKDOWN_CHARS = 200_000
    const val HTML_CHARS = 1_000_000
    /** Longer unsaved text goes to a private file, not the saved-state Bundle. */
    const val BUNDLE_CHARS = 20_000

    private val codeExt = setOf(
        "json", "jsonl", "ndjson", "csv", "tsv", "xml", "yaml", "yml", "log", "toml", "ini", "conf", "properties", "sh", "bash",
        "js", "mjs", "ts", "py", "kt", "kts", "java", "c", "h", "cpp", "rs", "go", "sql", "css", "gradle", "ps1", "bat", "cmd"
    )
    private val codeMime = Regex("json|xml|yaml|toml|csv|comma-separated|tab-separated|x-log|javascript|x-sh|shellscript|sql|css|text/x-(?!markdown)")

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun kind(mime: String?, name: String): DocKind {
        val m = mime.orEmpty().substringBefore(';').trim().lowercase()
        val e = extension(name)
        return when {
            e == "md" || e == "markdown" || m == "text/markdown" || m == "text/x-markdown" || m == "application/markdown" -> DocKind.Markdown
            m == "text/html" || m == "application/xhtml+xml" || e == "html" || e == "htm" || e == "xhtml" -> DocKind.Html
            e in codeExt || codeMime.containsMatchIn(m) -> DocKind.Code
            else -> DocKind.Plain
        }
    }

    /** What a link in a document may open outside. */
    fun opensOutside(url: String): Boolean = url.substringBefore(':', "").lowercase() in setOf("http", "https", "mailto", "tel")

    /** Only content: documents; of the app's own provider only the downloads it hands out itself. */
    fun allowed(scheme: String?, authority: String?, segments: List<String>, own: String): Boolean {
        if (scheme != "content" || authority == null) return false
        if (authority.substringAfterLast('@') != own) return true
        return segments.firstOrNull() == "downloads" && segments.none { it == ".." || '/' in it }
    }

    // Windows-1252 0x80..0x9F; the five unassigned bytes stand for themselves, so that every byte comes back.
    private const val HIGH = "\u20AC\u0081\u201A\u0192\u201E\u2026\u2020\u2021\u02C6\u2030\u0160\u2039\u0152\u008D\u017D\u008F" +
        "\u0090\u2018\u2019\u201C\u201D\u2022\u2013\u2014\u02DC\u2122\u0161\u203A\u0153\u009D\u017E\u0178"

    private fun bomOf(enc: Enc): ByteArray = when (enc) {
        Enc.Utf8 -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        Enc.Utf16Le -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        Enc.Utf16Be -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
        Enc.Cp1252 -> ByteArray(0)
    }

    private fun charset(enc: Enc) = when (enc) {
        Enc.Utf8 -> Charsets.UTF_8
        Enc.Utf16Le -> Charsets.UTF_16LE
        Enc.Utf16Be -> Charsets.UTF_16BE
        Enc.Cp1252 -> Charsets.ISO_8859_1
    }

    private fun strict(enc: Enc, bytes: ByteArray, from: Int, to: Int): String? = try {
        charset(enc).newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, from, to - from)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    /** Where a cut file ends on a whole character. */
    private fun wholeEnd(enc: Enc, b: ByteArray, from: Int): Int {
        var end = b.size
        if (enc == Enc.Utf8) {
            var lead = end - 1
            while (lead >= from && end - lead < 4 && (b[lead].toInt() and 0xC0) == 0x80) lead--
            if (lead >= from) {
                val c = b[lead].toInt() and 0xFF
                val need = when { c >= 0xF0 -> 4; c >= 0xE0 -> 3; c >= 0xC0 -> 2; else -> 1 }
                if (end - lead < need) end = lead
            }
        } else if (enc != Enc.Cp1252) {
            end -= (end - from) % 2
            if (end - from >= 2) {
                val high = b[if (enc == Enc.Utf16Le) end - 1 else end - 2].toInt() and 0xFC
                if (high == 0xD8) end -= 2
            }
        }
        return end
    }

    private fun looksBinary(text: String): Boolean {
        var odd = 0
        for (c in text) {
            if (c == '\u0000') return true
            // Tab, line and page breaks, and the escape of a coloured log, are text.
            if (c < ' ' && c != '\t' && c != '\n' && c != '\r' && c != '\u000C' && c != '\u001B') odd++
        }
        return odd > text.length / 100
    }

    /** Null when the bytes are not text. [cut]: they are only the start of the file. */
    fun decode(bytes: ByteArray, cut: Boolean = false): Decoded? {
        var enc = Enc.values().firstOrNull { e ->
            val mark = bomOf(e)
            mark.isNotEmpty() && bytes.size >= mark.size && mark.indices.all { bytes[it] == mark[it] }
        }
        var bom = enc != null
        var from = enc?.let { bomOf(it).size } ?: 0
        val tried = enc ?: Enc.Utf8
        var text = strict(tried, bytes, from, if (cut) wholeEnd(tried, bytes, from) else bytes.size)
        if (text != null) enc = tried
        else {
            if (tried != Enc.Utf8) return null
            enc = Enc.Cp1252
            bom = false
            from = 0
            val chars = CharArray(bytes.size) {
                val v = bytes[it].toInt() and 0xFF
                if (v in 0x80..0x9F) HIGH[v - 0x80] else v.toChar()
            }
            text = String(chars)
        }
        if (looksBinary(text)) return null
        val eol = eolOf(text)
        if (eol == Eol.CrLf || eol == Eol.Cr) text = text.replace(eol.chars, "\n")
        return Decoded(text, TextFormat(enc!!, bom, eol))
    }

    private fun eolOf(s: String): Eol {
        var lf = 0
        var crlf = 0
        var cr = 0
        for (i in s.indices) when (s[i]) {
            '\r' -> if (i + 1 < s.length && s[i + 1] == '\n') crlf++ else cr++
            '\n' -> if (i == 0 || s[i - 1] != '\r') lf++
        }
        return when {
            crlf == 0 && cr == 0 -> Eol.Lf
            lf == 0 && cr == 0 -> Eol.CrLf
            lf == 0 && crlf == 0 -> Eol.Cr
            else -> Eol.Mixed
        }
    }

    /** Null when [format]'s encoding cannot hold a character of [text]. */
    fun encode(text: String, format: TextFormat): ByteArray? {
        val s = if (format.eol == Eol.CrLf || format.eol == Eol.Cr) text.replace("\r\n", "\n").replace("\n", format.eol.chars) else text
        val body = if (format.enc != Enc.Cp1252) s.toByteArray(charset(format.enc)) else {
            val out = ByteArray(s.length)
            for (i in s.indices) {
                val c = s[i]
                val high = HIGH.indexOf(c)
                out[i] = when {
                    high >= 0 -> (0x80 + high).toByte()
                    c.code < 0x80 || c.code in 0xA0..0xFF -> c.code.toByte()
                    else -> return null
                }
            }
            out
        }
        return if (format.bom) bomOf(format.enc) + body else body
    }

    /** Blocks of at most [size] characters, broken at line ends; a longer line is broken inside. */
    fun blocks(text: String, size: Int = BLOCK_CHARS): List<String> {
        val out = mutableListOf<String>()
        var at = 0
        while (text.length - at > size) {
            val nl = text.lastIndexOf('\n', at + size)
            if (nl >= at) {
                out += text.substring(at, nl)
                at = nl + 1
            } else {
                var end = at + size
                if (Character.isHighSurrogate(text[end - 1])) end--
                out += text.substring(at, end)
                at = end
            }
        }
        out += text.substring(at)
        return out
    }
}
