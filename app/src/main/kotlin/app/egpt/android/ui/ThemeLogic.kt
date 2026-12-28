package app.egpt.android.ui

/** Pure rules of the app's theme: no Android classes, so they run in JVM tests. Colours are 0xRRGGBB ints. */
object ThemeLogic {
    /** "light" is Milk and "dark" is Night; the four between them are the coffee looks of [looks]. */
    val modes = listOf("system", "light", "french-toast", "arabic", "vienna", "italian", "dark")

    /**
     * A coffee look's colours, the page's own (app.css). [panel] is the background, [field] a step off it, [card] a raised surface;
     * [accent] fills (with [onAccent]) and [link] is accent-coloured text.
     */
    data class Look(
        val dark: Boolean, val panel: Int, val field: Int, val card: Int, val text: Int, val muted: Int, val border: Int,
        val accent: Int, val onAccent: Int, val link: Int, val accent2: Int, val onAccent2: Int,
        val ok: Int, val warn: Int, val error: Int, val errorBack: Int
    )

    val looks: Map<String, Look> = mapOf(
        "french-toast" to Look(
            false, 0xF7ECD9, 0xF3E5CC, 0xECDCC0, 0x3A2A18, 0x7D6748, 0xE2CFAE,
            0xA95B18, 0xFFF8EE, 0x92500F, 0x2F6B4F, 0xFFFFFF,
            0x22633A, 0x8A5A00, 0x8F1F14, 0xF5D3C2
        ),
        "arabic" to Look(
            false, 0xD9BF9C, 0xD3B793, 0xCBAE87, 0x2F1F10, 0x644B2F, 0xC0A27A,
            0x7A3F12, 0xFFF3E2, 0x6B350C, 0x1D5560, 0xFFFFFF,
            0x17492A, 0x6E4300, 0x741509, 0xE8BFA4
        ),
        "vienna" to Look(
            true, 0x6B4A32, 0x62432D, 0x7D5A3F, 0xF8ECDC, 0xDCC3A6, 0x7C5B42,
            0xF0B262, 0x2C1A0C, 0xFFDFB3, 0xA9DCB5, 0x10240F,
            0xC9F2D1, 0xFFD166, 0xFFD9D3, 0x6E2318
        ),
        "italian" to Look(
            true, 0x2B1B12, 0x24160E, 0x3B281C, 0xF1E3D3, 0xB79C84, 0x3D2A1E,
            0xD98A3D, 0x1F120A, 0xE0974F, 0x8CC9A0, 0x0E2214,
            0x9ADFAE, 0xE8B23A, 0xFFB4A8, 0x4F1A12
        )
    )

    /** The eight swatches offered in Settings. */
    val palette = listOf("#2b67e8", "#4f46e5", "#0f9488", "#1f8a4c", "#d99a00", "#e8742b", "#e0457b", "#8b5cf6")

    private val HEX = Regex("^#[0-9a-fA-F]{6}$")

    /** One of [modes]; anything else is "system". */
    fun mode(raw: String): String = if (raw in modes) raw else "system"

    /** "#rrggbb" in lower case, or "" (the default) when [raw] is not a valid hex colour. */
    fun hex(raw: String): String = if (HEX.matches(raw)) raw.lowercase() else ""

    /** Dark or not: a chosen look says, "system" follows the phone. */
    fun isDark(mode: String, systemDark: Boolean): Boolean = when (mode(mode)) {
        "system" -> systemDark
        else -> looks[mode]?.dark ?: (mode == "dark")
    }

    /** UiModeManager.MODE_NIGHT_AUTO / _NO / _YES for [mode]: "system" follows the phone. */
    fun nightMode(mode: String): Int = when {
        mode(mode) == "system" -> 0
        isDark(mode, false) -> 2
        else -> 1
    }

    /** The background of [mode]'s scheme, 0xRRGGBB (Milk and Night: Material 3's): what the window shows behind the screens. */
    fun windowBackground(mode: String, systemDark: Boolean): Int =
        looks[mode]?.panel ?: if (isDark(mode, systemDark)) 0x1C1B1F else 0xFFFBFE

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

    private fun darken(rgb: Int, amount: Float): Int {
        fun ch(shift: Int): Int = (((rgb shr shift) and 0xFF) * (1 - amount)).toInt().coerceIn(0, 255)
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** WCAG contrast ratio of two colours. */
    fun contrast(a: Int, b: Int): Double {
        val x = luminance(a)
        val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    /** [rgb], or moved toward white (on a dark surface) or black just far enough to reach [min]:1 on [on]. */
    fun readable(rgb: Int, on: Int, min: Double): Int {
        val up = luminance(on) < 0.18
        for (step in 0..20) {
            val x = if (up) lighten(rgb, step / 20f) else darken(rgb, step / 20f)
            if (contrast(x, on) >= min) return x
        }
        return if (up) 0xFFFFFF else 0x000000
    }

    /** [muted] as text that must read on both [card] and [back]. */
    fun mutedOn(muted: Int, card: Int, back: Int): Int = readable(readable(muted, card, 4.5), back, 4.5)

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
        // A coffee look goes as light or dark plus its name: an older page knows only the first.
        if (m != "system") parts += "\"mode\":\"${if (isDark(m, false)) "dark" else "light"}\""
        if (m in looks) parts += "\"look\":\"$m\""
        val a = hex(accent)
        if (a.isNotEmpty()) parts += "\"accent\":\"$a\""
        val b = hex(accent2)
        if (b.isNotEmpty()) parts += "\"accent2\":\"$b\""
        return parts.joinToString(",", "{", "}")
    }
}
