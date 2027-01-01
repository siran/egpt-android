package app.egpt.android.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import app.egpt.android.R
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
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
import app.egpt.android.notes.DiaryMatch
import app.egpt.android.notes.Saved
import app.egpt.android.notes.SavedRef
import java.time.DayOfWeek
import java.time.YearMonth
import androidx.compose.foundation.layout.ColumnScope
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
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

    /** The three views of the Notes tab are drawn whole, on the day of the approved mockup. */
    private val now = LocalDate.of(2026, 12, 29)

    private val cream = Look("cream", "french-toast", "#4f46e5", "#d99a00")
    private val tabLooks = listOf(cream, Look("dark", "dark"))

    private fun tab(name: String, view: NotesView, only: List<Look> = tabLooks, width: Int = 360, content: @Composable ColumnScope.() -> Unit) {
        for (look in only) {
            ThemeState.set(RuntimeEnvironment.getApplication(), look.mode, look.accent, look.accent2)
            captureRoboImage("build/screenshots/$name-${look.name}.png") {
                EgptTheme {
                    Surface(Modifier.size(width.dp, 780.dp)) {
                        val bar = listOf(R.string.tab_notes, R.string.tab_links, R.string.tab_chats, R.string.tab_settings).map { stringResource(it) }
                        AppFrame(bar.mapIndexed { i, l -> BarTab("$i", l) }, "0", detail = false, onPick = {}) { NotesFrame(view, {}, content) }
                    }
                }
            }
        }
    }

    private val pins = listOf("note-pinned")
    private val notes = listOf(
        Note("note-pinned", "Packing list\nsocks, charger, the blue folder", at(12, 20, 8, 5)),
        Note("note-1", "Call the plumber\nkitchen sink, ask about the boiler", at(12, 29, 19, 3)),
        Note("note-2", "Ideas for the garden\n- lemon tree by the wall", at(12, 29, 11, 40)),
        Note("note-3", "Recipe: lentil soup\ntwo carrots, one onion, cumin", at(12, 28, 21, 15)),
        Note("note-4", "Books to read", at(12, 28, 9, 2))
    )
    private val older = listOf(
        Note("links-2026-12-27-conflict-web-1", "# Links 2026-12-27", at(12, 27, 9, 36)),
        Note("note-out", "Running late, start without me", at(12, 26, 23, 49), Outbox("n", "lake", "c", "Robin", "ob", sent = true, sentAt = at(12, 26, 23, 55))),
        Note("note-wait", "Bring the blue folder", at(12, 26, 18, 2), Outbox("n", "lake", "c", "Sasha", "ob2")),
        Note("note-5", "Gift ideas", at(12, 4, 10, 0)),
        Note("note-6", "Bike service record", at(11, 18, 10, 0))
    )

    @Composable
    private fun notesView(list: List<Note> = notes, diary: List<DiaryMatch> = emptyList(), query: String = "", failed: Boolean = false) = NotesContent(
        list, pins, diary, query, if (failed) "Notes not synced with lake: timeout" else "Synced with lake at 19:57 (hill ok)", failed, now, zone, LazyListState(),
        {}, {}, {}, {}
    )

    @Test fun notes() {
        tab("notes", NotesView.Notes) { notesView() }
        tab("notes-failed", NotesView.Notes, listOf(cream)) { notesView(older, failed = true) }
        tab("notes-search", NotesView.Notes, listOf(cream)) {
            notesView(notes.takeLast(2), listOf(DiaryMatch(now.minusDays(2), "Made the soup for everybody"), DiaryMatch(now.minusDays(40), "A recipe from the neighbour")), "soup")
        }
    }

    private fun saved(
        id: String, month: Int, day: Int, h: Int, m: Int, surface: String, title: String, who: String, text: String,
        mine: Boolean = false, elsewhere: String? = null
    ) = SavedRow(id, "", at(month, day, h, m), Saved(SavedRef("c/$id", id, at(month, day, h, m), who, mine, title, surface), text), elsewhere)

    private val savedRows = listOf(
        saved("1", 12, 29, 18, 1, "whatsapp", "Ride Club", "Sam", "We meet at the fountain at 9, bring water and a spare tube."),
        saved("2", 12, 29, 16, 53, "whatsapp", "Family", "You", "The wifi of the lake house: **CasaDelRio**", mine = true),
        saved("3", 12, 28, 20, 12, "telegram", "Robin", "Robin", "The code for the gate changed, it is written on the fridge."),
        saved("4", 12, 16, 9, 30, "whatsapp", "Choir", "Kim", "Rehearsal moves to Thursday"),
        saved("5", 11, 18, 10, 0, "app", "Wren", "Wren", "\uD83C\uDFA4 Voice note", elsewhere = "hill")
    )

    @Composable
    private fun savedView(rows: List<SavedRow> = savedRows, query: String = "", onlyKey: String? = null) =
        SavedContent(rows, query, onlyKey, now, zone, LazyListState(), {}, {}, {}, {}, {})

    @Test fun saved() {
        tab("saved", NotesView.Saved) { savedView() }
        tab("saved-chosen", NotesView.Saved) { savedView(onlyKey = "c/3") }
        tab("saved-empty", NotesView.Saved, listOf(cream)) { savedView(emptyList()) }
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
    private val noLinkActions = LinkActions({}, {}, { _, _ -> }, {}, { _, _ -> }, {})

    @Composable
    private fun linksScreen(unfolded: String? = null, query: String = "", onlyKey: String? = null) =
        LinksContent(true, links, linkChats, onlyKey, query, unfolded, true, today, zone, LazyListState(), {}, {}, noLinkActions)

    @Test fun links() {
        shoot("links") { linksScreen() }
        shoot("links-unfolded", looks.take(1)) { linksScreen(links[1].url, "soup", "a") }
        shoot("links-pick", looks.take(1)) { NotePickItems(links[1].copy(notes = listOf("dinner this week", "ask Robin for the lentils"))) {} }
    }

    private fun picture(): Bitmap {
        val b = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(0xFF7FB3D5.toInt())
        c.drawCircle(60f, 80f, 45f, Paint().apply { color = 0xFF4E8A55.toInt() })
        return b
    }

    private val day = listOf(
        DiaryItem(at(12, 29, 19, 3), "note", "Call the plumber"),
        DiaryItem(at(12, 29, 19, 0), "media", "IMG.jpg", "Ride Club", caption = "The view from the hill"),
        DiaryItem(at(12, 29, 17, 40), "voice", "20261229-174000-voice.ogg", "Family", caption = "Voice note from Sam"),
        DiaryItem(at(12, 29, 17, 35), "link", "Lentil soup with lemon", "Robin"),
        DiaryItem(at(12, 29, 12, 10), "media", "tickets.pdf", "Family"),
        DiaryItem(at(12, 29, 9, 5), "media", "clip.mp4", "Ride Club")
    )
    private val dayChats = listOf("Ride Club", "Family", "Robin").map { DiaryChat(it, it) }

    private fun days(vararg d: Int) = d.map { LocalDate.of(2026, 12, it) }.toSet()
    private val wrote = days(4, 5, 8, 12, 14, 16, 20, 23, 25, 26, 27, 29)
    private val happened = days(1, 2, 4, 7, 8, 9, 11, 14, 15, 16, 17, 18, 20, 21, 22, 23, 24, 26, 27, 28, 29)

    @Composable
    private fun diaryView(
        date: LocalDate = now, firstDay: DayOfWeek = DayOfWeek.MONDAY, searching: Boolean = false, query: String = "", onlyKey: String? = null,
        words: String? = "Quiet day. Fixed the gate, long walk by the river."
    ) {
        val note = words?.let { "${DiaryLogic.newBody(date)}\n$it" }
        val picture = picture()
        val rows = DiaryLogic.narrowed(day, onlyKey).map { it to (it.caption ?: it.title) }.filter { (i, label) -> DiaryLogic.matches(i, label, null, query) }
        DiaryContent(
            date, now, zone, YearMonth.from(date), firstDay, wrote, happened, note, null, searching, query, DiaryResult(day, true), rows, false,
            dayChats, true, onlyKey, LazyListState(), false, { if (it.title == "IMG.jpg") picture else null },
            DiaryActions({}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {})
        )
    }

    @Test fun diary() {
        tab("diary", NotesView.Diary) { diaryView() }
        // The last chip chosen.
        tab("diary-chosen", NotesView.Diary, listOf(cream)) { diaryView(onlyKey = "Robin") }
        tab("diary-other-day", NotesView.Diary, listOf(cream)) { diaryView(now.minusDays(19), DayOfWeek.SUNDAY, words = null) }
        tab("diary-search", NotesView.Diary, listOf(cream)) { diaryView(searching = true, query = "hill", onlyKey = "Ride Club") }
    }

    @Test
    @Config(qualifiers = "w320dp-h780dp-xxhdpi")
    fun diaryWithLargeTextOnANarrowPhone() {
        RuntimeEnvironment.setFontScale(1.3f)
        tab("diary-large-text", NotesView.Diary, listOf(cream), width = 320) { diaryView(now.minusDays(1)) }
    }

    @Test
    @Config(qualifiers = "es-w320dp-h780dp-xxhdpi")
    fun inSpanishWithLargeTextOnANarrowPhone() {
        RuntimeEnvironment.setFontScale(1.3f)
        tab("diary-large-text-es", NotesView.Diary, listOf(cream), width = 320) { diaryView(now.minusMonths(3)) }
        tab("saved-large-text-es", NotesView.Saved, listOf(cream), width = 320) { savedView() }
    }

    private val barTabs = listOf(
        BarTab("Notes", "Notes"), BarTab("Links", "Links"), BarTab("Chats", "Chats"), BarTab("Settings", "Settings"),
        BarTab("plugin:demo", "Demo", 3)
    )

    private val names = listOf("Robin", "Sasha", "Ride Club", "Family", "Lake house", "Huerta", "Demo")

    /** What stands for the page: the list with its + button, or a chat with its message box, both against its bottom edge. */
    @Composable
    private fun standIn(chat: Boolean, at: (Rect) -> Unit) {
        Box(Modifier.fillMaxSize().onGloballyPositioned { at(it.boundsInRoot()) }.background(MaterialTheme.colorScheme.background)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Text(if (chat) "Robin" else "Chats", style = MaterialTheme.typography.titleLarge)
                names.forEach { Text(if (chat) "A line from $it" else it, maxLines = 1) }
            }
            if (chat) Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceVariant) {
                Text("Message", Modifier.padding(16.dp))
            }
            else Surface(Modifier.align(Alignment.BottomEnd).padding(16.dp).size(56.dp), color = MaterialTheme.colorScheme.primary) {
                Box(contentAlignment = Alignment.Center) { Text("+") }
            }
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))

    /** The app's frame with the system's insets (px, at 3 per dp) as the window would give them; returns the page's place. */
    private fun frame(name: String, chat: Boolean, nav: Insets, ime: Int = 0, width: Int = 360, height: Int = 780, only: List<Look> = looks.take(1)): Rect {
        var page = Rect.Zero
        for (look in only) {
            ThemeState.set(RuntimeEnvironment.getApplication(), look.mode, look.accent, look.accent2)
            // An activity of its own: the insets are given after the first layout, and the picture taken after the next.
            val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
            activity.setContent {
                EgptTheme {
                    Surface(Modifier.size(width.dp, height.dp)) {
                        AppFrame(barTabs, "Chats", detail = false, onPick = {}) { standIn(chat) { page = it } }
                    }
                }
            }
            idle()
            val view = (activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup).getChildAt(0)
            ViewCompat.dispatchApplyWindowInsets(
                view,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), nav)
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, ime))
                    .build()
            )
            idle()
            view.captureRoboImage("build/screenshots/$name-${look.name}.png")
        }
        return page
    }

    private val buttons = Insets.of(0, 0, 0, 144)
    private val gesture = Insets.of(0, 0, 0, 72)
    private val barPx = 156f

    @Test fun theBarUnderTheListAndUnderAnOpenChat() {
        for (chat in listOf(false, true)) {
            val of = if (chat) "frame-chat" else "frame-list"
            assertEquals(2340f - barPx - 144f, frame("$of-buttons", chat, buttons, only = looks).bottom, 1f)
            assertEquals(2340f - barPx - 72f, frame("$of-gesture", chat, gesture).bottom, 1f)
        }
    }

    @Test fun theKeyboardCoversTheBarAndThePageEndsOnIt() {
        assertEquals(2340f - 900f, frame("frame-chat-keyboard", true, buttons, ime = 900).bottom, 1f)
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-xxhdpi")
    fun landscapeWithButtonsAtTheSide() {
        val page = frame("frame-list-landscape", false, Insets.of(0, 0, 144, 0), width = 780, height = 360)
        assertEquals(2340f - 144f, page.right, 1f)
        assertEquals(1080f - barPx, page.bottom, 1f)
    }

    @Test
    @Config(qualifiers = "w360dp-h390dp-xxhdpi")
    fun halfAScreen() {
        assertEquals(1170f - barPx, frame("frame-chat-split", true, Insets.of(0, 0, 0, 0), height = 390).bottom, 1f)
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
