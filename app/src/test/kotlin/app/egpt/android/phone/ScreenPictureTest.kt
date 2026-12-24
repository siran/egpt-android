package app.egpt.android.phone

import app.egpt.android.phone.ScreenLogic.UiNode
import app.egpt.android.phone.ScreenPicture.Win
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fake screens only: the packages and sizes here are invented. */
class ScreenPictureTest {
    private fun field(l: Int, t: Int, r: Int, b: Int, visible: Boolean = true) =
        UiNode(cls = "android.widget.EditText", password = true, visible = visible, bounds = listOf(l, t, r, b))

    private fun tree(vararg kids: UiNode) = UiNode(cls = "android.widget.FrameLayout", bounds = listOf(0, 0, 1000, 2000), children = kids.toList())

    private fun win(pkg: String?, app: Boolean = true, t: UiNode? = tree(), cut: Boolean = false) = Win(pkg, app, t, cut)

    private val none: (String) -> Boolean = { false }

    @Test fun sideIsAskedWithinBoundsAndDefaultsOtherwise() {
        assertEquals(1080, ScreenPicture.sideFrom(null))
        assertEquals(1080, ScreenPicture.sideFrom("big"))
        assertEquals(480, ScreenPicture.sideFrom(100))
        assertEquals(2340, ScreenPicture.sideFrom(5000))
        assertEquals(700, ScreenPicture.sideFrom(700.0))
    }

    @Test fun sizeScalesTheLongSideAndNeverEnlarges() {
        assertEquals(540 to 1080, ScreenPicture.size(1080, 2160, 1080))
        assertEquals(1080 to 2340, ScreenPicture.size(1080, 2340, 2340))
        assertEquals(480 to 1040, ScreenPicture.size(1080, 2340, 1040))
        assertEquals(600 to 800, ScreenPicture.size(600, 800, 1080))
        assertEquals(2340 to 1080, ScreenPicture.size(2340, 1080, 2340))
        assertEquals(1080 to 498, ScreenPicture.size(2340, 1080, 1080))
        assertEquals(1 to 480, ScreenPicture.size(1, 5000, 480))
    }

    @Test fun mappingBetweenPictureAndScreenPixels() {
        val (w, h) = ScreenPicture.size(1440, 1920, 1080)
        assertEquals(810 to 1080, w to h)
        val s = ScreenPicture.scale(w, 1440)
        assertEquals(0.5625, s, 1e-9)
        assertEquals(1440, ScreenPicture.toScreen(w, s))
        assertEquals(533, ScreenPicture.toScreen(300, s))
        assertEquals(1.0, ScreenPicture.scale(1080, 1080), 0.0)
    }

    @Test fun fitsCountsBase64AndTheRestOfTheAnswer() {
        assertEquals(8, ScreenPicture.base64Len(4))
        assertEquals(4, ScreenPicture.base64Len(3))
        assertEquals(0, ScreenPicture.base64Len(0))
        val limit = 700 * 1024
        assertTrue(ScreenPicture.fits(500_000, 10_000, limit))
        assertFalse(ScreenPicture.fits(530_000, 10_000, limit))   // 706,668 as base64
        assertFalse(ScreenPicture.fits(100, limit, limit))
        assertTrue(ScreenPicture.fits(0, 0, ScreenPicture.ENVELOPE))
    }

    @Test fun shrinkingLowersQualityThenSideThenGivesUp() {
        var s: ScreenPicture.Step? = ScreenPicture.Step(1080, 70)
        val seen = ArrayList<Pair<Int, Int>>()
        while (s != null) { seen += s.side to s.quality; s = ScreenPicture.next(s) }
        assertEquals(listOf(1080 to 70, 1080 to 55, 1080 to 40, 864 to 55, 864 to 40, 691 to 55, 691 to 40, 552 to 55, 552 to 40, 441 to 55, 441 to 40, 352 to 55, 352 to 40), seen)
        assertNull(ScreenPicture.next(ScreenPicture.Step(320, 40)))
        assertEquals(ScreenPicture.Step(480, 55), ScreenPicture.next(ScreenPicture.Step(480, 70)))
    }

    @Test fun anExcludedWindowAnywhereForbidsThePicture() {
        val ex: (String) -> Boolean = { it == "com.example.fakebank" }
        val split = ScreenPicture.look(listOf(win("com.example.fakenotes"), win("com.example.fakebank")), ex)
        assertTrue(split.refusal!!.contains("com.example.fakebank"))
        assertTrue(split.masks.isEmpty())
        assertNull(ScreenPicture.look(listOf(win("com.example.fakenotes"), win("com.android.fakesystemui", app = false)), ex).refusal)
    }

    @Test fun anUnreadableAppWindowOrACutTreeForbidsThePicture() {
        assertTrue(ScreenPicture.look(listOf(win("com.example.fakenotes"), win(null, app = true, t = null)), none).refusal!!.contains("could not be read"))
        assertNull(ScreenPicture.look(listOf(win("com.example.fakenotes"), win(null, app = false, t = null)), none).refusal)
        assertTrue(ScreenPicture.look(listOf(win("com.example.fakenotes", cut = true)), none).refusal!!.contains("too many views"))
        assertTrue(ScreenPicture.look(emptyList(), none).refusal != null)
    }

    @Test fun everyVisiblePasswordFieldOfEveryWindowIsMasked() {
        val a = win("com.example.fakenotes", t = tree(field(10, 100, 500, 160), field(10, 300, 500, 360, visible = false), UiNode(text = "hello", bounds = listOf(0, 0, 10, 10))))
        val b = win("com.example.fakeforms", t = tree(tree(field(600, 1200, 900, 1260))))
        val l = ScreenPicture.look(listOf(a, b), none)
        assertNull(l.refusal)
        assertEquals(listOf(listOf(10, 100, 500, 160), listOf(600, 1200, 900, 1260)), l.masks)
    }

    @Test fun anInvisibleParentHidesItsPasswordFieldsAndEmptyBoundsAreSkipped() {
        val hidden = UiNode(visible = false, bounds = listOf(0, 0, 1000, 1000), children = listOf(field(1, 1, 50, 50)))
        assertTrue(ScreenPicture.passwordRects(tree(hidden)).isEmpty())
        assertTrue(ScreenPicture.passwordRects(tree(field(5, 5, 5, 50))).isEmpty())
    }

    @Test fun masksOfTwoMomentsAreJoinedWithoutRepeats() {
        val u = ScreenPicture.union(listOf(listOf(1, 2, 3, 4), listOf(5, 6, 7, 8)), listOf(listOf(5, 6, 7, 8), listOf(9, 9, 20, 20)))
        assertEquals(listOf(listOf(1, 2, 3, 4), listOf(5, 6, 7, 8), listOf(9, 9, 20, 20)), u)
    }

    @Test fun aMaskInPictureIsScaledPaddedAndCutToThePicture() {
        assertEquals(listOf(46, 96, 254, 134), ScreenPicture.maskInPicture(listOf(100, 200, 500, 260), 0.5, 540, 1170, pad = 4))
        assertEquals(listOf(0, 0, 54, 34), ScreenPicture.maskInPicture(listOf(0, 0, 100, 60), 0.5, 540, 1170, pad = 4))
        assertEquals(listOf(496, 1096, 540, 1170), ScreenPicture.maskInPicture(listOf(1000, 2200, 1200, 2400), 0.5, 540, 1170, pad = 4))
        assertNull(ScreenPicture.maskInPicture(listOf(2000, 3000, 2100, 3100), 0.5, 540, 1170, pad = 4))
    }

    @Test fun everyErrorCodeHasPlainWords() {
        for (c in 1..6) assertTrue(ScreenPicture.errorText(c).length > 20)
        assertTrue(ScreenPicture.errorText(3).contains("wait"))
        assertTrue(ScreenPicture.errorText(6).contains("secure window"))
        assertTrue(ScreenPicture.errorText(99).contains("99"))
    }
}
