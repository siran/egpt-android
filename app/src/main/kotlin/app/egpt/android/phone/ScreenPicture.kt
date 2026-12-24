package app.egpt.android.phone

import app.egpt.android.phone.ScreenLogic.UiNode
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure part of `screen {image:true}`: the size of the picture, when it is small enough, which windows forbid it, which
 * password fields are blacked out, and how picture pixels map to screen pixels. The capture itself is in [ScreenControl].
 */
object ScreenPicture {
    const val DEFAULT_SIDE = 1080
    const val MIN_SIDE = 480
    const val MAX_SIDE = 2340
    const val FIRST_QUALITY = 70
    private const val FLOOR_SIDE = 320
    /** What the result body adds around `data` (id, ok), with room to spare. */
    const val ENVELOPE = 4096

    /** The long side asked for (`max`), kept within MIN_SIDE..MAX_SIDE; the default when absent or not a number. */
    fun sideFrom(arg: Any?): Int = (arg as? Number)?.toInt()?.coerceIn(MIN_SIDE, MAX_SIDE) ?: DEFAULT_SIDE

    /** The picture's size: the long side at most [side], the shape kept, never larger than the screen. */
    fun size(w: Int, h: Int, side: Int): Pair<Int, Int> {
        val long = max(w, h)
        if (long <= side) return w to h
        val k = side.toDouble() / long
        return max(1, (w * k).roundToInt()) to max(1, (h * k).roundToInt())
    }

    /** Picture pixels per screen pixel. A picture point (x, y) is the screen point (x / scale, y / scale). */
    fun scale(pictureW: Int, screenW: Int): Double = ((pictureW.toDouble() / screenW) * 1_000_000).roundToInt() / 1_000_000.0

    fun toScreen(px: Int, scale: Double): Int = (px / scale).roundToInt()

    /** The URL-safe alphabet (no / or +), because org.json escapes every / and the body would then outgrow what is counted here. */
    fun base64Len(bytes: Int): Int = (bytes + 2) / 3 * 4

    /** Does the answer fit: the picture as base64, the rest of `data` ([otherBytes], as JSON) and the envelope under [limit]? */
    fun fits(jpegBytes: Int, otherBytes: Int, limit: Int): Boolean = base64Len(jpegBytes) + otherBytes + ENVELOPE <= limit

    data class Step(val side: Int, val quality: Int)

    /** The next, smaller try: lower quality (70, 55, 40), then a side a fifth shorter at 55 again; null below the floor. */
    fun next(s: Step): Step? = when {
        s.quality > 55 -> Step(s.side, 55)
        s.quality > 40 -> Step(s.side, 40)
        s.side * 4 / 5 >= FLOOR_SIDE -> Step(s.side * 4 / 5, 55)
        else -> null
    }

    /** One window of the screen as read: [pkg] null when it could not be read; [app]: an app's window (not a bar or the keyboard). */
    data class Win(val pkg: String?, val app: Boolean, val tree: UiNode?, val cut: Boolean)

    /** [refusal]: why no picture may be given; [masks]: password fields to black out, in screen pixels (left, top, right, bottom). */
    data class Look(val refusal: String?, val masks: List<List<Int>>)

    /** Every visible window is checked, not only the one in front (split screen, picture in picture). */
    fun look(wins: List<Win>, isExcluded: (String) -> Boolean): Look {
        if (wins.isEmpty()) return Look("the windows on the screen could not be listed, so the picture is not given", emptyList())
        val masks = ArrayList<List<Int>>()
        for (w in wins) {
            if (w.pkg != null && isExcluded(w.pkg)) return Look("a window of an excluded app is on the screen (${w.pkg}), so the picture is not given", emptyList())
            if (w.tree == null) {
                if (w.app) return Look("an app window on the screen could not be read, so the picture is not given", emptyList())
                continue
            }
            if (w.cut) return Look("a window on the screen has too many views to be sure of its password fields, so the picture is not given", emptyList())
            masks += passwordRects(w.tree)
        }
        return Look(null, masks)
    }

    /** Visible password fields with an area; what is not visible hides its children too. */
    fun passwordRects(n: UiNode): List<List<Int>> {
        if (!n.visible) return emptyList()
        val own = if (n.password && n.bounds[2] > n.bounds[0] && n.bounds[3] > n.bounds[1]) listOf(n.bounds) else emptyList()
        return own + n.children.flatMap { passwordRects(it) }
    }

    /** What the picture shows on the screen at two moments: the fields of either are blacked out. */
    fun union(a: List<List<Int>>, b: List<List<Int>>): List<List<Int>> = (a + b).distinct()

    /** A mask in screen pixels as a rectangle of the picture, a little larger, cut to the picture; null when nothing is left of it. */
    fun maskInPicture(r: List<Int>, scale: Double, pictureW: Int, pictureH: Int, pad: Int = 4): List<Int>? {
        val l = max(0, (r[0] * scale).toInt() - pad)
        val t = max(0, (r[1] * scale).toInt() - pad)
        val rr = min(pictureW, (r[2] * scale).roundToInt() + pad)
        val b = min(pictureH, (r[3] * scale).roundToInt() + pad)
        return if (rr > l && b > t) listOf(l, t, rr, b) else null
    }

    /** The system's reasons for no picture (AccessibilityService.ERROR_TAKE_SCREENSHOT_*), in plain words. */
    fun errorText(code: Int): String = when (code) {
        1 -> "the system could not take the picture (internal error); ask again"
        2 -> "the system gave this service no access to pictures; the user turns the eGPT accessibility service off and on again in the phone's Accessibility settings"
        3 -> "pictures are limited to about three a second; wait a moment and ask again"
        4 -> "the system could not capture the display (this is also what it answers for some protected screens)"
        5 -> "the system found no such window to capture"
        6 -> "the screen shows protected content (a secure window), which the system does not give as a picture"
        else -> "the system refused the picture (code $code)"
    }

    const val MISSING_CAPABILITY = "this accessibility service was set up without permission for pictures: the user turns the eGPT service off and on again in the phone's Accessibility settings (open page accessibility); if that does not help, the app must be updated"
    const val NEEDS_ANDROID_11 = "a picture of the screen needs Android 11 or newer"
    const val OLD_NODE = "this node cannot take pictures from the phone yet (it must be updated); the elements are given"

    /** How picture pixels map to screen pixels, said to the being: `act tap {x,y}` takes screen pixels. */
    const val MAP_NOTE = "Picture pixels are not screen pixels: screen_x = picture_x / scale, screen_y = picture_y / scale. The b boxes of the elements, and act tap {x,y}, are in screen pixels (screen_width x screen_height). Password fields are blacked out. A protected (FLAG_SECURE) window may come out black: its elements may still be listed."
}
