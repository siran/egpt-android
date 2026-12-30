package app.egpt.android.doc

import android.app.Application
import android.os.Bundle
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DocIoTest {
    private val app get() = RuntimeEnvironment.getApplication()

    /** The real file, whose first [failures] writes stop after [after] bytes. */
    private class Failing(private val real: DocFile, private var failures: Int, private val after: Int) : DocFile by real {
        var deleted = false
        override fun output(): OutputStream {
            val out = real.output()
            if (failures-- <= 0) return out
            return object : FilterOutputStream(out) {
                override fun write(b: ByteArray) {
                    out.write(b, 0, after)
                    throw IOException("no space")
                }
            }
        }
        override fun delete() { deleted = true }
    }

    private fun doc(name: String, text: String): Pair<File, UriFile> {
        val file = FakeDocs.start().file(name).apply { writeText(text) }
        return file to UriFile(app.contentResolver, FakeDocs.uri(name))
    }

    @Test fun aWritableFileTakesTheNewContentWithNoTail() {
        val (file, doc) = doc("a.txt", "a long old content")
        assertEquals(Written.Ok, DocIo.write(doc, "new".toByteArray()))
        assertEquals("new", file.readText())
    }

    @Test fun aReadOnlyFileIsLeftAsItWas() {
        val (file, doc) = doc("locked.txt", "old")
        assertEquals(Written.Denied, DocIo.write(doc, "new".toByteArray()))
        assertEquals("old", file.readText())
    }

    @Test fun aWriteFailingHalfWayPutsTheOldContentBack() {
        val (file, doc) = doc("a.txt", "the old content")
        assertEquals(Written.Failed, DocIo.write(Failing(doc, 1, 3), "the new content".toByteArray()))
        assertEquals("the old content", file.readText())
    }

    @Test fun itSaysSoWhenTheOldContentCannotBePutBack() {
        val (_, doc) = doc("a.txt", "the old content")
        assertEquals(Written.Damaged, DocIo.write(Failing(doc, 2, 3), "the new content".toByteArray()))
    }

    @Test fun aFailedNewCopyIsRemoved() {
        val (_, doc) = doc("copy.txt", "")
        val failing = Failing(doc, 1, 3)
        assertEquals(Written.Failed, DocIo.write(failing, "the new content".toByteArray(), fresh = true))
        assertEquals(true, failing.deleted)
    }

    @Test fun readingStopsAtTheLimit() {
        doc("a.txt", "0123456789")
        val r = DocIo.read(app.contentResolver, FakeDocs.uri("a.txt"), 4)
        assertEquals("0123", String(r.bytes))
        assertEquals(true, r.cut)
        assertFalse(DocIo.read(app.contentResolver, FakeDocs.uri("a.txt"), 10).cut)
    }

    @Test fun longUnsavedTextGoesToAFileThatIsRemoved() {
        val dir = File(app.filesDir, "doc-drafts")
        val drafts = Drafts(dir)
        val short = Bundle()
        drafts.put(short, "a few words")
        assertEquals("a few words", drafts.get(short))
        assertNull(dir.listFiles())
        val long = "x".repeat(DocLogic.BUNDLE_CHARS + 1)
        val state = Bundle()
        drafts.put(state, long)
        assertNull(state.getString("text"))
        assertEquals(long, drafts.get(state))
        drafts.delete(state)
        assertEquals(0, dir.listFiles()!!.size)
    }
}
