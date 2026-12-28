package app.egpt.android.notes

import app.egpt.android.data.Note
import app.egpt.android.links.LinkDisplay
import app.egpt.android.links.LinksLog

/** The search and the kind chips of the Notes list. A conflict copy is its original's kind: the ids share the prefix. */
object NotesFilter {
    enum class Kind { Own, Diary, Links }

    fun kindOf(id: String): Kind = when {
        LinksLog.isLinksNote(id) -> Kind.Links
        DiaryLogic.dateOfId(id) != null -> Kind.Diary
        else -> Kind.Own
    }

    /** The kinds that get a chip: those [notes] has and the chosen one; none when there is nothing to choose or clear. */
    fun chips(notes: List<Note>, only: Kind?): List<Kind> {
        val there = notes.map { kindOf(it.id) }.toSet()
        val kinds = Kind.values().filter { it == only || it in there }
        return if (only != null || kinds.size > 1) kinds else emptyList()
    }

    /** [notes] in their order, narrowed to [only] (null for all) and to every word of [query]. */
    fun shown(notes: List<Note>, only: Kind?, query: String): List<Note> =
        notes.filter { (only == null || kindOf(it.id) == only) && LinkDisplay.hasWords(it.text, query) }
}
