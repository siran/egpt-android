package app.egpt.android.call

import android.content.Context

/** The call's settings, on this phone. */
object CallPrefs {
    /** Seconds of silence that end what he says: the choices of the setting, in milliseconds. */
    val silenceChoices = listOf(800, 1000, 1200, 1600, 2000, 2500)

    private fun p(c: Context) = (c.applicationContext ?: c).getSharedPreferences("call", Context.MODE_PRIVATE)

    fun silenceMs(c: Context): Int = p(c).getInt("silenceMs", 1200).let { if (it in silenceChoices) it else 1200 }

    fun setSilenceMs(c: Context, ms: Int) = p(c).edit().putInt("silenceMs", ms).apply()

    /** Hearing him while the app speaks (needs the phone's echo canceller); off until he turns it on. */
    fun bargeIn(c: Context): Boolean = p(c).getBoolean("bargeIn", false)

    fun setBargeIn(c: Context, on: Boolean) = p(c).edit().putBoolean("bargeIn", on).apply()

    /** The loudspeaker is the default; off means the earpiece. */
    fun speaker(c: Context): Boolean = p(c).getBoolean("speaker", true)

    fun setSpeaker(c: Context, on: Boolean) = p(c).edit().putBoolean("speaker", on).apply()

    /** How speech becomes text: on the node (default) or on the phone. Read when a call starts. */
    fun stt(c: Context): SttWay = if (p(c).getString("stt", "node") == "phone") SttWay.Phone else SttWay.Node

    fun setStt(c: Context, way: SttWay) = p(c).edit().putString("stt", if (way == SttWay.Phone) "phone" else "node").apply()

    fun sttLang(c: Context): SttLang = SttLang.entries.firstOrNull { it.name == p(c).getString("sttLang", "") } ?: SttLang.Auto

    fun setSttLang(c: Context, l: SttLang) = p(c).edit().putString("sttLang", l.name).apply()
}
