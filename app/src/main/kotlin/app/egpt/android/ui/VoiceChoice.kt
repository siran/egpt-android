package app.egpt.android.ui

import java.util.Locale

/** A voice of the phone's speech engine, as Android describes it. */
data class VoiceOption(val name: String, val language: String, val country: String, val needsNetwork: Boolean, val installed: Boolean)

/** Which voices Settings offers for reading aloud. No download: only what is installed and speaks offline. */
object VoiceChoice {
    /** Languages the page's text is read in. */
    val languages = listOf("es" to "Spanish", "en" to "English")

    fun offered(all: List<VoiceOption>, language: String): List<VoiceOption> =
        all.filter { it.language == language && it.installed && !it.needsNetwork }.sortedWith(compareBy({ it.country }, { it.name }))

    /** "Mexico · es-mx-x-abc-local": the region, then the engine's own name for it. */
    fun label(v: VoiceOption): String =
        listOfNotNull(v.country.takeIf { it.isNotBlank() }?.let { Locale("", it).getDisplayCountry(Locale.ENGLISH).ifBlank { it } }, v.name).joinToString(" \u00b7 ")

    /** The saved choice if the engine still offers it; else null, which is the engine's own voice. */
    fun current(offered: List<VoiceOption>, saved: String?): VoiceOption? = offered.firstOrNull { it.name == saved }
}
