package app.egpt.android.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The note editor's toolbar, wide enough to show every button. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h360dp-xxhdpi")
class EditorToolbarScreenshotTest {
    @Test fun noteToolbar() {
        for (mode in listOf("light", "dark")) {
            ThemeState.set(RuntimeEnvironment.getApplication(), mode, "", "")
            captureRoboImage("build/screenshots/editor-toolbar-$mode.png") {
                EgptTheme { Surface(Modifier.width(600.dp)) { Column { EditorToolbar(EditorState("Boiler label"), onImage = {}, onCamera = {}) } } }
            }
        }
    }
}
