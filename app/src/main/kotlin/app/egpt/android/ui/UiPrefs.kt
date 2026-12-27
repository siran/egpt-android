package app.egpt.android.ui

import android.content.Context

/** Settings of this phone that the UI reads: the page's counter switch, the language and the read-aloud voices and pitch. */
object UiPrefs {
    private fun p(c: Context) = (c.applicationContext ?: c).getSharedPreferences("ui", Context.MODE_PRIVATE)

    /** The number on new chats: "on", "off", or "" while never set here (the page then keeps its own setting). */
    fun chatsCount(c: Context): String = p(c).getString("chatsCount", "") ?: ""

    fun setChatsCount(c: Context, on: Boolean) = p(c).edit().putString("chatsCount", if (on) "on" else "off").apply()

    /** True once the node's page has loaded and its offline copy (the page's service worker) is in place; it then opens offline. */
    fun webReady(c: Context, nodeId: String): Boolean = p(c).getBoolean("webReady:$nodeId", false)

    fun setWebReady(c: Context, nodeId: String) = p(c).edit().putBoolean("webReady:$nodeId", true).apply()

    /** Keep the GPS in photos that are sent (needs ACCESS_MEDIA_LOCATION); off until the user turns it on. */
    fun keepPhotoLocation(c: Context): Boolean = p(c).getBoolean("keepPhotoLocation", false)

    fun setKeepPhotoLocation(c: Context, on: Boolean) = p(c).edit().putBoolean("keepPhotoLocation", on).apply()

    /** How a photo is sent: "standard", "hd" (the default) or "original" (as a file). */
    fun photoQuality(c: Context): String = p(c).getString("photoQuality", "")?.takeIf { it == "standard" || it == "original" } ?: "hd"

    fun setPhotoQuality(c: Context, quality: String) = p(c).edit().putString("photoQuality", quality).apply()

    /** The app's language: "" while Automatic (the phone's), else "es" or "en". */
    fun language(c: Context): String = p(c).getString("language", "")?.takeIf { it == "es" || it == "en" } ?: ""

    fun setLanguage(c: Context, choice: String) = p(c).edit().putString("language", choice).apply()

    /** "system" (default) or a look of [ThemeLogic.modes]. */
    fun themeMode(c: Context): String = ThemeLogic.mode(p(c).getString("themeMode", "") ?: "")

    /** Accent colours: "" = default, else "#rrggbb". */
    fun accent(c: Context): String = ThemeLogic.hex(p(c).getString("accent", "") ?: "")

    fun accent2(c: Context): String = ThemeLogic.hex(p(c).getString("accent2", "") ?: "")

    fun setTheme(c: Context, mode: String, accent: String, accent2: String) =
        p(c).edit().putString("themeMode", ThemeLogic.mode(mode)).putString("accent", ThemeLogic.hex(accent))
            .putString("accent2", ThemeLogic.hex(accent2)).apply()

    fun voicePitch(c: Context): Float = VoicePitch.clamp(p(c).getFloat("voicePitch", VoicePitch.DEFAULT))

    fun setVoicePitch(c: Context, pitch: Float) = p(c).edit().putFloat("voicePitch", VoicePitch.clamp(pitch)).apply()

    /** The read-aloud voice picked for a language ("es", "en"); null: the engine's own. */
    fun voice(c: Context, lang: String): String? = p(c).getString("voice.$lang", null)

    fun setVoice(c: Context, lang: String, name: String?) {
        val e = p(c).edit()
        if (name == null) e.remove("voice.$lang") else e.putString("voice.$lang", name)
        e.apply()
    }
}
