package app.egpt.android.notes

import app.egpt.android.notes.SyncMerge.Kind
import app.egpt.android.notes.SyncMerge.Plan
import app.egpt.android.notes.SyncMerge.Side
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMergeTest {
    private fun plan(
        mine: String, theirs: String, base: String?, kind: Kind = Kind.Plain,
        agreed: Boolean = true, localUnchanged: Boolean = false, remoteUnchanged: Boolean = false, same: Boolean = false,
        mineDeleted: Boolean = false, theirsDeleted: Boolean = false
    ) = SyncMerge.decide(kind, Side(mine, mineDeleted), Side(theirs, theirsDeleted), base, agreed, localUnchanged, remoteUnchanged, same)

    private fun keptWithoutCopy(p: Plan) = p is Plan.Keep && p.copy == null

    @Test fun todaysSequenceKeepsThePhonesText() {
        // base "a", the phone types "a b c", the node holds "a b" (the phone's earlier push) at a revision it raised itself
        assertTrue(keptWithoutCopy(plan("a b c", "a b", base = "a")))
        // the base is "a b": the node's text equals it, only its revision moved
        assertTrue(keptWithoutCopy(plan("a b c", "a b", base = "a b", remoteUnchanged = true)))
        // and without any stored base (an install from 0.26.1) the hash still says the node's text is the agreed one
        assertTrue(keptWithoutCopy(plan("a b c", "a b", base = null, remoteUnchanged = true)))
    }

    @Test fun nothingToDoWhenBothHoldTheSame() {
        assertTrue(plan("x", "x", "x", same = true) is Plan.Agreed)
    }

    @Test fun localUnchangedTakesTheNodesVersion() {
        assertTrue(plan("old", "new", "old", localUnchanged = true) is Plan.Take)
        assertTrue(plan("old", "", "old", localUnchanged = true, theirsDeleted = true) is Plan.Take)
    }

    @Test fun editsOnDifferentLinesAreJoined() {
        val p = plan("ONE\ntwo\nthree\n", "one\ntwo\nTHREE\n", "one\ntwo\nthree\n")
        assertEquals("ONE\ntwo\nTHREE\n", (p as Plan.Join).text)
    }

    @Test fun overlappingEditsKeepThePhonesTextAndTheNodesAsTheCopy() {
        val p = plan("one 2", "one TWO", "one two") as Plan.Keep
        assertEquals("one TWO", p.copy)
    }

    @Test fun withoutABaseTheTwoTextsAreBothKept() {
        val p = plan("alpha", "beta", null) as Plan.Keep
        assertEquals("beta", p.copy)
    }

    @Test fun aTextHoldingTheOtherWholeStands() {
        assertTrue(keptWithoutCopy(plan("a b c", "b", base = null)))
        assertEquals("a b c", (plan("b", "a b c", base = null) as Plan.Join).text)
        assertEquals("a b c", (plan("a b", "a b c", base = "a") as Plan.Join).text)
        assertTrue(keptWithoutCopy(plan("typed", "", base = "z")))
        assertEquals("theirs", (plan("", "theirs", base = "z") as Plan.Join).text)
    }

    @Test fun aDeletionIsNotUndoneByALongerTextOnTheOtherSide() {
        // the phone took " c" out, the node added " d" to the agreed "a b c"
        assertEquals("a b d", (plan("a b", "a b c d", base = "a b c") as Plan.Join).text)
        // the node took " b" out, the phone added " c" to the agreed "a b"
        assertEquals("a c", (plan("a b c", "a", base = "a b") as Plan.Join).text)
    }

    @Test fun deletedOnOneSideEditedOnTheOtherKeepsTheEdit() {
        // the node deleted it, the phone edited it: the edit stays
        assertTrue(keptWithoutCopy(plan("edited", "", "old", theirsDeleted = true)))
        // the phone deleted it, the node edited it: the edit comes back
        assertTrue(plan("", "edited", "old", mineDeleted = true) is Plan.Take)
        // the phone deleted it and the node only moved its revision: the deletion goes on
        assertTrue(keptWithoutCopy(plan("", "old", "old", mineDeleted = true, remoteUnchanged = true)))
    }

    @Test fun linksAndPinsNotesHaveTheirOwnJoin() {
        assertTrue(plan("m", "t", "b", kind = Kind.Links) is Plan.JoinLinks)
        assertTrue(plan("m", "t", "b", kind = Kind.Pins) is Plan.JoinPins)
        // still silent when only the node's revision moved
        assertTrue(keptWithoutCopy(plan("m", "b", "b", kind = Kind.Links, remoteUnchanged = true)))
    }

    @Test fun theNodesCopyIsRecognisedByIdAndBody() {
        assertTrue(SyncMerge.isOwnCopy("n1", "n1-conflict-phone-1766400000000", "a b c\n", "a b c"))
        // a node cuts a long id short to keep the copy's at 64 characters
        val id = "7d7644f8-4054-4045-97cb-fe5efba25f64"
        assertTrue(SyncMerge.isOwnCopy(id, id.take(32) + "-conflict-PH-S000A-1766400000000", "a b c", "a b c"))
        assertFalse(SyncMerge.isOwnCopy(id, id.take(31) + "-conflict-PH-S000A-1766400000000", "a b c", "a b c"))
        assertFalse(SyncMerge.isOwnCopy("n1", "n1", "a b c", "a b c"))
        assertFalse(SyncMerge.isOwnCopy("n1", "n2-conflict-phone-1766400000000", "a b c", "a b c"))
        assertFalse(SyncMerge.isOwnCopy("n1", "n1-conflict-phone-1766400000000", "something else", "a b c"))
        assertFalse(SyncMerge.isOwnCopy("n1", "n1-conflict-", "  ", "  "))
    }

    @Test fun aCopyIsDeletedOnlyWhenItsTextIsCertainlyInTheNote() {
        assertTrue(SyncMerge.copyDeletable("a b c", "a b c", "a b c"))
        assertTrue(SyncMerge.copyDeletable("a b c", null, "x a b c y"))
        assertTrue(SyncMerge.copyDeletable("a b c", "a b c\n", "joined text"))
        assertFalse(SyncMerge.copyDeletable("a b c", "a b c d", "joined"))
        assertFalse(SyncMerge.copyDeletable("a b c", null, null))
        assertFalse(SyncMerge.copyDeletable("  ", "  ", "  "))
    }

    @Test fun oneConflictMakesOneCopy() {
        assertTrue(SyncMerge.hasCopy(listOf("node text\n"), "node text"))
        assertFalse(SyncMerge.hasCopy(listOf("other"), "node text"))
    }

    @Test fun replicasAreSkippedCaseInsensitivelyAndOnlyIfNotYetSynced() {
        val nodes = listOf("id-1" to "Alpha", "id-2" to "Beta", "id-3" to "gamma", "id-4" to "")
        val rep = SyncMerge.names(listOf(" BETA ", "Gamma", "", "alpha"))
        assertEquals(setOf("id-2", "id-3"), SyncMerge.replicasToSkip(nodes, rep, setOf("id-1")))
        assertEquals(setOf("id-3"), SyncMerge.replicasToSkip(nodes, rep, setOf("id-1", "id-2")))
        assertEquals(emptySet<String>(), SyncMerge.replicasToSkip(nodes, SyncMerge.names(emptyList()), setOf("id-1")))
    }
}
