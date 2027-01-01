package app.egpt.android.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeenTest {
    private val minute = 1_800_000_000_000L - 1_800_000_000_000L % 60_000

    @Test fun anExactMarkClearsUpToItsLine() {
        val shown = listOf(Shown(1, minute + 1_000), Shown(2, minute + 2_000), Shown(3, minute + 3_000))
        assertEquals(setOf(1, 2), Seen.read(shown, Mark(minute + 2_000, 1)))
    }

    @Test fun aMinuteMarkClearsAsManyOfItsMinuteAsSeen() {
        val shown = listOf(Shown(1, minute - 5), Shown(2, minute + 10), Shown(3, minute + 20), Shown(4, minute + 60_000))
        assertEquals(setOf(1, 2), Seen.read(shown, Mark(minute, 1)))
        assertEquals(setOf(1, 2, 3), Seen.read(shown, Mark(minute, 2)))
    }

    @Test fun questionsFailuresAndUntimedStay() {
        val shown = listOf(Shown(1, minute + 1, keep = true), Shown(2, 0), Shown(3, minute + 2))
        assertEquals(setOf(3), Seen.read(shown, Mark(minute + 5, 1)))
        assertEquals(emptySet<Int>(), Seen.read(shown, Mark(0, 0)))
    }

    @Test fun aMarkIsFoundByChatIdThenConversation() {
        val a = Mark(1, 1)
        val b = Mark(2, 1)
        val marks = mapOf("app:fake" to a, "net/fake-group" to b)
        val conversations = mapOf("app:fake.000000000000" to "net/fake-group", "app:fake" to null)
        assertEquals(a, Seen.markFor("app:fake", marks, conversations, sole = false))
        assertEquals(b, Seen.markFor("app:fake.000000000000", marks, conversations, sole = false))
        assertNull(Seen.markFor("app:fake.111111111111", marks, conversations, sole = false))
    }

    @Test fun anItemsOnlyMarkIsItsChats() {
        val only = Mark(3, 1)
        assertEquals(only, Seen.markFor("app:fake.000000000000", mapOf("net/fake-group" to only), emptyMap(), sole = true))
        assertNull(Seen.markFor("app:fake.000000000000", mapOf("net/fake-group" to only), emptyMap(), sole = false))
    }
}
