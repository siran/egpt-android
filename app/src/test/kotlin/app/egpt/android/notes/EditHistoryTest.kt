package app.egpt.android.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditHistoryTest {
    private fun e(t: String) = Ed(t)

    @Test fun burstOfTypingIsOneStep() {
        val h = EditHistory()
        h.record(e(""), e("a"), 0)
        h.record(e("a"), e("ab"), 100)
        h.record(e("ab"), e("abc"), 300)
        assertEquals(e(""), h.undo(e("abc")))
        assertFalse(h.canUndo)
    }

    @Test fun pauseStartsANewStep() {
        val h = EditHistory()
        h.record(e(""), e("a"), 0)
        h.record(e("a"), e("ab"), 1000)
        assertEquals(e("a"), h.undo(e("ab")))
        assertEquals(e(""), h.undo(e("a")))
    }

    @Test fun typedSpaceStartsANewStep() {
        val h = EditHistory()
        h.record(e(""), e("ab"), 0)
        h.record(e("ab"), e("ab "), 50)
        h.record(e("ab "), e("ab c"), 100)
        assertEquals(e("ab"), h.undo(e("ab c")))
        assertEquals(e(""), h.undo(e("ab")))
    }

    @Test fun atomicStepsStandAlone() {
        val h = EditHistory()
        h.record(e("a"), e("**a**"), 0, atomic = true)
        h.record(e("**a**"), e("**a**b"), 10)
        assertEquals(e("**a**"), h.undo(e("**a**b")))
        assertEquals(e("a"), h.undo(e("**a**")))
    }

    @Test fun redoRestoresAndNewEditClearsIt() {
        val h = EditHistory()
        h.record(e("a"), e("ab"), 0)
        assertEquals(e("a"), h.undo(e("ab")))
        assertTrue(h.canRedo)
        assertEquals(e("ab"), h.redo(e("a")))
        h.undo(e("ab"))
        h.record(e("a"), e("ax"), 5000)
        assertFalse(h.canRedo)
        assertNull(h.redo(e("ax")))
    }

    @Test fun typingAfterUndoIsANewStep() {
        val h = EditHistory()
        h.record(e("a"), e("ab"), 0)
        h.undo(e("ab"))
        h.record(e("a"), e("ax"), 10)
        assertEquals(e("a"), h.undo(e("ax")))
    }

    @Test fun selectionOnlyChangesAreNotRecorded() {
        val h = EditHistory()
        h.record(Ed("a", 0), Ed("a", 1), 0)
        assertFalse(h.canUndo)
    }

    @Test fun historyIsBounded() {
        val h = EditHistory(limit = 3)
        for (i in 1..10) h.record(e("x".repeat(i)), e("x".repeat(i + 1)), i * 10_000L)
        var n = 0
        var cur = e("x".repeat(11))
        while (true) { cur = h.undo(cur) ?: break; n++ }
        assertEquals(3, n)
    }

    @Test fun undoWithNothingIsNull() {
        assertNull(EditHistory().undo(e("a")))
    }
}
