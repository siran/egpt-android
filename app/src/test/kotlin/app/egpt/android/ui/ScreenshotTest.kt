package app.egpt.android.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.egpt.android.data.Note
import app.egpt.android.data.Outbox
import app.egpt.android.links.LinkChat
import app.egpt.android.links.LinkGroup
import app.egpt.android.links.LinkMark
import app.egpt.android.links.LinkShare
import app.egpt.android.notes.DiaryChat
import app.egpt.android.notes.DiaryItem
import app.egpt.android.notes.DiaryLogic
import app.egpt.android.notes.DiaryResult
import app.egpt.android.notes.NotesFilter
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A picture of each list screen, with made-up data, in the looks to compare. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h780dp-xxhdpi")
class ScreenshotTest {
    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 12, 27)

    private class Look(val name: String, val mode: String, val accent: String = "", val accent2: String = "")

    private val looks = listOf(
        Look("toast", "french-toast"), Look("toast-accent", "french-toast", "#4f46e5", "#d99a00"),
        Look("light", "light"), Look("dark", "dark")
    )

    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    private fun at(month: Int, day: Int, h: Int, m: Int, year: Int = 2026) = LocalDateTime.of(year, month, day, h, m).atZone(zone).toInstant().toEpochMilli()

    private fun shoot(name: String, only: List<Look> = looks, content: @Composable () -> Unit) {
        for (look in only) {
            ThemeState.set(RuntimeEnvironment.getApplication(), look.mode, look.accent, look.accent2)
            captureRoboImage("build/screenshots/$name-${look.name}.png") {
                EgptTheme { Surface(Modifier.size(360.dp, 780.dp)) { Column { content() } } }
            }
        }
    }

    private val pins = listOf("note-pinned")
    private val notes = listOf(
        Note("note-pinned", "Packing list for the lake house", at(12, 20, 8, 5)),
        Note("note-1", "Call the plumber about the kitchen sink before the weekend, and ask about the boiler too", at(12, 27, 19, 3)),
        Note("links-2026-12-27", "# Links 2026-12-27", at(12, 27, 16, 20)),
        Note("diary-2026-12-27", "# 2026-12-27", at(12, 27, 9, 37)),
        Note("links-2026-12-27-conflict-web-1", "# Links 2026-12-27", at(12, 27, 9, 36)),
        Note("note-out", "Running late, start without me", at(12, 26, 23, 49), Outbox("n", "lake", "c", "Robin", "ob", sent = true, sentAt = at(12, 26, 23, 55))),
        Note("note-wait", "Bring the blue folder", at(12, 26, 18, 2), Outbox("n", "lake", "c", "Sasha", "ob2")),
        Note("note-2", "Soup recipe", at(12, 23, 12, 0)),
        Note("diary-2026-12-22", "# 2026-12-22", at(12, 22, 22, 12)),
        Note("note-3", "Gift ideas", at(12, 4, 10, 0)),
        Note("note-4", "Bike service record", at(11, 18, 10, 0))
    )

    @Composable
    private fun notesScreen(only: NotesFilter.Kind? = null, query: String = "", failed: Boolean = false) = NotesContent(
        NotesFilter.shown(notes, only, query), pins, NotesFilter.chips(notes, only), only, query,
        if (failed) "Notes not synced with lake: timeout" else "Synced with lake at 19:57 (hill ok)", failed, today, zone, LazyListState(),
        {}, {}, {}, {}, {}
    )

    @Test fun notes() {
        shoot("notes") { notesScreen() }
        shoot("notes-failed-filtered", looks.take(1)) { notesScreen(NotesFilter.Kind.Links, failed = true) }
        shoot("notes-search", looks.take(1)) { notesScreen(query = "links") }
        // The end of the list: the older months and the sync line.
        shoot("notes-end", looks.take(1)) {
            NotesContent(notes.takeLast(4), emptyList(), emptyList(), null, "", "Synced with lake at 19:57 (hill ok)", false, today, zone, LazyListState(), {}, {}, {}, {}, {})
        }
    }

    private fun link(url: String, title: String?, ts: Long, note: String? = null, source: String? = null, sent: String? = null, got: String? = null) = LinkGroup(
        url, ts, listOfNotNull(title), listOf(LinkShare(ts, source)), listOfNotNull(sent?.let { LinkMark(ts, it) }),
        listOfNotNull(got?.let { LinkMark(ts, it) }), listOfNotNull(note)
    )

    private val links = listOf(
        link("https://www.youtube.com/watch?v=aaaa", "How to fold a fitted sheet without losing your mind · Tidy Corner", at(12, 27, 16, 20), "laundry day", "YouTube"),
        link("https://www.example.org/recipes/lentil-soup", "Lentil soup with lemon", at(12, 27, 16, 13), "dinner this week", "Firefox", sent = "Robin · telegram"),
        link("https://chess.example.com/play/pawnstorm", "Play chess with pawnstorm", at(12, 27, 12, 56), source = "Chess"),
        link("https://youtu.be/bbbb", "Cómo cambiar la rueda de una bicicleta paso a paso, sin herramientas especiales y en menos de diez minutos, explicado para principiantes", at(12, 26, 11, 58), "para el sábado", "YouTube", got = "Sasha · Ride Club · whatsapp.1"),
        link("https://museum.example.net/exhibitions/winter", null, at(12, 23, 9, 36)),
        link("https://weather.example.com/week", "The week ahead", at(12, 2, 9, 36), source = "Chrome", sent = "Family · whatsapp.1")
    )
    private val linkChats = listOf(LinkChat("a", "Robin"), LinkChat("b", "Ride Club"), LinkChat("c", "Family"))
    private val noLinkActions = LinkActions({}, {}, {}, {}, {}, {})

    @Composable
    private fun linksScreen(unfolded: String? = null, query: String = "", onlyKey: String? = null) =
        LinksContent(true, links, linkChats, onlyKey, query, unfolded, true, today, zone, LazyListState(), {}, {}, noLinkActions)

    @Test fun links() {
        shoot("links") { linksScreen() }
        shoot("links-unfolded", looks.take(1)) { linksScreen(links[1].url, "soup", "a") }
    }

    private fun picture(): Bitmap {
        val b = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(0xFF7FB3D5.toInt())
        c.drawCircle(60f, 80f, 45f, Paint().apply { color = 0xFF4E8A55.toInt() })
        return b
    }

    private val day = listOf(
        DiaryItem(at(12, 27, 19, 3), "note", "Call the plumber about the kitchen sink"),
        DiaryItem(at(12, 27, 19, 0), "media", "IMG.jpg", "Ride Club", caption = "the view from the top of the hill, worth every metre"),
        DiaryItem(at(12, 27, 17, 40), "voice", "20261227-174000-voice.ogg", "Family", caption = "Voice note from Sasha"),
        DiaryItem(at(12, 27, 17, 35), "link", "https://www.example.org/recipes/lentil-soup-with-lemon-and-cumin", "Robin"),
        DiaryItem(at(12, 27, 12, 10), "media", "tickets.pdf", "Family"),
        DiaryItem(at(12, 27, 9, 5), "media", "clip.mp4", "Ride Club")
    )
    private val dayChats = listOf("Ride Club", "Family", "Robin").map { DiaryChat(it, it) }

    @Composable
    private fun diaryScreen(preview: Boolean = false, searching: Boolean = false, query: String = "", onlyKey: String? = null) {
        val picture = picture()
        val rows = DiaryLogic.narrowed(day, onlyKey).map { it to (it.caption ?: it.title) }.filter { (i, label) -> DiaryLogic.matches(i, label, null, query) }
        DiaryContent(
            today, today, zone, preview, searching, query, DiaryResult(day, true), rows, false,
            dayChats, true, onlyKey, LazyListState(), false,
            { modifier ->
                if (preview) DiaryCard(modifier) { MarkdownPreview("# 2026-12-27\n\nQuiet day. Fixed the gate.", {}, Modifier.padding(16.dp), api = null) }
                else DiaryNoteBox(EditorState("# 2026-12-27\n\nQuiet day. Fixed the gate."), false, {}, modifier)
            },
            { if (it.title == "IMG.jpg") picture else null },
            DiaryActions({}, {}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {})
        )
    }

    @Test fun diary() {
        shoot("diary") { diaryScreen() }
        shoot("diary-search", looks.take(1)) { diaryScreen(preview = true, searching = true, query = "hill", onlyKey = "Ride Club") }
    }

    /** The bar alone, and beside it what the Chats page is given to draw the same (bar-<look>.json). */
    @Test fun tabBar() {
        val tabs = listOf(
            BarTab("Notes", "Notes"), BarTab("Links", "Links"), BarTab("Chats", "Chats"), BarTab("Settings", "Settings"),
            BarTab("plugin:demo", "Demo", 3)
        )
        val given = HashMap<String, String>()
        for (look in looks) {
            ThemeState.set(RuntimeEnvironment.getApplication(), look.mode, look.accent, look.accent2)
            captureRoboImage("build/screenshots/bar-${look.name}.png") {
                EgptTheme {
                    given[look.name] = pageBar(BarSpec(tabs, "Chats", 2340, 0), 100)
                    Surface(Modifier.size(360.dp, 780.dp)) { Box(contentAlignment = Alignment.BottomCenter) { AppTabBar(tabs, "Chats") {} } }
                }
            }
            val json = JSONObject(given.getValue(look.name))
            assertEquals(780.0, json.getDouble("height"), 0.01)
            assertEquals("Demo", json.getJSONArray("tabs").getJSONObject(4).getString("label"))
            File("build/screenshots/bar-${look.name}.json").writeText(json.toString())
        }
    }

    @Test fun settings() {
        shoot("settings") {
            SettingsContent(
                SettingsValues(
                    NodesState.UP, "lake and hill connected", "7 of 7 switches on", "Off", "Speaker, transcribed on the node", "Automatic",
                    "French toast", "Automatic (phone)", "HD, location not kept", "Version 1.2.3, up to date"
                ),
                ScrollState(0), {}, {}
            )
        }
    }
}
