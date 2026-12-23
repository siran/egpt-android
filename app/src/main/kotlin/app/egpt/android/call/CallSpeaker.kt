package app.egpt.android.call

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.egpt.android.ui.chunk
import app.egpt.android.ui.pickedVoiceFor
import java.util.Locale

/**
 * The phone's own speech engine, with the voice picked in Settings for each language. Sentences come in with their language;
 * those next to each other in one language are said as one utterance, and a change of language waits for the one before
 * to end, so the voice is set for each. Everything runs on the main thread.
 */
class CallSpeaker(private val ctx: Context, private val events: Events) {
    interface Events {
        /** The first sound of what is said now. */
        fun spokeFirst()
        /** All that was queued has been said. */
        fun spokeAll()
        /** The engine could not start. */
        fun engineFailed()
    }

    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private val queue = ArrayDeque<Pair<String, String>>()
    private var running: String? = null
    private var counter = 0
    private var burst = false
    private var hold = false

    /** True while something is being said or waits to be. */
    val active: Boolean get() = running != null || queue.isNotEmpty()

    /** True only while a sound is going out. */
    val talking: Boolean get() = running != null

    init {
        tts = TextToSpeech(ctx.applicationContext) { status ->
            main.post {
                val t = tts
                if (status != TextToSpeech.SUCCESS || t == null) { events.engineFailed(); return@post }
                t.setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                )
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) { main.post { started(utteranceId) } }
                    override fun onDone(utteranceId: String?) { main.post { ended(utteranceId) } }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { main.post { ended(utteranceId) } }
                    override fun onError(utteranceId: String?, errorCode: Int) { main.post { ended(utteranceId) } }
                    override fun onStop(utteranceId: String?, interrupted: Boolean) { main.post { ended(utteranceId) } }
                })
                ready = true
                pump()
            }
        }
    }

    fun say(sentences: List<Pair<String, String>>) {
        val max = (TextToSpeech.getMaxSpeechInputLength() - 1).coerceIn(200, 1500)
        for ((text, lang) in sentences) for (piece in chunk(text, max)) queue.addLast(piece to lang)
        pump()
    }

    /** While true nothing new starts (he is speaking: the app never talks over him); what is queued waits. */
    fun hold(on: Boolean) {
        hold = on
        if (!on) pump()
    }

    /** Stops what is being said and forgets what was queued. */
    fun stop() {
        queue.clear()
        running = null
        burst = false
        try { tts?.stop() } catch (_: Exception) {}
    }

    fun shutdown() {
        stop()
        try { tts?.shutdown() } catch (_: Exception) {}
        tts = null
        ready = false
    }

    private fun pump() {
        val t = tts
        if (t == null || !ready || hold || running != null || queue.isEmpty()) return
        val lang = queue.first().second
        val max = (TextToSpeech.getMaxSpeechInputLength() - 1).coerceIn(200, 1500)
        val sb = StringBuilder()
        while (queue.isNotEmpty() && queue.first().second == lang && (sb.isEmpty() || sb.length + queue.first().first.length + 1 <= max)) {
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(queue.removeFirst().first)
        }
        try {
            val r = t.setLanguage(Locale(lang))
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) t.setLanguage(Locale.getDefault())
            pickedVoiceFor(ctx, t)?.let { t.setVoice(it) }
            val id = "call#${++counter}"
            running = id
            if (t.speak(sb.toString(), TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.ERROR) { running = null; ended(null, force = true) }
        } catch (e: Exception) {
            running = null
            ended(null, force = true)
        }
    }

    private fun started(id: String?) {
        if (id != running || burst) return
        burst = true
        events.spokeFirst()
    }

    private fun ended(id: String?, force: Boolean = false) {
        if (!force && id != running) return
        running = null
        if (queue.isNotEmpty()) { pump(); return }
        burst = false
        events.spokeAll()
    }
}
