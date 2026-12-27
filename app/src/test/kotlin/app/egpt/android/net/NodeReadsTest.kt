package app.egpt.android.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeReadsTest {
    @Test fun onlyTheListedPaths() {
        listOf("chats", "conversations", "pending", "node/work", "search?q=fake%20word&n=5").forEach {
            assertTrue(it, NodeReads.allowedPath(it))
        }
        listOf(
            "", "status", "chats/", "/chats", "chats?x=1", "Chats", "chats/c1/messages", "node", "search", "search?",
            "search?q=..", "search?q=//x", "search?q=a#b", "search?q=a\\b", "search?q=a\nb", "search?q=a\u0000", "../chats"
        ).forEach { assertFalse(it, NodeReads.allowedPath(it)) }
    }

    @Test fun theAnswerIsSafelyQuoted() {
        val js = NodeReads.answer("r\"1", 200, "a\"b\\c\nd\u2028e\u2029")
        assertTrue(js, js.contains("""{"id":"r\"1","status":200,"body":"a\"b\\c\nd\u2028e\u2029"}"""))
        assertFalse(js.any { it == '\n' || it == '\u2028' || it == '\u2029' })
    }

    @Test fun sixAtATimeTheRestWait() = runBlocking {
        val slots = ReadSlots()
        val gate = CompletableDeferred<Unit>()
        var started = 0
        val jobs = List(8) { launch { slots.run { started++; gate.await() } } }
        yield()
        assertEquals(6, started)
        gate.complete(Unit)
        jobs.joinAll()
        assertEquals(8, started)
    }
}
