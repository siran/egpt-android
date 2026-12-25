package app.egpt.android.ui

import android.content.Context
import android.os.Build
import android.speech.tts.TextToSpeech
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import java.util.Locale

/** The language of [text] as the phone's text classifier sees it (API 29+), or null when it is not sure. Not on the main thread. */
internal fun detectTextLocale(ctx: Context, text: String): Locale? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    return try {
        val tc = ctx.getSystemService(TextClassificationManager::class.java)?.textClassifier ?: return null
        val lang = tc.detectLanguage(TextLanguage.Request.Builder(text.take(1000)).build())
        var best: Locale? = null
        var score = 0f
        for (i in 0 until lang.localeHypothesisCount) {
            val l = lang.getLocale(i)
            val c = lang.getConfidenceScore(l)
            if (c > score) { score = c; best = l.toLocale() }
        }
        if (score >= 0.5f) best else null
    } catch (e: Exception) {
        null
    }
}

/** Sets the voice and pitch on [t], before every speak. [voice] null keeps the engine's own for the language set. */
internal fun applyVoice(ctx: Context, t: TextToSpeech, voice: android.speech.tts.Voice? = pickedVoiceFor(ctx, t)) {
    voice?.let { t.setVoice(it) }
    t.setPitch(UiPrefs.voicePitch(ctx))
}

/** The voice chosen in Settings for the language now set on [t], when the engine still has it. */
private fun pickedVoiceFor(ctx: Context, t: TextToSpeech): android.speech.tts.Voice? = try {
    val name = t.voice?.locale?.language?.let { UiPrefs.voice(ctx, it) }
    if (name == null) null else t.voices?.firstOrNull { it.name == name }
} catch (e: Exception) {
    null
}
