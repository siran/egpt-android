package app.egpt.android.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tab bar is the app's own, whatever a page does. ScreenshotTest draws it; this holds the code to it. */
class AppBarTest {
    private fun lines(name: String): List<String> {
        val dir = listOf(File("src/main/kotlin"), File("app/src/main/kotlin")).first { it.isDirectory }
        return File(dir, "app/egpt/android/$name").readLines().map { it.trim() }
    }

    @Test fun onlyTheFrameDrawsTheBarAndOnlyADetailScreenTakesIt() {
        val bar = lines("ui/TabBar.kt")
        assertTrue("nothing outside the frame can draw or leave out the bar", "private fun AppTabBar(tabs: List<BarTab>, selected: String, onPick: (String) -> Unit) {" in bar)
        assertEquals(
            listOf("Scaffold(snackbarHost = snackbar, bottomBar = { if (!detail) AppTabBar(tabs, selected, onPick) }) { pad ->"),
            bar.filter { "AppTabBar(" in it && "fun AppTabBar(" !in it }
        )
        assertEquals(
            listOf("AppFrame(barTabs, tab, detail = detail != null, onPick = pick, snackbar = { SnackbarHost(snack) }) {"),
            lines("MainActivity.kt").filter { "AppFrame(" in it }
        )
    }

    @Test fun thePageHandsNothingToTheFrame() {
        val web = lines("ui/WebTab.kt")
        assertTrue("fun WebTab(vm: AppViewModel, active: Boolean = true) {" in web)
        val offered = web.indices.filter { web[it] == "@JavascriptInterface" }.map { web[it + 1].substringAfter("fun ").substringBefore('(') }
        assertTrue("viewing" in offered)
        assertEquals("no page call is about the app's tabs", emptyList<String>(), offered.filter { Regex("Tab|tabs|[Bb]ar(?![a-z])").containsMatchIn(it) })
    }
}
