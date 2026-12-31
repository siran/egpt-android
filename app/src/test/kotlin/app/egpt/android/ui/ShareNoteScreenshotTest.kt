package app.egpt.android.ui

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.egpt.android.ShareDraft
import app.egpt.android.Shared
import app.egpt.android.net.Being
import app.egpt.android.share.GroupDest
import app.egpt.android.share.ShareDest
import app.egpt.android.share.ShareTo
import app.egpt.android.target.Recipient
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.time.Duration
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The two steps of saving shared pictures as a note, with made-up data; the pictures are plain blocks. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h780dp-xxhdpi")
class ShareNoteScreenshotTest {
    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))

    @OptIn(ExperimentalRoborazziApi::class)
    private fun shoot(name: String, content: @Composable () -> Unit) {
        for (mode in listOf("light", "dark")) {
            ThemeState.set(RuntimeEnvironment.getApplication(), mode, "", "")
            val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            val activity = controller.get()
            activity.setContent { EgptTheme { Surface(Modifier.fillMaxSize()) { content() } } }
            idle()
            captureScreenRoboImage("build/screenshots/$name-$mode.png")
            // Nothing may be left on the looper for the tests after this one.
            activity.setContent {}
            idle()
            controller.pause().stop().destroy()
            idle()
        }
    }

    @Test fun destinations() {
        val group = GroupDest("n", "lake", "c", "Garden club", "whatsapp", listOf(Being("ada", "", "")), 1)
        val own = Recipient("ada", "Ada", null, "n")
        shoot("share-files-to") {
            DestStep(
                ShareDraft(), listOf(group), listOf(own), listOf(ShareDest.Notes.key), links = false, notes = true,
                files = true, busy = false, nodeCount = 1, nodeName = { "lake" }, onPick = {}, onDismiss = {}
            )
        }
    }

    @Test fun save() {
        val shared = Shared(null, listOf(Uri.parse("content://demo/1"), Uri.parse("content://demo/2")))
        val draft = ShareDraft().apply { note = "Boiler label" }
        shoot("share-save-note") {
            NoteStep(shared, draft, ShareTo(ShareDest.Notes), onConfirm = {}, preview = { _, size ->
                Box(Modifier.size(size).background(MaterialTheme.colorScheme.tertiary))
            })
        }
    }
}
