package app.egpt.android.doc

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import app.egpt.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DocViewModelTest {
    private lateinit var docs: FakeDocs

    @Before fun provider() { docs = FakeDocs.start() }

    /** The reads and writes run on real IO threads: the main looper is run until what they report is there. */
    private fun await(done: () -> Boolean) {
        val until = System.nanoTime() + 30_000_000_000L
        while (!done()) {
            check(System.nanoTime() < until) { "timed out" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun intent(name: String, writable: Boolean) = Intent(Intent.ACTION_VIEW, FakeDocs.uri(name))
        .addFlags(if (writable) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else Intent.FLAG_GRANT_READ_URI_PERMISSION)

    private fun open(name: String, writable: Boolean, state: Bundle? = null) = DocViewModel(RuntimeEnvironment.getApplication()).also { vm ->
        vm.start(intent(name, writable), state)
        await { !vm.ui.loading }
    }

    @Test fun savingKeepsTheEncodingAndLineEndings() {
        val mark = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        docs.file("a.txt").writeBytes(mark + "one\r\ntwo".toByteArray())
        val vm = open("a.txt", writable = true)
        assertTrue(vm.ui.writable)
        vm.edit()
        vm.editor.replaceText("one\nthree")
        assertTrue(vm.dirty)
        vm.save()
        await { !vm.dirty }
        assertEquals((mark + "one\r\nthree".toByteArray()).toList(), docs.file("a.txt").readBytes().toList())
    }

    @Test fun leavingAsksOnlyWithUnsavedChanges() {
        docs.file("a.txt").writeText("one")
        val clean = open("a.txt", writable = true)
        clean.leave()
        assertTrue(clean.ui.done)
        val vm = open("a.txt", writable = true)
        vm.editor.replaceText("two")
        vm.leave()
        assertTrue(vm.ui.askLeave)
        assertFalse(vm.ui.done)
        vm.discard()
        assertTrue(vm.ui.done)
        assertEquals("one", docs.file("a.txt").readText())
    }

    @Test fun aReadOnlyFileIsSavedAsACopyThatIsThenEdited() {
        docs.file("locked.txt").writeText("one")
        docs.file("copy.txt").writeText("")
        val vm = open("locked.txt", writable = false)
        assertFalse(vm.ui.writable)
        vm.editor.replaceText("two")
        vm.saveCopy(FakeDocs.uri("copy.txt"))
        await { !vm.dirty }
        assertEquals("copy.txt", vm.ui.name)
        assertTrue(vm.ui.writable)
        vm.editor.replaceText("three")
        vm.save()
        await { !vm.dirty }
        assertEquals("three", docs.file("copy.txt").readText())
        assertEquals("one", docs.file("locked.txt").readText())
    }

    @Test fun unsavedTextComesBackFromSavedState() {
        docs.file("a.txt").writeText("one")
        val long = "word ".repeat(DocLogic.BUNDLE_CHARS / 4)
        val vm = open("a.txt", writable = true)
        vm.edit()
        vm.editor.replaceText(long)
        val state = Bundle()
        vm.saveState(state)
        val back = open("a.txt", writable = true, state = state)
        assertEquals(long, back.editor.text)
        assertTrue(back.dirty)
        assertTrue(back.ui.editing)
        docs.file("a.txt").delete()
        val gone = open("a.txt", writable = true, state = state)
        assertEquals(long, gone.editor.text)
        assertEquals(R.string.doc_gone, gone.ui.message)
        assertFalse(gone.ui.writable)
    }

    @Test fun aBinaryFileAndAPrivatePathAreNotShown() {
        docs.file("a.log").writeBytes(ByteArray(64))
        assertEquals(R.string.doc_not_text, open("a.log", writable = false).ui.failure)
        val vm = DocViewModel(RuntimeEnvironment.getApplication())
        val path = RuntimeEnvironment.getApplication().filesDir.resolve("secret.txt").apply { writeText("mine") }
        vm.start(Intent(Intent.ACTION_VIEW, android.net.Uri.fromFile(path)), null)
        await { !vm.ui.loading }
        assertEquals(R.string.doc_cant_open, vm.ui.failure)
        assertEquals("", vm.editor.text)
    }
}
