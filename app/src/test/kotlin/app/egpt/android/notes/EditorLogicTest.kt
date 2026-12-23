package app.egpt.android.notes

import org.junit.Assert.assertEquals
import org.junit.Test

class EditorLogicTest {
    /** Types Enter at the cursor of [t] (marked with |) and returns the result with | at its cursor. */
    private fun enter(t: String): String {
        val at = t.indexOf('|')
        val plain = t.replace("|", "")
        val old = Ed(plain, at)
        val new = Ed(plain.substring(0, at) + "\n" + plain.substring(at), at + 1)
        return show(EditorLogic.continueList(old, new))
    }

    private fun show(e: Ed) = if (e.collapsed) e.text.substring(0, e.lo) + "|" + e.text.substring(e.lo) else e.text.substring(0, e.lo) + "[" + e.text.substring(e.lo, e.hi) + "]" + e.text.substring(e.hi)

    private fun ed(t: String): Ed {
        val a = t.indexOf('[')
        if (a < 0) { val c = t.indexOf('|'); return Ed(t.replace("|", ""), c) }
        val b = t.indexOf(']')
        return Ed(t.replace("[", "").replace("]", ""), a, b - 1)
    }

    @Test fun bulletContinues() {
        assertEquals("- a\n- |", enter("- a|"))
        assertEquals("* a\n* |", enter("* a|"))
        assertEquals("x\n  - a\n  - |\ny", enter("x\n  - a|\ny"))
    }

    @Test fun numberIncrements() {
        assertEquals("1. a\n2. |", enter("1. a|"))
        assertEquals("9) a\n10) |", enter("9) a|"))
    }

    @Test fun checkboxContinuesUnchecked() {
        assertEquals("- [ ] a\n- [ ] |", enter("- [ ] a|"))
        assertEquals("- [x] a\n- [ ] |", enter("- [x] a|"))
    }

    @Test fun emptyItemEndsTheList() {
        assertEquals("a\n|", enter("a\n- |"))
        assertEquals("|", enter("1. |"))
        assertEquals("- a\n|", enter("- a\n  - [ ] |"))
    }

    @Test fun notAtEndOfLineOrNotAListIsUntouched() {
        assertEquals("- a\n|b", enter("- a|b"))
        assertEquals("hello\n|", enter("hello|"))
        assertEquals("# t\n|", enter("# t|"))
    }

    @Test fun otherChangesAreUntouched() {
        val old = Ed("- a", 3)
        val typed = Ed("- ab", 4)
        assertEquals(typed, EditorLogic.continueList(old, typed))
        val pasted = Ed("- a\n\n", 5)
        assertEquals(pasted, EditorLogic.continueList(old, pasted))
        val sel = Ed("- a", 0, 3)
        val replaced = Ed("\n", 1)
        assertEquals(replaced, EditorLogic.continueList(sel, replaced))
    }

    @Test fun wrapSelection() {
        assertEquals("a **[b]** c", show(EditorLogic.wrap(ed("a [b] c"), "**")))
        assertEquals("a **|** c", show(EditorLogic.wrap(ed("a | c"), "**")))
    }

    @Test fun wrapAgainUnwraps() {
        assertEquals("a [b] c", show(EditorLogic.wrap(ed("a **[b]** c"), "**")))
    }

    @Test fun linkWithAndWithoutSelection() {
        assertEquals("[site](|)", show(EditorLogic.link(ed("[site]"))))
        assertEquals("[|]()", show(EditorLogic.link(ed("|"))))
    }

    @Test fun insertReplacesSelection() {
        assertEquals("a X| c", show(EditorLogic.insert(ed("a [b] c"), "X")))
    }

    @Test fun bulletOnSeveralLinesAndOff() {
        val on = EditorLogic.list(ed("[a\n\nb]"), EditorLogic.Kind.Bullet)
        assertEquals("[- a\n\n- b]", show(on))
        assertEquals("[a\n\nb]", show(EditorLogic.list(on, EditorLogic.Kind.Bullet)))
    }

    @Test fun numberedCountsFromOneAndSwitchesKind() {
        val n = EditorLogic.list(ed("[a\nb]"), EditorLogic.Kind.Numbered)
        assertEquals("[1. a\n2. b]", show(n))
        assertEquals("[- [ ] a\n- [ ] b]", show(EditorLogic.list(n, EditorLogic.Kind.Check)))
    }

    @Test fun listKeepsIndentAndCursorFollows() {
        assertEquals("  - ab|", show(EditorLogic.list(ed("  ab|"), EditorLogic.Kind.Bullet)))
        assertEquals("x\n- a|", show(EditorLogic.list(ed("x\na|"), EditorLogic.Kind.Bullet)))
    }

    @Test fun headingCycles() {
        val h1 = EditorLogic.heading(ed("a|"))
        assertEquals("# a|", show(h1))
        val h2 = EditorLogic.heading(h1)
        assertEquals("## a|", show(h2))
        val h3 = EditorLogic.heading(h2)
        assertEquals("### a|", show(h3))
        assertEquals("a|", show(EditorLogic.heading(h3)))
    }

    @Test fun headingReplacesListMarker() {
        assertEquals("# a|", show(EditorLogic.heading(ed("- a|"))))
    }

    @Test fun carryKeepsACursorBeforeTheChangeAndShiftsOneAfterIt() {
        val old = Ed("hello world", 2)
        assertEquals(Ed("hello brave world", 2), EditorLogic.carry(old, "hello brave world"))
        val after = Ed("hello world", 11)
        assertEquals(Ed("hello brave world", 17), EditorLogic.carry(after, "hello brave world"))
        assertEquals(Ed("say hello world", 15), EditorLogic.carry(after, "say hello world"))
    }

    @Test fun carryPutsACursorInsideTheChangeAtItsEnd() {
        val inside = Ed("one two three", 6)
        assertEquals(Ed("one 2 three", 5), EditorLogic.carry(inside, "one 2 three"))
    }

    @Test fun carryKeepsASelectionAndNeverLeavesTheText() {
        assertEquals(Ed("ab", 1, 2), EditorLogic.carry(Ed("abc", 1, 3), "ab"))
        assertEquals(Ed("", 0, 0), EditorLogic.carry(Ed("abc", 3), ""))
    }
}
