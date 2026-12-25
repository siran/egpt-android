package app.egpt.android.call

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.annotation.RequiresApi
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/** What the call's microphone thread hands the phone's recognizer: the samples of an utterance as they come. */
interface SpeechTap {
    fun begin(preRoll: ShortArray)
    fun frame(pcm: ShortArray, n: Int)
    /** The utterance is over: closes the audio; returns what the service gets back with the utterance. */
    fun end(): Any?
    fun drop()
}

/** Only the phone's own recognizer is ever used: its audio never leaves the phone. */
@Suppress("DEPRECATION")
object PhoneRecognizers {
    fun available(ctx: Context): Boolean = Build.VERSION.SDK_INT >= 33 && try { SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx) } catch (_: Throwable) { false }

    /** Main thread. */
    fun create(ctx: Context): SpeechRecognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)

    fun base(tag: String): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)

    fun name(code: Int) = when (code) {
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "network timeout"
        SpeechRecognizer.ERROR_NETWORK -> "network"
        SpeechRecognizer.ERROR_AUDIO -> "audio"
        SpeechRecognizer.ERROR_SERVER -> "server"
        SpeechRecognizer.ERROR_CLIENT -> "client"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "no speech heard"
        SpeechRecognizer.ERROR_NO_MATCH -> "no match"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "recognizer busy"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "no permission"
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "too many requests"
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "recognizer disconnected"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "language not supported"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "language not downloaded"
        else -> "error $code"
    }
}

/**
 * One utterance on the phone's recognizer. Our own samples go in through a pipe (EXTRA_AUDIO_SOURCE), so the recognizer never
 * opens the microphone: the call's capture stays the only one. Samples may come on any thread ([begin], [frame], [end]); the
 * recognizer is driven on the main thread, where [Callback] is called too. Segmented session: the recognizer ends when the pipe
 * closes, not when it thinks he paused.
 */
@RequiresApi(33)
class PhoneSession(private val ctx: Context, private val plan: SttPlan, private val cb: Callback) : SpeechTap {
    interface Callback {
        fun partial(text: String)
        fun done(f: SttFinal)
        fun failed(reason: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private val pipe: Array<ParcelFileDescriptor> = ParcelFileDescriptor.createPipe()
    private val queue = LinkedBlockingQueue<ByteArray>()
    private val stop = ByteArray(0)
    private val closed = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)
    @Volatile private var fedSamples = 0L
    private var recognizer: SpeechRecognizer? = null
    private val segments = ArrayList<String>()
    private val scores = ArrayList<Float?>()
    private var detected = ""
    private var switchResult = -1

    val fedMs: Long get() = fedSamples * 1000 / WavFile.SAMPLE_RATE

    init {
        Thread({
            val out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
            try {
                while (true) {
                    val b = queue.take()
                    if (b === stop) break
                    out.write(b)
                }
            } catch (_: IOException) {
            } catch (_: InterruptedException) {
            } finally {
                try { out.close() } catch (_: IOException) {}
            }
        }, "call-stt-pipe").also { it.isDaemon = true }.start()
    }

    override fun begin(preRoll: ShortArray) {
        frame(preRoll, preRoll.size)
        main.post { listen() }
    }

    override fun frame(pcm: ShortArray, n: Int) {
        if (n <= 0) return
        // Counted even when nobody listens any more: a recognizer that stopped early must show as having missed the rest.
        fedSamples += n
        if (closed.get()) return
        val bb = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
        bb.asShortBuffer().put(pcm, 0, n)
        queue.offer(bb.array())
    }

    override fun end(): Any? { closeAudio(); return this }

    override fun drop() { abort() }

    private fun closeAudio() { if (closed.compareAndSet(false, true)) queue.offer(stop) }

    /** Throws away what was started: the utterance was a noise, or the microphone went away. Any thread. */
    fun abort() {
        finished.set(true)
        if (closed.compareAndSet(false, true)) { queue.clear(); queue.offer(stop) }
        main.post { release() }
    }

    private fun release() {
        try { recognizer?.cancel() } catch (_: Throwable) {}
        try { recognizer?.destroy() } catch (_: Throwable) {}
        recognizer = null
        try { pipe[0].close() } catch (_: IOException) {}
    }

    private fun intent(): Intent {
        val i = PhoneRecognizers.base(plan.primary)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, WavFile.SAMPLE_RATE)
            .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // What he says must reach the being as he said it.
            .putExtra(RecognizerIntent.EXTRA_MASK_OFFENSIVE_WORDS, false)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        if (Build.VERSION.SDK_INT >= 34 && plan.switch) {
            i.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
            i.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, ArrayList(plan.allowed))
            i.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, ArrayList(plan.allowed))
        }
        return i
    }

    private fun listen() {
        if (finished.get()) return
        try {
            val r = PhoneRecognizers.create(ctx)
            recognizer = r
            r.setRecognitionListener(listener)
            r.startListening(intent())
        } catch (t: Throwable) {
            finish("start: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun finish(failure: String?, text: String = "", score: Float? = null) {
        if (!finished.compareAndSet(false, true)) return
        closeAudio()
        // A session with one fixed language is in that language, whatever it says it detected.
        if (!plan.switch) detected = ""
        val lang = SttLangs.lang(detected.ifBlank { plan.primary })
        val wrong = detected.isNotBlank() && lang != SttLangs.lang(plan.primary) && switchResult != SpeechRecognizer.LANGUAGE_SWITCH_RESULT_SUCCEEDED
        if (failure != null) cb.failed(failure) else cb.done(SttFinal(text, score, lang, wrong, fedMs))
        main.post { release() }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            if (finished.get()) return
            val t = first(partialResults) ?: return
            cb.partial(SttJudge.join(segments + t))
        }

        override fun onSegmentResults(segmentResults: Bundle) {
            val t = first(segmentResults) ?: return
            segments.add(t)
            scores.add(segmentResults.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull())
            if (!finished.get()) cb.partial(SttJudge.join(segments))
        }

        override fun onEndOfSegmentedSession() { endWith(null) }

        override fun onResults(results: Bundle?) { endWith(results) }

        override fun onError(error: Int) {
            val soft = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            if (soft && segments.isNotEmpty()) endWith(null) else finish(PhoneRecognizers.name(error))
        }

        override fun onLanguageDetection(results: Bundle) {
            results.getString(SpeechRecognizer.DETECTED_LANGUAGE)?.takeIf { it.isNotBlank() }?.let { detected = it }
            switchResult = results.getInt(SpeechRecognizer.LANGUAGE_SWITCH_RESULT, switchResult)
        }
    }

    private fun first(b: Bundle?): String? = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    /** The end of the session, from the segments if there were any, else from [results]. */
    private fun endWith(results: Bundle?) {
        if (segments.isNotEmpty()) return finish(null, SttJudge.join(segments), SttJudge.confidence(scores))
        val t = first(results).orEmpty()
        finish(null, t, SttJudge.confidence(listOf(results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull())))
    }
}

/** The phone's models: what they are, and a download. Main thread. */
@RequiresApi(33)
object PhoneSupportCheck {
    private val main = Handler(Looper.getMainLooper())

    /** Asks the on-device recognizer which languages it has; [done] gets null when it cannot say (once, within a few seconds). */
    fun check(ctx: Context, done: (SttSupport?) -> Unit) {
        val once = AtomicBoolean(false)
        var r: SpeechRecognizer? = null
        fun finish(s: SttSupport?) {
            if (!once.compareAndSet(false, true)) return
            try { r?.destroy() } catch (_: Throwable) {}
            done(s)
        }
        try {
            r = PhoneRecognizers.create(ctx)
            r.checkRecognitionSupport(PhoneRecognizers.base(java.util.Locale.getDefault().toLanguageTag()), ctx.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(s: RecognitionSupport) {
                    finish(SttSupport(s.installedOnDeviceLanguages, s.supportedOnDeviceLanguages, s.pendingOnDeviceLanguages))
                }

                override fun onError(error: Int) { finish(null) }
            })
            main.postDelayed({ finish(null) }, 6000)
        } catch (t: Throwable) {
            finish(null)
        }
    }

    /** Asks for the download of the models of [tags]; [progress] gets 0..100, then [done] once with whether none failed. */
    fun download(ctx: Context, tags: List<String>, progress: (Int) -> Unit, done: (Boolean) -> Unit) {
        var left = tags.size
        var ok = true
        if (left == 0) return done(true)
        fun one(good: Boolean) { if (!good) ok = false; if (--left == 0) done(ok) }
        for (tag in tags) {
            var r: SpeechRecognizer? = null
            val once = AtomicBoolean(false)
            fun finish(good: Boolean) {
                if (!once.compareAndSet(false, true)) return
                try { r?.destroy() } catch (_: Throwable) {}
                one(good)
            }
            try {
                r = PhoneRecognizers.create(ctx)
                val i = PhoneRecognizers.base(tag)
                if (Build.VERSION.SDK_INT >= 34) {
                    r.triggerModelDownload(i, ctx.mainExecutor, object : ModelDownloadListener {
                        override fun onProgress(completedPercent: Int) { progress(completedPercent) }
                        override fun onScheduled() { finish(true) }
                        override fun onSuccess() { finish(true) }
                        override fun onError(error: Int) { finish(false) }
                    })
                } else {
                    r.triggerModelDownload(i)
                    main.postDelayed({ finish(true) }, 1000)
                }
            } catch (t: Throwable) {
                finish(false)
            }
        }
    }
}
