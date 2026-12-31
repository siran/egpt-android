package app.egpt.android.data

import android.app.Application
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceStoreTest {
    @Test fun aNotesFileWaitsWithItsBytesNameAndNote() {
        val ctx = RuntimeEnvironment.getApplication()
        val copy = File(ctx.cacheDir, "copy").apply { writeText("bytes") }
        val v = VoiceItem("n1", NOTES_CHAT, "Notes", "id-1", "image/png", 5, noteId = "note-0001", name = "shot.png")
        VoiceStore.enqueue(ctx, copy, v)
        val kept = VoiceStore.pending(ctx).single()
        assertEquals(v, kept)
        assertEquals("shot.png", kept.fileName)
        assertEquals("bytes", VoiceStore.audio(ctx, kept).readText())
        assertFalse(copy.exists())
        VoiceStore.delete(ctx, kept)
        assertTrue(VoiceStore.pending(ctx).isEmpty())
    }
}
