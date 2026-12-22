package app.egpt.android.notes

/** Turns the target of a note's image link into a URL on the note's home node. */
object NoteImageUrl {
    private val noteFile = Regex("^(?:\\./)?([A-Za-z0-9_-]{8,64})\\.files/(.+)$")

    /**
     * Absolute http(s) stays as is; `/app/...` is joined to [base]; the node's own `<id>.files/<name>` link
     * becomes `/app/notes/<id>/files/<name>`. Null when the target is none of these.
     */
    fun resolve(base: String, target: String): String? {
        val t = target.trim().replace(" ", "%20")
        val b = base.trim().trimEnd('/')
        if (t.startsWith("http://") || t.startsWith("https://")) return t
        if (t.startsWith("/app/")) return b + t
        val m = noteFile.find(t) ?: return null
        return "$b/app/notes/${m.groupValues[1]}/files/${m.groupValues[2]}"
    }
}
