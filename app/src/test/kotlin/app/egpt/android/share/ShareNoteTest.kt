package app.egpt.android.share

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareNoteTest {
    private val id = "note-0001"

    @Test fun theTypedTextComesFirstThenTheSharedText() {
        assertEquals("Boiler label\nby the door\n\nseen today", ShareNote.body(" Boiler label\nby the door ", "seen today\n", "Photo"))
        assertEquals("seen today", ShareNote.body("  ", "seen today", "Photo"))
        assertEquals("Boiler label", ShareNote.body("Boiler label", "", "Photo"))
        assertEquals("Photo", ShareNote.body("", " ", "Photo"))
    }

    @Test fun namesStayInOrderDifferentAndAsTheNodeKeepsThem() {
        val names = ShareNote.names(
            listOf("shot.png" to "image/png", "Shot.png" to "image/png", "a/b: (1)?.pdf" to "application/pdf", "file" to "image/jpeg", " " to "text/plain")
        )
        assertEquals(listOf("shot.png", "Shot-2.png", "b_ _1__.pdf", "file.jpeg", "file"), names)
    }

    @Test fun theNodesLinkIsRecognised() {
        assertTrue(ShareNote.linked("Photo\n\n![my shot.png](note-0001.files/my%20shot.png)", id, "my shot.png"))
        assertTrue(ShareNote.linked("![año.png](note-0001.files/a%C3%B1o.png)", id, "año.png"))
        assertFalse(ShareNote.linked("Photo\nmy shot.png", id, "my shot.png"))
        assertFalse(ShareNote.linked("![a](other-id1.files/shot.png)", id, "shot.png"))
    }

    /** A node's note, and the phone's copy of it that a sync brings up to date. */
    private class Fake(var up: Boolean = true) {
        var node = "Boiler label"
        var phone: String? = "Boiler label"
        var attached = 0
        var answerLost = false

        suspend fun tryIt() = ShareNote.attachOnce(
            "note-0001", "shot.png", sync = { if (up) phone = node; up }, body = { phone },
            attach = {
                attached++
                node += "\n![shot.png](note-0001.files/shot.png)"
                if (answerLost) throw IOException("timeout")
            }
        )
    }

    @Test fun aRetryAfterALostAnswerDoesNotAttachTwice() = runBlocking {
        val f = Fake().apply { answerLost = true }
        assertThrows(IOException::class.java) { runBlocking { f.tryIt() } }
        f.answerLost = false
        f.tryIt()
        assertEquals(1, f.attached)
    }

    @Test fun nothingIsAttachedUntilTheNodeHasTheNote() = runBlocking {
        val f = Fake(up = false)
        assertThrows(IOException::class.java) { runBlocking { f.tryIt() } }
        assertEquals(0, f.attached)
        f.up = true
        f.tryIt()
        assertEquals(1, f.attached)
    }

    @Test fun aDeletedNoteTakesNoFile() = runBlocking {
        val f = Fake().apply { phone = null }
        f.tryIt()
        assertEquals(0, f.attached)
    }
}
