package app.egpt.android.data

import app.egpt.android.net.ApiException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class VoiceQueueTest {
    private fun item(id: String, node: String = "n1", at: Long = 1) = VoiceItem(node, "chat", "Chat", id, "audio/ogg", at)

    @Test fun sentOnceThenDeleted() = runBlocking {
        val sends = ArrayList<String>(); val deleted = ArrayList<String>()
        val r = VoiceQueue.drain(listOf(item("a")), "n1", { sends.add(it.clientId) }, { deleted.add(it.clientId) })
        assertEquals(listOf("a"), sends)
        assertEquals(listOf("a"), deleted)
        assertFalse(r.stoppedOnIo)
        // the caller removed it from the queue, so a second flush has nothing to send
        VoiceQueue.drain(emptyList(), "n1", { sends.add(it.clientId) }, { deleted.add(it.clientId) })
        assertEquals(1, sends.size)
    }

    @Test fun ioExceptionKeepsItAndStops() = runBlocking {
        val tried = ArrayList<String>(); val deleted = ArrayList<String>()
        val r = VoiceQueue.drain(listOf(item("a", at = 1), item("b", at = 2)), "n1", { tried.add(it.clientId); throw IOException("down") }, { deleted.add(it.clientId) })
        assertEquals(listOf("a"), tried)
        assertTrue(deleted.isEmpty())
        assertTrue(r.stoppedOnIo)
    }

    @Test fun apiExceptionKeepsItAndContinues() = runBlocking {
        val deleted = ArrayList<String>(); val refused = ArrayList<String>()
        val r = VoiceQueue.drain(
            listOf(item("a", at = 1), item("b", at = 2)), "n1",
            { if (it.clientId == "a") throw ApiException(503, "no") },
            { deleted.add(it.clientId) }, { v, _ -> refused.add(v.clientId) }
        )
        assertEquals(listOf("a"), refused)
        assertEquals(listOf("b"), deleted)
        assertFalse(r.stoppedOnIo)
    }

    @Test fun onlyTheGivenNodeAndOldestFirst() = runBlocking {
        val sends = ArrayList<String>()
        VoiceQueue.drain(listOf(item("late", "n1", 5), item("other", "n2", 1), item("early", "n1", 2)), "n1", { sends.add(it.clientId) })
        assertEquals(listOf("early", "late"), sends)
    }

    private fun file(id: String, note: String, at: Long) = item(id, at = at).copy(noteId = note, name = "$id.png")

    @Test fun aRefusedFileHoldsBackTheLaterFilesOfItsNoteOnly() = runBlocking {
        val tried = ArrayList<String>(); val deleted = ArrayList<String>()
        VoiceQueue.drain(
            listOf(file("a", "note-one", 1), file("b", "note-one", 2), file("c", "note-two", 3), item("v", at = 4)), "n1",
            { tried.add(it.clientId); if (it.clientId == "a") throw ApiException(503, "no") }, { deleted.add(it.clientId) }
        )
        assertEquals(listOf("a", "c", "v"), tried)
        assertEquals(listOf("c", "v"), deleted)
    }

    @Test fun aRetryOfSeveralFilesSendsOnlyThoseStillWaitingInOrder() = runBlocking {
        val queue = mutableListOf(file("c", "note-one", 3), file("a", "note-one", 1), file("b", "note-one", 2))
        val tried = ArrayList<String>()
        var down = true
        suspend fun flush() = VoiceQueue.drain(
            queue.toList(), "n1", { tried.add(it.clientId); if (down && it.clientId == "b") throw IOException("down") }, { queue.remove(it) }
        )
        flush()
        down = false
        flush()
        assertEquals(listOf("a", "b", "b", "c"), tried)
        assertTrue(queue.isEmpty())
    }

    @Test fun heldIsSkippedUntilReleased() = runBlocking {
        val sends = ArrayList<String>()
        val held = item("a").copy(held = true)
        VoiceQueue.drain(listOf(held), "n1", { sends.add(it.clientId) })
        assertTrue(sends.isEmpty())
        VoiceQueue.drain(listOf(held.copy(held = false)), "n1", { sends.add(it.clientId) })
        assertEquals(listOf("a"), sends)
    }

    @Test fun permanentCodesFailOnceAndAreNotRetried() = runBlocking {
        for (code in listOf(400, 403, 404, 410, 413, 415)) {
            var items = listOf(item("a"))
            val tries = ArrayList<String>(); val failed = ArrayList<String>()
            val send: suspend (VoiceItem) -> Unit = { tries.add(it.clientId); throw ApiException(code, "HTTP $code: nope") }
            VoiceQueue.drain(items, "n1", send, onFailed = { v, why -> failed.add(why); items = items.map { x -> if (x.clientId == v.clientId) x.copy(failed = why) else x } })
            assertEquals("code $code", 1, failed.size)
            assertTrue(failed[0].contains("$code"))
            VoiceQueue.drain(items, "n1", send, onFailed = { _, why -> failed.add(why) })
            assertEquals("code $code retried", 1, tries.size)
        }
    }

    @Test fun transientCodesAreKeptAndRetried() = runBlocking {
        for (code in listOf(401, 408, 429, 500, 503)) {
            val items = listOf(item("a"))
            val tries = ArrayList<String>(); val failed = ArrayList<String>(); val refused = ArrayList<String>()
            val send: suspend (VoiceItem) -> Unit = { tries.add(it.clientId); throw ApiException(code, "HTTP $code") }
            repeat(2) { VoiceQueue.drain(items, "n1", send, onRefused = { v, _ -> refused.add(v.clientId) }, onFailed = { _, w -> failed.add(w) }) }
            assertEquals("code $code", 2, tries.size)
            assertEquals(2, refused.size)
            assertTrue(failed.isEmpty())
        }
    }

    @Test fun permanentClassification() {
        assertTrue(VoiceQueue.isPermanent(403)); assertTrue(VoiceQueue.isPermanent(413))
        assertFalse(VoiceQueue.isPermanent(408)); assertFalse(VoiceQueue.isPermanent(429))
        assertFalse(VoiceQueue.isPermanent(401)) // lost pairing: kept and retried once paired again
        assertFalse(VoiceQueue.isPermanent(503)); assertFalse(VoiceQueue.isPermanent(200))
    }

    @Test fun tooShortIsDiscarded() {
        assertTrue(VoiceQueue.tooShort(0))
        assertTrue(VoiceQueue.tooShort(999))
        assertFalse(VoiceQueue.tooShort(1000))
    }
}
