package app.egpt.android.notes

/** Text with a selection ([start]..[end], either order), the pure side of a TextFieldValue. */
data class Ed(val text: String, val start: Int = text.length, val end: Int = start) {
    val lo: Int get() = minOf(start, end).coerceIn(0, text.length)
    val hi: Int get() = maxOf(start, end).coerceIn(0, text.length)
    val collapsed: Boolean get() = lo == hi
}

/** Markdown editing steps on [Ed]: Enter continuing lists and the toolbar's buttons. */
object EditorLogic {
    private val item = Regex("^(\\s*)(?:([-*+]) \\[[ xX]\\] |([-*+]) |(\\d{1,9})([.)]) )(.*)$")
    private val anyMarker = Regex("^(\\s*)(?:#{1,6} |[-*+] \\[[ xX]\\] |[-*+] |\\d{1,9}[.)] )?(.*)$")

    private fun lineStart(t: String, pos: Int) = t.lastIndexOf('\n', pos - 1) + 1
    private fun lineEnd(t: String, pos: Int) = t.indexOf('\n', pos).let { if (it < 0) t.length else it }

    /**
     * [old] to [new] was one typed Enter at the end of a list item: the next item's marker is added, or, on an empty
     * item, the marker is removed. Anything else is returned as [new].
     */
    fun continueList(old: Ed, new: Ed): Ed {
        if (!old.collapsed || !new.collapsed) return new
        val p = new.start
        val at = old.start
        if (new.text.length != old.text.length + 1 || p != at + 1 || p > new.text.length) return new
        if (new.text[at] != '\n' || new.text.substring(0, at) != old.text.substring(0, at) || new.text.substring(p) != old.text.substring(at)) return new
        if (at < old.text.length && old.text[at] != '\n') return new
        val ls = lineStart(old.text, at)
        val m = item.matchEntire(old.text.substring(ls, at)) ?: return new
        val indent = m.groupValues[1]
        if (m.groupValues[6].isBlank()) {
            val t = old.text.substring(0, ls) + old.text.substring(at)
            return Ed(t, ls)
        }
        val marker = indent + when {
            m.groupValues[2].isNotEmpty() -> m.groupValues[2] + " [ ] "
            m.groupValues[3].isNotEmpty() -> m.groupValues[3] + " "
            else -> (m.groupValues[4].toLong() + 1).toString() + m.groupValues[5] + " "
        }
        return Ed(new.text.substring(0, p) + marker + new.text.substring(p), p + marker.length)
    }

    /**
     * [old] with its text replaced by [text] (a sync brought another version): the selection moves with the text around it. A cursor before
     * the part that differs stays; after it, it shifts by the change in length; inside it, it goes to the end of the new part.
     */
    fun carry(old: Ed, text: String): Ed {
        val t = old.text
        var p = 0
        val max = minOf(t.length, text.length)
        while (p < max && t[p] == text[p]) p++
        var q = 0
        while (q < max - p && t[t.length - 1 - q] == text[text.length - 1 - q]) q++
        fun at(pos: Int): Int = when {
            pos <= p -> pos
            pos >= t.length - q -> pos + (text.length - t.length)
            else -> text.length - q
        }.coerceIn(0, text.length)
        return Ed(text, at(old.start.coerceIn(0, t.length)), at(old.end.coerceIn(0, t.length)))
    }

    /** Wraps the selection in [open]/[close]; already wrapped, it unwraps; no selection, it puts the cursor between the marks. */
    fun wrap(e: Ed, open: String, close: String = open): Ed {
        val t = e.text
        val lo = e.lo
        val hi = e.hi
        if (e.collapsed) return Ed(t.substring(0, lo) + open + close + t.substring(hi), lo + open.length)
        if (lo >= open.length && t.startsWith(open, lo - open.length) && t.startsWith(close, hi))
            return Ed(t.substring(0, lo - open.length) + t.substring(lo, hi) + t.substring(hi + close.length), lo - open.length, hi - open.length)
        return Ed(t.substring(0, lo) + open + t.substring(lo, hi) + close + t.substring(hi), lo + open.length, hi + open.length)
    }

    /** `[selection]()` with the cursor in the address; no selection, in the text. */
    fun link(e: Ed): Ed {
        val t = e.text
        if (e.collapsed) return Ed(t.substring(0, e.lo) + "[]()" + t.substring(e.hi), e.lo + 1)
        val inner = t.substring(e.lo, e.hi)
        return Ed(t.substring(0, e.lo) + "[" + inner + "]()" + t.substring(e.hi), e.lo + inner.length + 3)
    }

    /** Puts [s] at the cursor, replacing the selection. */
    fun insert(e: Ed, s: String): Ed = Ed(e.text.substring(0, e.lo) + s + e.text.substring(e.hi), e.lo + s.length)

    enum class Kind { Bullet, Numbered, Check }

    /** Each line the selection touches gets the list marker of [kind]; if they all have it already, it is taken off. Blank lines are left alone. */
    fun list(e: Ed, kind: Kind): Ed = mapLines(e) { lines ->
        val body = lines.filter { it.isNotBlank() }
        val has = body.isNotEmpty() && body.all { kindOf(it) == kind }
        var n = 0
        lines.map { l ->
            if (l.isBlank()) l else {
                val m = anyMarker.matchEntire(l)!!
                val rest = m.groupValues[2]
                val ind = m.groupValues[1]
                n++
                if (has) ind + rest else ind + when (kind) {
                    Kind.Bullet -> "- "
                    Kind.Check -> "- [ ] "
                    Kind.Numbered -> "$n. "
                } + rest
            }
        }
    }

    private fun kindOf(l: String): Kind? {
        val m = item.matchEntire(l) ?: return null
        return when {
            m.groupValues[2].isNotEmpty() -> Kind.Check
            m.groupValues[3].isNotEmpty() -> Kind.Bullet
            else -> Kind.Numbered
        }
    }

    /** Cycles the heading level of the lines touched: none, #, ##, ###, none. A list marker is replaced. */
    fun heading(e: Ed): Ed = mapLines(e) { lines ->
        val first = lines.firstOrNull { it.isNotBlank() }
        val level = first?.let { Regex("^(#{1,6}) ").find(it)?.groupValues?.get(1)?.length } ?: 0
        val next = if (level >= 3) 0 else level + 1
        lines.map { l ->
            if (l.isBlank()) l else {
                val rest = anyMarker.matchEntire(l)!!.groupValues.let { it[2] }
                if (next == 0) rest else "#".repeat(next) + " " + rest
            }
        }
    }

    private fun mapLines(e: Ed, f: (List<String>) -> List<String>): Ed {
        val t = e.text
        val from = lineStart(t, e.lo)
        val to = lineEnd(t, e.hi)
        val before = t.substring(from, to).split("\n")
        val after = f(before)
        val joined = after.joinToString("\n")
        val delta = joined.length - (to - from)
        return if (e.collapsed) {
            Ed(t.substring(0, from) + joined + t.substring(to), (e.lo + delta).coerceIn(from, from + joined.length))
        } else {
            Ed(t.substring(0, from) + joined + t.substring(to), from, to + delta)
        }
    }
}
