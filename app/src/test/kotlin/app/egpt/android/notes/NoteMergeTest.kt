package app.egpt.android.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteMergeTest {
    private val base = "# 2026-12-21\n\nwoke up\n"

    @Test fun untouchedSideTakesTheOther() {
        assertEquals("b", NoteMerge.merge("a", "a", "b"))
        assertEquals("b", NoteMerge.merge("a", "b", "a"))
        assertEquals("b", NoteMerge.merge("a", "b", "b"))
    }

    @Test fun typingAtTheTopAndASectionAddedAtTheEndBothSurvive() {
        val mine = "# 2026-12-21 (monday)\n\nwoke up\n"
        val theirs = base + "\n## 20:15\nvoice note\n"
        assertEquals("# 2026-12-21 (monday)\n\nwoke up\n\n## 20:15\nvoice note\n", NoteMerge.merge(base, mine, theirs))
        assertEquals(NoteMerge.merge(base, mine, theirs), NoteMerge.merge(base, theirs, mine))
    }

    @Test fun twoAppendsAtTheEndKeepBoth() {
        val mine = base + "typed late\n"
        val theirs = base + "\n## 20:15\nvoice note\n"
        val r = NoteMerge.merge(base, mine, theirs)!!
        assertTrue(r.contains("typed late") && r.contains("voice note") && r.startsWith(base.trimEnd()))
    }

    @Test fun theSameLineChangedTwiceIsAConflict() {
        assertNull(NoteMerge.merge("one\ntwo\nthree\n", "one\nTWO\nthree\n", "one\n2\nthree\n"))
    }

    @Test fun nothingIsLostInAMerge() {
        val b = "a\nb\nc\nd\n"
        val r = NoteMerge.merge(b, "a\nB\nc\nd\n", "a\nb\nc\nD\n")!!
        assertEquals("a\nB\nc\nD\n", r)
    }

    @Test fun copyIdKeepsTheNodesShapeAndLength() {
        val id = "7d7644f8-4054-4045-97cb-fe5efba25f64"
        val c = NoteMerge.copyId(id, 1797900762331L)
        assertTrue(c.length <= 64)
        assertTrue(Regex("^[A-Za-z0-9_-]{8,64}$").matches(c))
        assertTrue(Regex("-conflict-[A-Za-z0-9_-]{1,16}-\\d+$").containsMatchIn(c))
        assertTrue(NoteMerge.isCopyOf(c, id))
        assertTrue(!NoteMerge.isCopyOf(id, id))
        assertTrue(!NoteMerge.isCopyOf(c, "8" + id.drop(1)))
        assertEquals("diary-2026-12-21-conflict-local-5", NoteMerge.copyId("diary-2026-12-21", 5))
    }
}
