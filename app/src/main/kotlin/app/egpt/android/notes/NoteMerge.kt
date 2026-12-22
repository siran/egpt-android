package app.egpt.android.notes

/**
 * Three-way merge of one note's text: [base] is what an editor started from (or last wrote), [mine] what it holds now,
 * [theirs] what the store holds now. Nothing typed is ever dropped: when the edits cannot be joined, [merge] says so (null)
 * and the caller keeps [mine] as a conflict copy.
 */
object NoteMerge {
    /** The result of joining the edits, or null when both changed the same part of the text. */
    fun merge(base: String, mine: String, theirs: String): String? {
        if (mine == theirs) return mine
        if (mine == base) return theirs
        if (theirs == base) return mine
        val m = Change.of(base, mine)
        val t = Change.of(base, theirs)
        val bothInsertAtOnePoint = m.start == m.end && t.start == t.end && m.start == t.start
        if (bothInsertAtOnePoint) return base.substring(0, m.start) + t.text + m.text + base.substring(m.start)
        val apart = m.end <= t.start || t.end <= m.start
        if (!apart) return null
        val (first, second) = if (m.start <= t.start) m to t else t to m
        return base.substring(0, first.start) + first.text + base.substring(first.end, second.start) + second.text + base.substring(second.end)
    }

    /** The new text replaces `base[start, end)`. */
    private data class Change(val start: Int, val end: Int, val text: String) {
        companion object {
            fun of(base: String, now: String): Change {
                var p = 0
                val max = minOf(base.length, now.length)
                while (p < max && base[p] == now[p]) p++
                var s = 0
                while (s < max - p && base[base.length - 1 - s] == now[now.length - 1 - s]) s++
                return Change(p, base.length - s, now.substring(p, now.length - s))
            }
        }
    }

    /** The id of a conflict copy of [id] made on this device, in the node's shape (`<id>-conflict-<device>-<digits>`, 64 characters at most). */
    fun copyId(id: String, ts: Long): String {
        val tail = "-conflict-local-$ts"
        return id.take(64 - tail.length) + tail
    }
}
