package app.egpt.android.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.os.SystemClock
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
        /** A line for the log: never what is said. */
        fun log(what: String)
        /** Where the sound goes now and how loud, for the log. */
        fun output(): String
    }

    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private val queue = SpeechQueue()
    private var paused = false
    private var running: String? = null
    private var counter = 0
    private var burst = false
    private var hold = false
    // The sound outlives the engine's "done" on some engines: what it said is counted until its audio has surely ended.
    private var startedAt = 0L
    private var runningLen = 0
    private var tailing = false
    private var tailGen = 0
    private val audioBytes = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var rate = 0
    @Volatile private var channels = 1
    @Volatile private var bytesPer = 2
    @Volatile private var audioFor: String? = null

    /** The engine package that reads (for the log), "" when unknown. */
    val engine: String get() = try { tts?.defaultEngine.orEmpty() } catch (_: Exception) { "" }

    /** When the last sound ended (elapsed realtime), 0 before any. */
    var lastEndAt = 0L
        private set

    /** True while something is being said, waits to be, or its sound may still be coming out. */
    val active: Boolean get() = running != null || !queue.isEmpty || tailing

    /** True while a sound is going out, or may still be (see [SpeechTail]). */
    val talking: Boolean get() = running != null || tailing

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
                    override fun onBeginSynthesis(utteranceId: String?, sampleRateInHz: Int, audioFormat: Int, channelCount: Int) {
                        audioFor = utteranceId; audioBytes.set(0)
                        rate = sampleRateInHz; channels = channelCount
                        bytesPer = when (audioFormat) { AudioFormat.ENCODING_PCM_8BIT -> 1; AudioFormat.ENCODING_PCM_FLOAT -> 4; else -> 2 }
                    }
                    override fun onAudioAvailable(utteranceId: String?, audio: ByteArray?) {
                        if (utteranceId == audioFor && audio != null) audioBytes.addAndGet(audio.size.toLong())
                    }
                    override fun onDone(utteranceId: String?) { main.post { ended(utteranceId) } }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { main.post { broke(utteranceId, null) } }
                    override fun onError(utteranceId: String?, errorCode: Int) { main.post { broke(utteranceId, errorCode) } }
                    override fun onStop(utteranceId: String?, interrupted: Boolean) { main.post { ended(utteranceId) } }
                })
                ready = true
                pump()
            }
        }
    }

    fun say(sentences: List<Pair<String, String>>) {
        val max = (TextToSpeech.getMaxSpeechInputLength() - 1).coerceIn(200, 1500)
        for ((text, lang) in sentences) for (piece in chunk(text, max)) queue.add(piece, lang)
        pump()
    }

    /** While true nothing new starts (he is speaking: the app never talks over him); what is queued waits. */
    fun hold(on: Boolean) {
        hold = on
        if (!on) pump()
    }

    /** A paused call: what was being said is stopped and goes first again, from its start, when the pause ends. */
    fun pause(on: Boolean) {
        if (on == paused) return
        paused = on
        if (!on) return pump()
        if (queue.putBack()) events.log("reading stopped by the pause: it will be read again")
        cut()
    }

    /** Stops what is being said and forgets what was queued. */
    fun stop() {
        if (active) events.log("reading silenced")
        queue.clear()
        cut()
    }

    private fun cut() {
        if (talking) lastEndAt = SystemClock.elapsedRealtime()
        running = null
        tailing = false
        tailGen++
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
        if (t == null || !ready || hold || paused || running != null || tailing) return
        val max = (TextToSpeech.getMaxSpeechInputLength() - 1).coerceIn(200, 1500)
        val (text, lang) = queue.take(max) ?: return
        try {
            val r = t.setLanguage(Locale(lang))
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) t.setLanguage(Locale.getDefault())
            pickedVoiceFor(ctx, t)?.let { t.setVoice(it) }
            val id = "call#${++counter}"
            runningLen = text.length
            audioBytes.set(0); audioFor = null
            running = id
            events.log("reading started (${text.length} chars, $lang; ${events.output()})")
            if (t.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.ERROR) {
                events.log("speech engine refused to read")
                running = null
                ended(null, force = true)
            }
        } catch (e: Exception) {
            events.log("speech engine failed: ${e.javaClass.simpleName}")
            running = null
            ended(null, force = true)
        }
    }

    private fun broke(id: String?, code: Int?) {
        if (id != running) return
        events.log("speech engine failed to read, error ${code ?: "unknown"}")
        ended(id)
    }

    private fun started(id: String?) {
        if (id != running) return
        // Each piece has its own start: the end of its sound is counted from it.
        startedAt = SystemClock.elapsedRealtime()
        if (burst) return
        burst = true
        events.spokeFirst()
    }

    private fun ended(id: String?, force: Boolean = false) {
        if (!force && id != running) return
        val now = SystemClock.elapsedRealtime()
        val gone = if (id == audioFor) SpeechTail.audioMs(audioBytes.get(), rate, channels, bytesPer) else 0L
        val start = if (startedAt > 0) startedAt else now
        val until = if (force) now else SpeechTail.endsAt(start, now, gone, runningLen)
        running = null
        if (until > now + 50) {
            tailing = true
            val gen = ++tailGen
            main.postDelayed({ if (tailing && gen == tailGen) { tailing = false; finish() } }, until - now)
        } else finish()
    }

    /** Its sound is over: the next sentence, or all is said. */
    private fun finish() {
        lastEndAt = SystemClock.elapsedRealtime()
        startedAt = 0
        queue.done()
        events.log("reading finished")
        if (!queue.isEmpty) { pump(); return }
        burst = false
        events.spokeAll()
    }
}
