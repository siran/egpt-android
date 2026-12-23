package app.egpt.android.notes

import app.egpt.android.data.Note
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinsLogicTest {
    private fun n(id: String) = Note(id, id, 0)

    @Test fun renderAndParseRoundTrip() {
        val ids = listOf("b", "a-1", "c")
        assertEquals(ids, PinsLogic.parse(PinsLogic.render(ids)))
        assertEquals(emptyList<String>(), PinsLogic.parse(PinsLogic.render(emptyList())))
        assertEquals(emptyList<String>(), PinsLogic.parse(null))
    }

    @Test fun parseIgnoresNoiseAndDuplicates() {
        assertEquals(listOf("a", "b"), PinsLogic.parse("# Pinned notes\n\nhello\n- a\n-\n- b \n- a\n"))
    }

    @Test fun toggleAppendsThenRemoves() {
        val one = PinsLogic.toggle(listOf("a"), "b")
        assertEquals(listOf("a", "b"), one)
        assertEquals(listOf("b"), PinsLogic.toggle(one, "a"))
    }

    @Test fun pinnedFirstInPinOrderThenTheRest() {
        val notes = listOf(n("x"), n("y"), n("z"), n(PinsLogic.ID))
        assertEquals(listOf("z", "x", "y"), PinsLogic.order(notes, listOf("z", "gone", "x")).map { it.id })
    }

    @Test fun pinsNoteNeverShown() {
        assertEquals(emptyList<Note>(), PinsLogic.order(listOf(n(PinsLogic.ID), n("app-pins-conflict-d-1")), listOf(PinsLogic.ID)))
        assertTrue(PinsLogic.isPinsNote("app-pins-conflict-d-1"))
        assertFalse(PinsLogic.isPinsNote("app-pinsx"))
    }

    @Test fun mergeKeepsRemoteOrderThenLocalOnly() {
        val r = PinsLogic.render(listOf("a", "b"))
        val l = PinsLogic.render(listOf("c", "a"))
        assertEquals(listOf("a", "b", "c"), PinsLogic.parse(PinsLogic.merge(r, l)))
    }

    @Test fun aPinRemovedHereStaysRemovedWithTheBase() {
        val base = PinsLogic.render(listOf("a", "b"))
        val remote = PinsLogic.render(listOf("a", "b", "c"))
        val local = PinsLogic.render(listOf("a"))
        assertEquals(listOf("a", "c"), PinsLogic.parse(PinsLogic.merge(remote, local, base)))
        assertEquals(listOf("a", "b", "c"), PinsLogic.parse(PinsLogic.merge(remote, local)))
    }
}
