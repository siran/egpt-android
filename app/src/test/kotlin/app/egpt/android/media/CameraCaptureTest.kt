package app.egpt.android.media

import android.app.Activity
import android.app.Application
import app.egpt.android.share.ShareNote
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
class CameraCaptureTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private fun shot(bytes: String) = CameraCapture.newFile(ctx).apply { writeText(bytes) }

    @Test fun aCancelledOrEmptyCaptureIsDeleted() {
        val cancelled = shot("bytes")
        assertFalse(CameraCapture.taken(Activity.RESULT_CANCELED, cancelled))
        assertFalse(cancelled.exists())
        val empty = shot("")
        assertFalse(CameraCapture.taken(Activity.RESULT_OK, empty))
        assertFalse(empty.exists())
        val good = shot("bytes")
        assertTrue(CameraCapture.taken(Activity.RESULT_OK, good))
        assertTrue(good.exists())
        good.delete()
    }

    @Test fun thePhotosNameIsKeptInTheNoteSoItsLinkIsRecognised() {
        val name = CameraCapture.newFile(ctx).name
        assertEquals(listOf(name), ShareNote.names(listOf(name to "image/jpeg")))
        assertTrue(ShareNote.linked("Photo\n![$name](note-0001.files/$name)", "note-0001", name))
    }

    @Test fun oldPhotosAreSweptAndRecentOnesStay() {
        val dir = CameraCapture.newFile(ctx).parentFile!!
        val old = File(dir, "IMG_1.jpg").apply { writeText("x"); setLastModified(System.currentTimeMillis() - 25L * 60 * 60 * 1000) }
        val recent = File(dir, "IMG_2.jpg").apply { writeText("x") }
        CameraCapture.newFile(ctx)
        assertFalse(old.exists())
        assertTrue(recent.exists())
        recent.delete()
    }
}
