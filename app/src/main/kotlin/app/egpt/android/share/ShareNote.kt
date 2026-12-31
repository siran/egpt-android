package app.egpt.android.share

import java.net.URLEncoder

/** A share of files saved as a note: what the note says, what the files are called in it, and attaching each once. */
object ShareNote {
    /** The typed text first (its first line is the title), then the shared text; [fallback] when there is neither. */
    fun body(typed: String, shared: String, fallback: String): String =
        listOf(typed.trim(), shared.trim()).filter { it.isNotEmpty() }.joinToString("\n\n").ifEmpty { fallback }

    /**
     * Names the node keeps as they are (it replaces some characters and numbers a repeat), all different, so that each
     * file's link in the note can be told apart. [files] are name to mime type.
     */
    fun names(files: List<Pair<String, String>>): List<String> {
        val taken = HashSet<String>()
        return files.map { (given, mime) ->
            var name = given.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[<>:\"|?*()\\[\\]\\u0000-\\u001f]"), "_").trim().trimEnd('.').ifEmpty { "file" }
            if ('.' !in name && mime.startsWith("image/")) name += "." + mime.substringAfter('/')
            val stem = name.substringBeforeLast('.')
            val ext = name.substring(stem.length)
            var n = 1
            while (!taken.add(name.lowercase())) name = "$stem-${++n}$ext"
            name
        }
    }

    /** Whether [body] has the link the node writes for file [name] of note [id]. */
    fun linked(body: String, id: String, name: String): Boolean {
        // As JavaScript's encodeURIComponent, which the node uses.
        val enc = URLEncoder.encode(name, "UTF-8").replace("+", "%20").replace("%21", "!").replace("%27", "'").replace("%7E", "~")
        return "($id.files/$enc)" in body
    }

    /**
     * Attaches a file to a note unless it is there already. [sync] puts the note on the node and brings back its text, with
     * the link of an earlier try whose answer was lost. A [body] of null: the note was deleted, so there is nothing to do.
     */
    suspend fun attachOnce(id: String, name: String, sync: suspend () -> Boolean, body: () -> String?, attach: suspend () -> Unit) {
        if (body() == null) return
        if (!sync()) throw java.io.IOException("the note is not on the node yet")
        val text = body() ?: return
        if (!linked(text, id, name)) attach()
    }
}
