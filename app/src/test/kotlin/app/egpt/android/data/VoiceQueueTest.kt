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
            { if (it.clientId == "a") throw ApiException(400, "no") },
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

    @Test fun tooShortIsDiscarded() {
        assertTrue(VoiceQueue.tooShort(0))
        assertTrue(VoiceQueue.tooShort(999))
        assertFalse(VoiceQueue.tooShort(1000))
    }
}
