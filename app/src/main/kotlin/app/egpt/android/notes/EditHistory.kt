package app.egpt.android.notes

/**
 * Undo and redo over snapshots of the editor. A burst of typing is one step: a change within [coalesceMs] of the
 * previous one joins it unless it types whitespace; [atomic] changes (toolbar, list continuation) are steps of their own.
 */
class EditHistory(private val limit: Int = 200, private val coalesceMs: Long = 500) {
    private val past = ArrayDeque<Ed>()
    private val future = ArrayDeque<Ed>()
    private var lastAt = Long.MIN_VALUE

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /** [from] was replaced by [to] at time [now]. A change of selection alone is not recorded. */
    fun record(from: Ed, to: Ed, now: Long, atomic: Boolean = false) {
        if (from.text == to.text) return
        val typedSpace = to.text.length == from.text.length + 1 && to.collapsed && to.start > 0 && to.text[to.start - 1].isWhitespace()
        val join = !atomic && past.isNotEmpty() && lastAt != Long.MIN_VALUE && now - lastAt <= coalesceMs && !typedSpace
        if (!join) {
            past.addLast(from)
            if (past.size > limit) past.removeFirst()
        }
        future.clear()
        lastAt = if (atomic) Long.MIN_VALUE else now
    }

    fun undo(current: Ed): Ed? {
        val prev = past.removeLastOrNull() ?: return null
        future.addLast(current)
        lastAt = Long.MIN_VALUE
        return prev
    }

    fun redo(current: Ed): Ed? {
        val next = future.removeLastOrNull() ?: return null
        past.addLast(current)
        lastAt = Long.MIN_VALUE
        return next
    }

    fun clear() {
        past.clear(); future.clear(); lastAt = Long.MIN_VALUE
    }
}
