package app.egpt.android.ui

import android.content.Context

/** Settings of this phone that the UI reads: the page's counter switch and the read-aloud voices. */
object UiPrefs {
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("ui", Context.MODE_PRIVATE)

    /** The number on new chats: "on", "off", or "" while never set here (the page then keeps its own setting). */
    fun chatsCount(c: Context): String = p(c).getString("chatsCount", "") ?: ""

    fun setChatsCount(c: Context, on: Boolean) = p(c).edit().putString("chatsCount", if (on) "on" else "off").apply()

    /** The read-aloud voice picked for a language ("es", "en"); null: the engine's own. */
    fun voice(c: Context, lang: String): String? = p(c).getString("voice.$lang", null)

    fun setVoice(c: Context, lang: String, name: String?) {
        val e = p(c).edit()
        if (name == null) e.remove("voice.$lang") else e.putString("voice.$lang", name)
        e.apply()
    }
}
