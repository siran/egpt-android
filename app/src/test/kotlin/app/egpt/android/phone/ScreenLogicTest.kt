package app.egpt.android.phone

import app.egpt.android.phone.ScreenLogic.Act
import app.egpt.android.phone.ScreenLogic.Pick
import app.egpt.android.phone.ScreenLogic.Sel
import app.egpt.android.phone.ScreenLogic.UiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fake screens only: the names and ids here are invented. */
class ScreenLogicTest {
    private fun b(i: Int) = listOf(0, i * 100, 1000, i * 100 + 90)

    private fun text(s: String, i: Int) = UiNode(cls = "android.widget.TextView", text = s, bounds = b(i))

    private fun switchNode(i: Int, checked: Boolean, label: String = "", id: String = "") =
        UiNode(cls = "androidx.appcompat.widget.SwitchCompat", text = label, resId = id, checkable = true, checked = checked, clickable = true, bounds = b(i))

    /** A settings row the way Android draws it: a clickable row holding a title and a switch with no words of its own. */
    private fun row(i: Int, title: String, on: Boolean, summary: String = "") = UiNode(
        cls = "android.widget.LinearLayout", clickable = true, bounds = b(i),
        children = listOfNotNull(text(title, i), if (summary.isNotEmpty()) text(summary, i) else null, switchNode(i, on))
    )

    private fun screen(vararg kids: UiNode) = UiNode(cls = "android.widget.FrameLayout", bounds = listOf(0, 0, 1000, 2000), children = kids.toList())

    private fun snap(vararg kids: UiNode) = ScreenLogic.snapshot(screen(*kids), "com.example.fakesettings", "Fake page")

    @Test fun elementsGetShortIdsInOrderWithRoleTextAndState() {
        val s = snap(text("Hello", 1), UiNode(cls = "android.widget.Button", text = "OK", clickable = true, bounds = b(2)), UiNode(cls = "android.widget.EditText", editable = true, bounds = b(3)))
        assertEquals(listOf("e1", "e2", "e3"), s.elements.map { it.id })
        assertEquals(listOf("text", "button", "input"), s.elements.map { it.role })
        assertEquals(listOf("clickable"), s.elements[1].state)
        assertTrue(s.elements[2].state.contains("editable"))
        assertEquals("com.example.fakesettings", s.pkg)
        assertEquals(mapOf("id" to "e2", "role" to "button", "text" to "OK", "state" to listOf("clickable"), "b" to b(2)), s.elements[1].json())
    }

    @Test fun hiddenOrEmptyViewsAreNotListed() {
        val s = snap(
            UiNode(cls = "android.widget.TextView", text = "ghost", visible = false, bounds = b(1)),
            UiNode(cls = "android.widget.TextView", text = "flat", bounds = listOf(0, 0, 0, 0)),
            UiNode(cls = "android.view.View", bounds = b(2)),
            text("seen", 3)
        )
        assertEquals(listOf("seen"), s.elements.map { it.label })
    }

    @Test fun aPasswordFieldIsNamedAndNeverReadOut() {
        val pw = UiNode(cls = "android.widget.EditText", text = "hunter2", desc = "secret hint", password = true, editable = true, bounds = b(1))
        val s = snap(pw, text("Name", 2))
        val e = s.elements.first()
        assertEquals("password_field", e.role)
        assertEquals("", e.label)
        assertTrue(e.password && e.state.contains("password"))
        assertFalse(JsonText.write(s.json()).contains("hunter2"))
        assertFalse(JsonText.write(s.json()).contains("secret hint"))
        assertEquals("", ScreenLogic.ownLabel(pw))
    }

    @Test fun aSwitchTakesTheWordsOfItsRow() {
        val s = snap(row(1, "Wi-Fi", true, "Connected"))
        val sw = s.elements.single { it.checked != null }
        assertEquals("Wi-Fi / Connected", sw.label)
        assertEquals(true, sw.checked)
        assertTrue(sw.state.contains("checked"))
    }

    @Test fun aRowWithTwoSwitchesDoesNotLendItsWords() {
        val two = UiNode(cls = "android.widget.LinearLayout", bounds = b(1), children = listOf(text("Pair", 1), switchNode(1, true), switchNode(2, false)))
        val s = snap(two)
        assertEquals(listOf("", ""), s.elements.filter { it.checked != null }.map { it.label })
    }

    @Test fun labelMatchingIsWholeWordsNotSubstrings() {
        assertTrue(ScreenLogic.labelMatches("Wi-Fi", "wi-fi"))
        assertTrue(ScreenLogic.labelMatches("Wi-Fi / On", "wi-fi"))
        assertTrue(ScreenLogic.labelMatches("  Wi-Fi, On ", "wi-fi"))
        assertFalse(ScreenLogic.labelMatches("Wi-Fi calling", "wi-fi"))
        assertFalse(ScreenLogic.labelMatches("Bluetooth tethering", "bluetooth"))
        assertFalse(ScreenLogic.labelMatches("", "wi-fi"))
    }

    // ---- recipes ----

    private val wifiLabels = (ScreenLogic.recipe("wifi")!!.steps[1] as ScreenLogic.Step.Switch).labels

    @Test fun oneCertainSwitchIsPicked() {
        val s = snap(row(1, "Wi-Fi", false), row(2, "Wi-Fi calling", true), row(3, "Bluetooth", true))
        val p = ScreenLogic.pick(s, wifiLabels, switchOnly = true)
        assertTrue(p is Pick.One)
        assertEquals(false, (p as Pick.One).e.checked)
    }

    @Test fun twoMatchesPressNothingAndListBoth() {
        val s = snap(row(1, "Wi-Fi", false), row(2, "Wi-Fi", true))
        val p = ScreenLogic.pick(s, wifiLabels, switchOnly = true)
        assertTrue(p is Pick.Many)
        assertEquals(2, (p as Pick.Many).list.size)
    }

    @Test fun noMatchPressesNothing() {
        assertTrue(ScreenLogic.pick(snap(row(1, "Sound", true)), wifiLabels, true) is Pick.None)
        assertTrue(ScreenLogic.pick(snap(text("Wi-Fi", 1)), wifiLabels, true) is Pick.None)
    }

    @Test fun spanishWordsMatchToo() {
        val s = snap(row(1, "Modo avión", false))
        val labels = (ScreenLogic.recipe("airplane")!!.steps[1] as ScreenLogic.Step.Switch).labels
        assertTrue(ScreenLogic.pick(s, labels, true) is Pick.One)
        val loc = (ScreenLogic.recipe("location")!!.steps[1] as ScreenLogic.Step.Switch).labels
        assertTrue(ScreenLogic.pick(snap(row(1, "Ubicación", true)), loc, true) is Pick.One)
    }

    @Test fun aPasswordFieldIsNeverPicked() {
        val pw = UiNode(cls = "android.widget.EditText", password = true, editable = true, bounds = b(1))
        assertTrue(ScreenLogic.pick(snap(pw), listOf("password"), false) is Pick.None)
    }

    @Test fun everyRecipeEndsWithASwitchAndOnlyKnownStepKinds() {
        for (r in ScreenLogic.RECIPES) {
            assertTrue(r.setting, r.steps.first() is ScreenLogic.Step.Open)
            assertTrue(r.setting, r.steps.last() is ScreenLogic.Step.Switch)
            r.steps.forEach { st ->
                val labels = when (st) {
                    is ScreenLogic.Step.Tap -> st.labels
                    is ScreenLogic.Step.Switch -> st.labels
                    is ScreenLogic.Step.Reach -> st.titles + st.via.flatten()
                    else -> emptyList()
                }
                labels.forEach { assertEquals(it.lowercase(), it) }
            }
        }
    }

    @Test fun aFailureReportCarriesTheScreenSoARecipeCanBeCorrected() {
        val s = snap(row(1, "Wi-Fi", false), row(2, "Wi-Fi", true))
        val many = (ScreenLogic.pick(s, wifiLabels, true) as Pick.Many).list
        val f = ScreenLogic.failure("wifi", 2, "several switches match; pressed nothing", s, many)
        assertEquals("wifi", f["setting"]); assertEquals(2, f["step"]); assertEquals(true, f["pressed_nothing"])
        assertEquals(2, (f["candidates"] as List<*>).size)
        assertTrue(JsonText.write(f).contains("com.example.fakesettings"))
    }

    // ---- text picking and staleness ----

    @Test fun tapByTextExactThenUniqueContains() {
        val s = snap(text("Save", 1), text("Save as…", 2), text("Cancel", 3))
        assertEquals("e1", (ScreenLogic.pickText(s, "save") as Pick.One).e.id)
        assertEquals("e3", (ScreenLogic.pickText(s, "canc") as Pick.One).e.id)
        assertTrue(ScreenLogic.pickText(s, "sav") is Pick.Many)
        assertTrue(ScreenLogic.pickText(s, "delete") is Pick.None)
        assertTrue(ScreenLogic.pickText(s, "  ") is Pick.None)
    }

    @Test fun aChangedViewHasAnotherFingerprint() {
        val a = text("Send", 1)
        assertEquals(ScreenLogic.fingerprint(a), ScreenLogic.fingerprint(a.copy(checked = true, clickable = true)))
        assertTrue(ScreenLogic.fingerprint(a) != ScreenLogic.fingerprint(a.copy(text = "Delete")))
        assertTrue(ScreenLogic.fingerprint(a) != ScreenLogic.fingerprint(a.copy(bounds = b(2))))
        assertTrue(ScreenLogic.fingerprint(a) != ScreenLogic.fingerprint(a.copy(resId = "x:id/other")))
        val pw = UiNode(cls = "EditText", text = "a", password = true, bounds = b(1))
        assertEquals(ScreenLogic.fingerprint(pw), ScreenLogic.fingerprint(pw.copy(text = "b")))
    }

    @Test fun elementsRememberTheirPathInTheTree() {
        val s = snap(text("first", 1), UiNode(cls = "android.widget.LinearLayout", bounds = b(2), children = listOf(text("deep", 2))))
        assertEquals(listOf(0), s.elements[0].path)
        assertEquals(listOf(1, 0), s.elements.single { it.label == "deep" }.path)
    }

    @Test fun theListIsCappedAndSaysSo() {
        val many = (1..300).map { text("line $it", it % 15 + 1) }
        val s = ScreenLogic.snapshot(screen(*many.toTypedArray()), "p", "t", max = 50)
        assertEquals(50, s.elements.size)
        assertTrue(s.truncated)
    }

    // ---- act ----

    private fun act(vararg kv: Pair<String, Any?>) = ScreenLogic.parseAct(mapOf(*kv))

    @Test fun tapByIdTextOrCoordinates() {
        assertEquals(Act.Tap(Sel.Id("e4")), act("do" to "tap", "id" to "e4").first)
        assertEquals(Act.Tap(Sel.Text("OK")), act("do" to "tap", "text" to "OK").first)
        assertEquals(Act.LongPress(Sel.Xy(10, 20)), act("do" to "long_press", "x" to 10, "y" to 20.0).first)
        assertTrue(act("do" to "tap").second!!.contains("exactly one"))
        assertTrue(act("do" to "tap", "id" to "e1", "text" to "x").second!!.contains("exactly one"))
        assertTrue(act("do" to "tap", "x" to 5).second!!.contains("x and y"))
        assertTrue(act("do" to "tap", "x" to -5, "y" to 1).second!!.contains("x and y"))
    }

    @Test fun typeNeedsAnIdAndAReasonableText() {
        assertEquals(Act.Type("e2", "hello"), act("do" to "type", "id" to "e2", "text" to "hello").first)
        assertEquals(Act.Type("e2", ""), act("do" to "type", "id" to "e2", "text" to "").first)
        assertTrue(act("do" to "type", "text" to "x").second!!.contains("id"))
        assertTrue(act("do" to "type", "id" to "e2").second!!.contains("text is required"))
        assertTrue(act("do" to "type", "id" to "e2", "text" to "x".repeat(1001)).second!!.contains("1000"))
    }

    @Test fun swipeScrollAndKeys() {
        assertEquals(Act.Swipe("up"), act("do" to "swipe", "dir" to "UP").first)
        assertEquals(Act.Scroll("down"), act("do" to "scroll", "dir" to "down").first)
        assertTrue(act("do" to "swipe", "dir" to "diagonal").second!!.contains("up|down|left|right"))
        for (k in listOf("back", "home", "recents", "notifications", "quick_settings", "lock")) assertEquals(Act.Key(k), act("do" to "key", "key" to k).first)
        assertTrue(act("do" to "key", "key" to "power").second!!.contains("back|home"))
        assertTrue(act("do" to "launch_missiles").second!!.contains("tap|long_press|type|swipe|scroll|key"))
        assertNull(act().first)
    }

    @Test fun theLogLineNamesTheActionAndTheAppButNeverTheTypedText() {
        val line = ScreenLogic.logLine(Act.Type("e2", "my secret words"), "com.example.fake")
        assertEquals("type 15 characters in com.example.fake", line)
        assertFalse(line.contains("secret"))
        assertEquals("key home in com.example.fake", ScreenLogic.logLine(Act.Key("home"), "com.example.fake"))
        assertEquals("tap in com.example.fake", ScreenLogic.logLine(Act.Tap(Sel.Text("Pay now")), "com.example.fake"))
    }
}
