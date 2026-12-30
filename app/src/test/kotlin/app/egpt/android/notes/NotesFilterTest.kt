package app.egpt.android.notes

import app.egpt.android.data.Note
import app.egpt.android.notes.NotesFilter.Kind
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class NotesFilterTest {
    private fun note(id: String, text: String = "") = Note(id, text, 0)

    private val savedId = "saved-0123456789abcdefghijkl"
    private val savedText = "\u2605 Sam \u00b7 Garden club\n\n> garden at nine\n\negpt-saved:\n  ts: 1796219200000\n  title: Club\n"

    private val notes = listOf(
        note("0001", "# Garden\nBuy a caf\u00e9 table"),
        note("diary-2026-12-20", "# 2026-12-20\n\n## 09:05\nthe garden gate"),
        note("diary-2026-12-22", "# 2026-12-22\n"),
        note("diary-2026-12-21-conflict-web-1"),
        note("links-2026-12-20", "- 09:05 https://garden.example/"),
        note("links-2026-12-21-conflict-web-1"),
        note(savedId, savedText),
        note("saved-zzzzzzzzzzzzzzzzzzzzzz", "a garden note that only has the id of a saved one"),
        note("saved-0123456789abcdef-conflict-local-1", savedText),
    )

    @Test fun kinds() {
        assertEquals(
            listOf(Kind.Own, Kind.Diary, Kind.Diary, Kind.Diary, Kind.Links, Kind.Links, Kind.Saved, Kind.Own, Kind.Own),
            notes.map { NotesFilter.kindOf(it) }
        )
        assertEquals(Kind.Own, NotesFilter.kindOf(note("diary-ideas")))
    }

    @Test fun ownNotesAndAnyConflictCopy() {
        assertEquals(
            listOf("0001", "diary-2026-12-21-conflict-web-1", "links-2026-12-21-conflict-web-1", "saved-zzzzzzzzzzzzzzzzzzzzzz", "saved-0123456789abcdef-conflict-local-1"),
            NotesFilter.own(notes, "").map { it.id }
        )
        assertEquals(listOf("0001"), NotesFilter.own(notes, "cafe GARDEN").map { it.id })
    }

    @Test fun aSearchAlsoFindsWrittenDiaryDays() {
        assertEquals(emptyList<DiaryMatch>(), NotesFilter.diary(notes, " "))
        assertEquals(listOf(DiaryMatch(LocalDate.of(2026, 12, 20), "the garden gate")), NotesFilter.diary(notes, "gate"))
        // A heading alone is nothing written.
        assertEquals(emptyList<DiaryMatch>(), NotesFilter.diary(notes, "2026-12-22"))
    }

    @Test fun theLineUnderATitle() {
        assertEquals("Buy a caf\u00e9 table", NotesFilter.snippet("# Garden\n\nBuy a caf\u00e9 table"))
        assertEquals("socks and a map", NotesFilter.snippet("Packing\n![a](/x.jpg)\n- [ ] **socks** and a map"))
        assertEquals("", NotesFilter.snippet("Books to read"))
    }

    @Test fun aDayIsWrittenOnlyBeyondItsHeading() {
        val d = LocalDate.of(2026, 12, 22)
        assertEquals(false, DiaryLogic.written(d, DiaryLogic.newBody(d)))
        assertEquals(false, DiaryLogic.written(d, "\n# 2026-12-22\n\n  \n"))
        assertEquals(true, DiaryLogic.written(d, "# 2026-12-22\n\nquiet"))
        assertEquals(true, DiaryLogic.written(d, "quiet"))
        assertEquals("\n\n- [ ] x", DiaryLogic.body(d, "# 2026-12-22\n\n- [ ] x"))
        assertEquals(setOf(LocalDate.of(2026, 12, 20)), DiaryLogic.writtenDays(notes, YearMonth.of(2026, 12)))
        assertEquals(emptySet<LocalDate>(), DiaryLogic.writtenDays(notes, YearMonth.of(2026, 11)))
    }
}
