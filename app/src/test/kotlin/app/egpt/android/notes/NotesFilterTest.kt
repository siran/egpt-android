package app.egpt.android.notes

import app.egpt.android.data.Note
import app.egpt.android.notes.NotesFilter.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class NotesFilterTest {
    private fun note(id: String, text: String = "") = Note(id, text, 0)

    private val notes = listOf(
        note("0001", "# Garden\nBuy a caf\u00e9 table"),
        note("diary-2026-12-20", "# 2026-12-20\ngarden"),
        note("diary-2026-12-21-conflict-web-1"),
        note("links-2026-12-20", "- 09:05 https://garden.example/"),
        note("links-2026-12-21-conflict-web-1"),
    )

    private fun ids(only: Kind?, query: String = "") = NotesFilter.shown(notes, only, query).map { it.id }

    @Test
    fun kindsByIdConflictCopiesWithTheirOriginals() {
        assertEquals(listOf(Kind.Own, Kind.Diary, Kind.Diary, Kind.Links, Kind.Links), notes.map { NotesFilter.kindOf(it.id) })
        assertEquals(Kind.Own, NotesFilter.kindOf("diary-ideas"))
    }

    @Test
    fun narrowedByKindAndByEveryWordKeepingTheOrder() {
        assertEquals(notes.map { it.id }, ids(null))
        assertEquals(listOf("diary-2026-12-20", "diary-2026-12-21-conflict-web-1"), ids(Kind.Diary))
        assertEquals(listOf("0001", "diary-2026-12-20", "links-2026-12-20"), ids(null, "GARDEN"))
        assertEquals(listOf("0001"), ids(null, "cafe garden"))
        assertEquals(listOf("diary-2026-12-20"), ids(Kind.Diary, "garden"))
        assertEquals(emptyList<String>(), ids(Kind.Links, "cafe"))
    }

    @Test
    fun chipsOnlyWithSomethingToChooseOrClear() {
        assertEquals(listOf(Kind.Own, Kind.Diary, Kind.Links), NotesFilter.chips(notes, null))
        assertEquals(emptyList<Kind>(), NotesFilter.chips(notes.take(1), null))
        assertEquals(emptyList<Kind>(), NotesFilter.chips(emptyList(), null))
        assertEquals(listOf(Kind.Own, Kind.Links), NotesFilter.chips(notes.take(1), Kind.Links))
        assertEquals(listOf(Kind.Diary), NotesFilter.chips(emptyList(), Kind.Diary))
    }
}
