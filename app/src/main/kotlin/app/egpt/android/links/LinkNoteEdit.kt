package app.egpt.android.links

import java.time.LocalTime
import java.time.ZoneId

/** Which line of the Links notes a note typed on the Links page goes to: [noteIds] all hold that line; [time] and [url] are its key. */
data class LinkNoteTarget(val noteIds: List<String>, val time: LocalTime, val url: String, val current: String?)

object LinkNoteEdit {
    /**
     * The entry of the link [cleanUrl] to write the note on: the newest one that already has a note (it is the one the page shows
     * first), else the newest. A link shared several times has one entry per share; the other entries keep their own notes.
     * [notes] are (id, body) of the notes held. The line may be in the day's note and in conflict copies of it: every one of them
     * is named, so the page, which prefers whichever holds details, shows the same note whichever it reads.
     */
    fun target(notes: List<Pair<String, String>>, cleanUrl: String, zone: ZoneId = ZoneId.systemDefault()): LinkNoteTarget? {
        val found = notes.filter { LinksLog.isLinksNote(it.first) }.flatMap { (id, body) ->
            LinksLog.parseTimed(id, body, zone).filter { LinkCleaner.clean(it.entry.url) == cleanUrl }.map { id to it }
        }
        if (found.isEmpty()) return null
        val newestFirst = found.sortedByDescending { it.second.entry.ts }
        val pick = (newestFirst.firstOrNull { it.second.entry.note != null } ?: newestFirst.first()).second
        val ids = found.filter { it.second.entry.ts == pick.entry.ts && it.second.entry.url == pick.entry.url }.map { it.first }.distinct()
        return LinkNoteTarget(ids, pick.time, pick.entry.url, pick.entry.note)
    }
}
