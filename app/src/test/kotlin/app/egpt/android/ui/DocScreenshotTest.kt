package app.egpt.android.ui

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.egpt.android.doc.DocKind
import app.egpt.android.doc.DocUi
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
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

/** The document screen with made-up files. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h780dp-xxhdpi")
class DocScreenshotTest {
    private val looks = listOf("cream" to "french-toast", "dark" to "dark")
    private val none = DocActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {})

    private fun look(mode: String) = ThemeState.set(RuntimeEnvironment.getApplication(), mode, "", "")

    private fun shoot(name: String, content: @Composable ColumnScope.() -> Unit) {
        for ((label, mode) in looks) {
            look(mode)
            captureRoboImage("build/screenshots/$name-$label.png") {
                EgptTheme { Surface(Modifier.size(360.dp, 780.dp)) { Column { content() } } }
            }
        }
    }

    private fun ui(name: String, kind: DocKind) = DocUi(name = name, kind = kind, loading = false)

    private val letter = "Dear Robin,\n\nThe key of the shed is under the blue pot. Water the lemon tree twice a week, and do not let the cat " +
        "into the greenhouse, whatever it says.\n\nSee you in spring,\nSasha"
    private val markdown = "# Lake house\n\nBring the **blue folder** and *both* chargers.\n\n## List\n- soup\n- bread\n- [x] tickets\n- [ ] map\n\n" +
        "> The ferry leaves at nine.\n\n```\ngate code: 0000\n```\n\n[Timetable](https://example.org/ferry)"
    private val page = "<!doctype html>\n<html>\n  <body>\n    <h1>Ferry times</h1>\n    <p>Every <b>two hours</b> from nine.</p>\n  </body>\n</html>\n"

    @Test fun documents() {
        val plain = EditorState(letter)
        shoot("doc-plain") { DocContent(ui("letter.txt", DocKind.Plain), plain, false, true, none) }
        val md = EditorState(markdown)
        shoot("doc-markdown") { DocContent(ui("lake-house-packing-and-travel.md", DocKind.Markdown), md, false, true, none) }
        val html = EditorState(page)
        shoot("doc-html-text") { DocContent(ui("ferry.html", DocKind.Html).copy(source = true), html, false, true, none) }
        val long = EditorState((1..900).joinToString("\n") { "09:%02d:00 INFO made-up line %d".format(it % 60, it) })
        shoot("doc-log-blocks") { DocContent(ui("server.log", DocKind.Code), long, false, true, none) }
        val edit = EditorState(markdown, lists = true)
        edit.replaceText("$markdown\nOne more line")
        shoot("doc-editor") { DocContent(ui("lake-house.md", DocKind.Markdown).copy(editing = true), edit, true, true, none) }
        val yaml = EditorState("name: demo\nports:\n  - 8080\n")
        shoot("doc-editor-writable") { DocContent(ui("demo.yaml", DocKind.Code).copy(editing = true, writable = true), yaml, false, true, none) }
        shoot("doc-not-text") {
            DocContent(ui("data.log", DocKind.Code).copy(failure = app.egpt.android.R.string.doc_not_text), EditorState(), false, false, none)
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun unsavedChanges() {
        for ((label, mode) in looks) {
            look(mode)
            val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            val activity = controller.get()
            val state = EditorState(letter)
            val asking = ui("letter.txt", DocKind.Plain).copy(editing = true, askLeave = true)
            activity.setContent {
                EgptTheme {
                    Surface(Modifier.fillMaxSize()) {
                        Column { DocContent(asking, state, true, true, none) }
                        DocDialogs(asking, none)
                    }
                }
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            captureScreenRoboImage("build/screenshots/doc-unsaved-$label.png")
            // Nothing may be left on the looper: Compose's one dispatcher would stall for the tests after this one.
            activity.setContent {}
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        }
    }
}
