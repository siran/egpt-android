package app.egpt.android.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AskButtonsTest {
    private fun ask(vararg c: String) = Ask("grp@g.us", "p5", c.toList())

    @Test fun noChoicesIsYesNoAndKeepsReply() {
        val b = AskButtons.of(ask(), "Yes", "No")
        assertEquals(listOf(AskButton("Yes", "yes"), AskButton("No", "no")), b)
        assertTrue(AskButtons.keepsReply(b))
    }

    @Test fun twoChoicesAreNumberedAndKeepReply() {
        val b = AskButtons.of(ask("uno", "dos"), "Yes", "No")
        assertEquals(listOf(AskButton("uno", "1"), AskButton("dos", "2")), b)
        assertTrue(AskButtons.keepsReply(b))
    }

    @Test fun threeChoicesFillTheSlotsAndDropReply() {
        val b = AskButtons.of(ask("a", "b", "c"), "Yes", "No")
        assertEquals(listOf("1", "2", "3"), b.map { it.answer })
        assertFalse(AskButtons.keepsReply(b))
    }

    @Test fun moreThanThreeShowTheFirstTwoAndKeepReply() {
        val b = AskButtons.of(ask("a", "b", "c", "d"), "Yes", "No")
        assertEquals(listOf(AskButton("a", "1"), AskButton("b", "2")), b)
        assertTrue(AskButtons.keepsReply(b))
    }

    @Test fun longLabelsAreCut() {
        val b = AskButtons.of(ask("x".repeat(60), "y"), "Yes", "No")
        assertEquals(24, b[0].label.length)
    }
}
