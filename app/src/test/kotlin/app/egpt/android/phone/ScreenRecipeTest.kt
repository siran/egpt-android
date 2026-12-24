package app.egpt.android.phone

import app.egpt.android.phone.ScreenLogic.Element
import app.egpt.android.phone.ScreenLogic.Pick
import app.egpt.android.phone.ScreenLogic.Press
import app.egpt.android.phone.ScreenLogic.Snapshot
import app.egpt.android.phone.ScreenLogic.UiNode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fake pages only: the packages, titles and names here are invented. */
class ScreenRecipeTest {
    private fun b(i: Int) = listOf(0, i * 100, 1000, i * 100 + 90)
    private fun text(s: String, i: Int) = UiNode(cls = "android.widget.TextView", text = s, bounds = b(i))
    private fun button(d: String, i: Int) = UiNode(cls = "android.widget.Button", desc = d, clickable = true, bounds = b(i))
    private fun view(d: String, i: Int) = UiNode(cls = "android.view.View", desc = d, clickable = true, bounds = b(i))
    /** Not marked clickable, as seen on the real pages. */
    private fun sw(label: String, on: Boolean, i: Int) = UiNode(cls = "android.widget.Switch", text = label, checkable = true, checked = on, bounds = b(i))
    private fun page(pkg: String, title: String, vararg kids: UiNode): Snapshot =
        ScreenLogic.snapshot(UiNode(cls = "android.widget.FrameLayout", bounds = listOf(0, 0, 1000, 2000), children = kids.toList()), pkg, title)

    /** The phone: [look] is what the screen shows now, [onPress] what a press does, [onSwipe] what a swipe up does. */
    private class Fake(
        override val origin: String? = "com.example.home",
        val start: String,
        val show: Fake.() -> Snapshot,
        val onPress: Fake.(Element) -> Unit = {},
        val onSwipe: Fake.() -> Unit = {}
    ) : ScreenLogic.Driver {
        var screen = "none"
        var on = true
        var swipes = 0
        val pressed = ArrayList<String>()
        var changedOnce = false
        var foreignAfterOpen = false
        override fun control() = true
        override fun excluded(pkg: String) = pkg == "com.example.vault"
        override suspend fun open(step: ScreenLogic.Step.Open): Boolean { screen = start; return true }
        override suspend fun look(): Snapshot? = show(this)
        override suspend fun press(e: Element): Press {
            if (changedOnce) { changedOnce = false; return Press.CHANGED }
            pressed += e.label; onPress(this, e); return Press.OK
        }
        override suspend fun swipeUp() { swipes++; onSwipe(this) }
    }

    private fun go(setting: String, target: Boolean, f: Fake) = runBlocking { ScreenLogic.run(ScreenLogic.recipe(setting)!!, target, f) }

    // ---- main switch ----

    private fun mainPage(f: Fake, title: String, state: (Boolean) -> String, heading: String = title) =
        page("com.example.fakesettings", title, button("Navigate up", 0), text(heading, 1), text("some summary", 2), view(heading, 3), sw(state(f.on), f.on, 4), text("more", 5))

    private fun mainFake(title: String, state: (Boolean) -> String = { if (it) "On" else "Off" }, heading: String = title) =
        Fake(start = "main", show = { mainPage(this, title, state, heading) }, onPress = { if (it.checked != null) on = !on })

    @Test fun theMainSwitchIsFoundByThePageTitleAndItsStateWord() {
        val f = mainFake("Bluetooth")
        val r = go("bluetooth", false, f)
        assertTrue(r.failure.toString(), r.ok)
        assertEquals(true, r.before); assertEquals(false, r.after); assertTrue(r.pressed)
        assertEquals(listOf("On"), f.pressed)
    }

    @Test fun locationAndWifiPagesWorkTheSame() {
        assertTrue(go("location", false, mainFake("Location")).ok)
        assertTrue(go("wifi", false, mainFake("Wi-Fi")).ok)
    }

    @Test fun aSwitchAlreadyRightIsNotPressed() {
        val f = mainFake("Bluetooth")
        val r = go("bluetooth", true, f)
        assertTrue(r.ok); assertFalse(r.pressed); assertTrue(f.pressed.isEmpty())
    }

    @Test fun theHeadingStandsInWhenTheWindowHasNoTitle() {
        assertTrue(go("bluetooth", false, mainFake("", heading = "Bluetooth")).ok)
    }

    @Test fun aTitleThatIsNotTheSettingPressesNothing() {
        val f = mainFake("Connections", heading = "Connections")
        val r = go("bluetooth", false, f)
        assertFalse(r.ok); assertFalse(r.pressed); assertTrue(f.pressed.isEmpty())
        assertEquals(true, r.failure!!["pressed_nothing"])
    }

    @Test fun twoStateWordSwitchesPressNothing() {
        val f = Fake(start = "x", show = {
            page("com.example.fakesettings", "Bluetooth", text("Bluetooth", 1), sw("On", true, 2), sw("Off", false, 3))
        })
        val r = go("bluetooth", false, f)
        assertFalse(r.ok); assertTrue(f.pressed.isEmpty())
        assertTrue(r.failure!!["why"].toString().contains("several"))
        assertEquals(2, (r.failure!!["candidates"] as List<*>).size)
    }

    @Test fun anotherSwitchWithItsOwnWordsIsNotAStateWord() {
        val s = page("p", "Bluetooth", text("Bluetooth", 1), sw("On", true, 2), sw("Visible to others", false, 3))
        assertTrue(ScreenLogic.pickMain(s, listOf("bluetooth")) is Pick.One)
    }

    @Test fun spanishTitleAndStateWords() {
        val f = mainFake("Ubicación", { if (it) "Activada" else "Desactivada" })
        val r = go("location", false, f)
        assertTrue(r.failure.toString(), r.ok)
        assertTrue(ScreenLogic.isStateWord("Activado") && ScreenLogic.isStateWord("desactivado") && ScreenLogic.isStateWord("Sí"))
        assertFalse(ScreenLogic.isStateWord("Wi-Fi"))
    }

    @Test fun aScreenThatChangesUnderThePressIsLookedAtAgain() {
        val f = mainFake("Bluetooth").also { it.changedOnce = true }
        val r = go("bluetooth", false, f)
        assertTrue(r.ok); assertEquals(1, f.pressed.size)
    }

    // ---- camera ----

    private val cam = "com.sec.android.app.camera"

    private fun camera(): Fake = Fake(start = "viewfinder", show = {
        when (screen) {
            "viewfinder" -> page(cam, "Camera", view("Quick controls", 1), text("Photo", 2))
            "quick" -> page(cam, "Camera", view("Quick controls", 1), view("Go to Settings", 2), text("Photo", 3))
            "settings" -> page(cam, "Camera settings", text("Camera settings", 0), text("Picture size", 1), sw("HDR", false, 2))
            else -> page(cam, "Camera settings", text("Camera settings", 0), text("Picture size", 1), sw("HDR", false, 2), sw("Location tags", on, 3))
        }
    }, onPress = {
        when {
            it.label == "Quick controls" -> screen = "quick"
            it.label == "Go to Settings" -> screen = "settings"
            it.label == "Location tags" -> on = !on
        }
    }, onSwipe = { if (screen == "settings") screen = "settings2" }).also { it.on = false }

    @Test fun cameraFromTheViewfinder() {
        val f = camera()
        val r = go("camera_location_tags", true, f)
        assertTrue(r.failure.toString(), r.ok)
        assertEquals(listOf("Quick controls", "Go to Settings", "Location tags"), f.pressed)
        assertEquals(1, f.swipes)
        assertEquals(false, r.before); assertEquals(true, r.after)
    }

    @Test fun cameraWithQuickControlsAlreadyOpen() {
        val f = camera()
        val g = Fake(start = "quick", show = f.show, onPress = f.onPress, onSwipe = f.onSwipe).also { it.on = false }
        assertTrue(go("camera_location_tags", true, g).ok)
        assertEquals(listOf("Go to Settings", "Location tags"), g.pressed)
    }

    @Test fun cameraWithSettingsAlreadyOpen() {
        val f = camera()
        val g = Fake(start = "settings", show = f.show, onPress = f.onPress, onSwipe = f.onSwipe).also { it.on = false }
        assertTrue(go("camera_location_tags", true, g).ok)
        assertEquals(listOf("Location tags"), g.pressed)
    }

    @Test fun cameraInSpanish() {
        val f = Fake(start = "v", show = {
            when (screen) {
                "v" -> page(cam, "Cámara", view("Controles rápidos", 1))
                "q" -> page(cam, "Cámara", view("Controles rápidos", 1), view("Ir a ajustes", 2))
                else -> page(cam, "Ajustes de la cámara", sw("Etiquetas de ubicación", on, 1))
            }
        }, onPress = {
            when (it.label) { "Controles rápidos" -> screen = "q"; "Ir a ajustes" -> screen = "s"; else -> on = !on }
        }).also { it.on = false }
        assertTrue(go("camera_location_tags", true, f).ok)
    }

    @Test fun aSwipeSearchThatEndsWithoutAFindStopsWhenThePageStopsChanging() {
        val f = Fake(start = "x", show = { page(cam, "Camera settings", text("Picture size", 1)) })
        val r = go("camera_location_tags", true, f)
        assertFalse(r.ok); assertFalse(r.pressed)
        assertEquals(1, f.swipes)
        assertTrue(r.failure!!["why"].toString().contains("no switch"))
    }

    @Test fun aSwipeSearchIsBoundedAtEightSwipes() {
        val f = Fake(start = "x", show = { page(cam, "Camera settings", text("Row $swipes", 1)) }, onSwipe = {})
        val g = Fake(start = "x", show = { page(cam, "Camera settings", text("Row ${f.swipes}", 1)) }, onSwipe = { f.swipes++ })
        val r = go("camera_location_tags", true, g)
        assertFalse(r.ok)
        assertEquals(ScreenLogic.MAX_SWIPES, g.swipes)
    }

    @Test fun anOptionalTapIsSkippedWhenThereIsNone() {
        val f = Fake(start = "x", show = { page("com.example.fakesettings", "Fake", text("Fake", 1), sw("Thing", false, 2)) }, onPress = { on = !on })
        val recipe = ScreenLogic.Recipe("t", listOf(ScreenLogic.Step.Open(pkg = "com.example.fakesettings"), ScreenLogic.Step.Tap(listOf("skip me"), optional = true), ScreenLogic.Step.Switch(listOf("thing"))))
        val r = runBlocking { ScreenLogic.run(recipe, true, f) }
        assertEquals(listOf("Thing"), f.pressed)
        assertFalse(r.switched)
    }

    // ---- the user ----

    @Test fun theUserSwitchingAppStopsTheRecipeWithoutPressingOrReportingTheScreen() {
        var n = 0
        val f = Fake(start = "x", show = { if (n++ < 2) page("com.example.fakesettings", "Bluetooth", text("Bluetooth", 1), sw("On", true, 2)) else page("com.example.chat", "Chat", text("private words", 1)) })
        val r = go("bluetooth", false, f)
        assertFalse(r.ok); assertTrue(r.switched); assertTrue(f.pressed.isEmpty())
        assertEquals("the user switched app", r.failure!!["why"])
        assertFalse(JsonText.write(r.failure!!).contains("private words"))
    }

    @Test fun goingBackToTheStartingAppAlsoStopsIt() {
        var n = 0
        val f = Fake(start = "x", show = { if (n++ < 1) page("com.example.fakesettings", "Bluetooth", text("Bluetooth", 1)) else page("com.example.home", "Bluetooth", text("Bluetooth", 1), sw("On", true, 2)) })
        val r = go("bluetooth", false, f)
        assertTrue(r.switched); assertTrue(f.pressed.isEmpty())
    }

    @Test fun anExcludedAppIsNotReported() {
        val f = Fake(start = "x", show = { page("com.example.vault", "Vault", text("secret", 1)) })
        val r = go("bluetooth", false, f)
        assertFalse(r.ok); assertFalse(JsonText.write(r.failure!!).contains("secret"))
    }

    @Test fun theStartingAppCountsAsTheUsers() {
        val s = page("com.example.home", "Home", text("Bluetooth", 1), sw("Bluetooth", true, 2))
        val f = Fake(start = "x", show = { s })
        assertFalse(go("bluetooth", true, f).switched)
    }

    // ---- scrolling ----

    private fun scroller(bounds: List<Int>, acts: Set<String>, vararg kids: UiNode) =
        UiNode(cls = "androidx.recyclerview.widget.RecyclerView", scrollable = true, acts = acts, bounds = bounds, children = kids.toList())

    @Test fun theInnerListIsChosenBeforeTheOuterContainer() {
        val inner = scroller(listOf(0, 295, 1080, 2340), setOf("forward", "backward"))
        val outer = UiNode(cls = "android.widget.FrameLayout", scrollable = true, acts = setOf("forward", "backward"), bounds = listOf(0, 0, 1080, 2340), children = listOf(inner))
        val root = UiNode(cls = "android.widget.FrameLayout", bounds = listOf(0, 0, 1080, 2340), children = listOf(outer))
        val c = ScreenLogic.scrollers(root, "down")
        assertEquals(listOf(listOf(0, 0), listOf(0)), c.map { it.path })
        assertEquals("forward", c[0].action)
    }

    @Test fun aViewThatCannotScrollThatWayComesLast() {
        val atTop = scroller(listOf(0, 0, 1000, 1000), setOf("forward"))
        val other = scroller(listOf(0, 0, 500, 500), setOf("backward", "up"))
        val root = UiNode(bounds = listOf(0, 0, 1000, 2000), children = listOf(other, atTop))
        val up = ScreenLogic.scrollers(root, "up")
        assertEquals(listOf(0), up[0].path); assertEquals("up", up[0].action); assertFalse(up[1].known)
        val down = ScreenLogic.scrollers(root, "down")
        assertEquals(listOf(1), down[0].path); assertFalse(down[1].known)
    }

    @Test fun hiddenScrollersAreLeftOutAndSwipesGoAgainstTheScroll() {
        val root = UiNode(bounds = listOf(0, 0, 1000, 2000), children = listOf(UiNode(scrollable = true, visible = false, bounds = listOf(0, 0, 10, 10))))
        assertTrue(ScreenLogic.scrollers(root, "down").isEmpty())
        assertEquals("up", ScreenLogic.swipeFor("down")); assertEquals("right", ScreenLogic.swipeFor("left"))
    }

    @Test fun sameScreenSeesAMovedList() {
        val a = page("p", "T", text("one", 1), text("two", 2))
        assertTrue(ScreenLogic.sameScreen(a, page("p", "T", text("one", 1), text("two", 2))))
        assertFalse(ScreenLogic.sameScreen(a, page("p", "T", text("two", 1), text("three", 2))))
        assertFalse(ScreenLogic.sameScreen(page("p", "T", sw("A", true, 1)), page("p", "T", sw("A", false, 1))))
    }
}
