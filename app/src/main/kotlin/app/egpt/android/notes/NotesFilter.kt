package app.egpt.android.notes

import app.egpt.android.data.Note
import app.egpt.android.links.LinkDisplay
import app.egpt.android.links.LinksLog
import java.time.LocalDate

/** A diary day the Notes search found, and its line that says why. */
data class DiaryMatch(val date: LocalDate, val line: String)

/** Which notes each view of the Notes tab lists. */
object NotesFilter {
    enum class Kind { Own, Saved, Diary, Links }

    /** A saved note that does not read as one is an own note, so it is not lost. */
    fun kindOf(n: Note): Kind = when {
        SavedLogic.isSavedId(n.id) && SavedLogic.parseBody(n.text) != null -> Kind.Saved
        LinksLog.isLinksNote(n.id) -> Kind.Links
        DiaryLogic.dateOfId(n.id) != null -> Kind.Diary
        else -> Kind.Own
    }

    /** The Notes view: own notes, and a conflict copy of any kind, which no other view shows; narrowed to every word of [query]. */
    fun own(notes: List<Note>, query: String): List<Note> =
        notes.filter { (it.isConflict || kindOf(it) == Kind.Own) && LinkDisplay.hasWords(it.text, query) }

    /** The diary days whose text matches a typed [query], the latest first. */
    fun diary(notes: List<Note>, query: String): List<DiaryMatch> {
        if (query.isBlank()) return emptyList()
        return notes.mapNotNull { n ->
            val date = DiaryLogic.dateOfId(n.id)?.takeIf { n.id == DiaryLogic.noteId(it) } ?: return@mapNotNull null
            if (!DiaryLogic.written(date, n.text) || !LinkDisplay.hasWords(n.text, query)) return@mapNotNull null
            val lines = plainLines(DiaryLogic.body(date, n.text))
            DiaryMatch(date, lines.firstOrNull { LinkDisplay.hasWords(it, query) } ?: lines.firstOrNull().orEmpty())
        }.sortedByDescending { it.date }
    }

    /** The line under a note's title: the next one with words. */
    fun snippet(text: String): String = plainLines(text).drop(1).firstOrNull().orEmpty()

    private val MARKS = Regex("^(?:(?:#{1,6}|>|[-*+]|[0-9]+\\.)\\s+|\\[[ xX]]\\s*)+")

    private fun plainLines(text: String): List<String> = text.lines()
        .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("![") }
        .map { plain(it.replace(MARKS, "")) }.filter { it.isNotBlank() }

    /** Markdown marks off one line. */
    fun plain(line: String): String = MarkdownParse.inline(line).joinToString("") { it.text }.trim()
}
