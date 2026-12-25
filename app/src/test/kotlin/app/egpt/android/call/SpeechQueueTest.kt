package app.egpt.android.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechQueueTest {
    private fun queue() = SpeechQueue().apply { add("One.", "en"); add("Two.", "en"); add("Tres.", "es") }

    @Test fun oneLanguageAtATimeUpToTheLimit() {
        val q = queue()
        assertEquals("One. Two." to "en", q.take(100))
        assertEquals("Tres." to "es", q.take(100))
        assertNull(q.take(100))
        assertEquals("One." to "en", queue().take(5))
    }

    @Test fun whatWasStoppedIsSaidAgainInOrder() {
        val q = queue()
        q.take(100)
        assertTrue(q.putBack())
        q.add("Four.", "es")
        assertEquals("One. Two." to "en", q.take(100))
        q.done()
        assertEquals("Tres. Four." to "es", q.take(100))
    }

    @Test fun whatWasSaidOrClearedDoesNotComeBack() {
        val q = queue()
        q.take(100)
        q.done()
        assertFalse(q.putBack())
        q.take(100)
        q.clear()
        assertFalse(q.putBack())
        assertTrue(q.isEmpty)
    }
}
