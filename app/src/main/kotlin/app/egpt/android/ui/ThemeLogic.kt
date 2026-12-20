package app.egpt.android.ui

/** Pure rules of the app's theme: no Android classes, so they run in JVM tests. Colours are 0xRRGGBB ints. */
object ThemeLogic {
    val modes = listOf("system", "light", "dark")

    /** The eight swatches offered in Settings. */
    val palette = listOf("#2b67e8", "#4f46e5", "#0f9488", "#1f8a4c", "#d99a00", "#e8742b", "#e0457b", "#8b5cf6")

    private val HEX = Regex("^#[0-9a-fA-F]{6}$")

    /** "system", "light" or "dark"; anything else is "system". */
    fun mode(raw: String): String = if (raw == "light" || raw == "dark") raw else "system"

    /** "#rrggbb" in lower case, or "" (the default) when [raw] is not a valid hex colour. */
    fun hex(raw: String): String = if (HEX.matches(raw)) raw.lowercase() else ""

    /** Dark or not: an explicit mode wins, "system" follows the phone. */
    fun isDark(mode: String, systemDark: Boolean): Boolean = when (mode(mode)) {
        "dark" -> true
        "light" -> false
        else -> systemDark
    }

    /** UiModeManager.MODE_NIGHT_AUTO / _NO / _YES for [mode]: "system" follows the phone. */
    fun nightMode(mode: String): Int = when (mode(mode)) {
        "dark" -> 2
        "light" -> 1
        else -> 0
    }

    /** The Material 3 background of the light or dark scheme, 0xRRGGBB: what the window shows until the first frame. */
    fun windowBackground(dark: Boolean): Int = if (dark) 0x1C1B1F else 0xFFFBFE

    fun toInt(hex: String): Int = hex(hex).substring(1).toInt(16)

    fun toHex(rgb: Int): String = "#%06x".format(rgb and 0xFFFFFF)

    /** [rgb] mixed [amount] (0..1) toward white. */
    fun lighten(rgb: Int, amount: Float = 0.35f): Int {
        fun ch(shift: Int): Int {
            val c = (rgb shr shift) and 0xFF
            return (c + (255 - c) * amount).toInt().coerceIn(0, 255)
        }
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** The accent as drawn: lightened in dark mode so it holds against a dark surface. */
    fun accentFor(hex: String, dark: Boolean): Int? {
        if (hex(hex).isEmpty()) return null
        val c = toInt(hex)
        return if (dark) lighten(c) else c
    }

    /** WCAG relative luminance. */
    fun luminance(rgb: Int): Double {
        fun lin(shift: Int): Double {
            val s = ((rgb shr shift) and 0xFF) / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * lin(16) + 0.7152 * lin(8) + 0.0722 * lin(0)
    }

    /** Black or white, whichever reads better on [rgb]. */
    fun onColor(rgb: Int): Int {
        val l = luminance(rgb)
        val vsBlack = (l + 0.05) / 0.05
        val vsWhite = 1.05 / (l + 0.05)
        return if (vsBlack >= vsWhite) 0x000000 else 0xFFFFFF
    }

    /** What the page gets from egptNative.theme(): the choices that are not the default, as JSON ("{}" when all are). */
    fun json(mode: String, accent: String, accent2: String): String {
        // Every value is validated above (a known word or #rrggbb), so nothing needs escaping.
        val parts = mutableListOf<String>()
        val m = mode(mode)
        if (m != "system") parts += "\"mode\":\"$m\""
        val a = hex(accent)
        if (a.isNotEmpty()) parts += "\"accent\":\"$a\""
        val b = hex(accent2)
        if (b.isNotEmpty()) parts += "\"accent2\":\"$b\""
        return parts.joinToString(",", "{", "}")
    }
}
