package app.egpt.android.call

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Handler
import android.os.Looper

/** 16-bit samples that grow. */
class PcmBuffer {
    private var a = ShortArray(16000 * 4)
    var size = 0
        private set

    fun append(src: ShortArray, n: Int) {
        if (size + n > a.size) a = a.copyOf(maxOf(a.size * 2, size + n))
        System.arraycopy(src, 0, a, size, n)
        size += n
    }

    fun drop(fromEnd: Int) { size = (size - fromEnd).coerceAtLeast(0) }

    fun toArray(): ShortArray = a.copyOf(size)
}

/**
 * The microphone, listened to until [stop]: the levels go through the [Endpointer], and what he says (a little before it
 * started, up to a little after it ended) comes out as one [Events.utterance]. Nothing is kept while nobody speaks.
 * The events arrive on the main thread.
 */
class MicCapture(
    private val ctx: Context, private val cfg: EndpointConfig, private val communication: Boolean, private val events: Events,
    /** Gets the samples of each utterance as they come, on the capture thread (the phone's recognizer); null for none. */
    private val tap: SpeechTap? = null
) {
    interface Events {
        fun level(db: Float, floorDb: Float, speaking: Boolean)
        fun started()
        /** [token] is what the tap's end returned, null without a tap. */
        fun utterance(pcm: ShortArray, speechMs: Int, peakDb: Float, floorDb: Float, endedAtMs: Long, cut: Boolean, token: Any?)
        fun dead()
        fun failed(why: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private val endpointer = Endpointer(cfg)
    @Volatile private var running = false
    @Volatile private var record: AudioRecord? = null
    @Volatile private var aboveFloor = 0f
    private var thread: Thread? = null
    @Volatile private var keepOnStop = false
    private var aec: AcousticEchoCanceler? = null

    val isRunning: Boolean get() = running

    /** While the app itself speaks (barge-in) a voice must be this much louder than the floor. */
    fun setExtraMargin(db: Float) { aboveFloor = db }

    /** False when the microphone could not be opened. */
    fun start(): Boolean {
        if (running) return true
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
        val frame = WavFile.SAMPLE_RATE * cfg.frameMs / 1000
        val minBuf = AudioRecord.getMinBufferSize(WavFile.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return false
        val source = if (communication) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
        val r = try {
            AudioRecord(source, WavFile.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, frame * 2 * 8))
        } catch (e: Exception) {
            return false
        }
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }
        if (communication && AcousticEchoCanceler.isAvailable()) {
            try { aec = AcousticEchoCanceler.create(r.audioSessionId)?.also { it.setEnabled(true) } } catch (_: Exception) {}
        }
        try { r.startRecording() } catch (e: Exception) { r.release(); return false }
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { r.release(); return false }
        record = r
        endpointer.reset()
        running = true
        thread = Thread({ loop(r, frame) }, "call-mic").also { it.start() }
        return true
    }

    /** Closes the microphone now. What was being said is dropped, or with [keep] comes out as an utterance if it is long enough to be one. */
    fun stop(keep: Boolean = false) {
        keepOnStop = keep
        running = false
        val r = record
        record = null
        try { r?.stop() } catch (_: Exception) {}
        try { thread?.join(400) } catch (_: InterruptedException) {}
        thread = null
        try { aec?.release() } catch (_: Exception) {}
        aec = null
        try { r?.release() } catch (_: Exception) {}
    }

    private fun loop(r: AudioRecord, frame: Int) {
        val buf = ShortArray(frame)
        val watch = MicWatch(cfg.frameMs)
        val preRoll = ArrayDeque<ShortArray>()
        val preMax = 300 / cfg.frameMs
        var utter: PcmBuffer? = null
        var frames = 0
        while (running) {
            val n = try { r.read(buf, 0, frame) } catch (e: Exception) { -1 }
            if (n <= 0) {
                if (running) main.post { events.failed("read $n") }
                break
            }
            val db = Levels.db(buf, n)
            if (watch.feed(Levels.allZero(buf, n))) main.post { events.dead() }
            endpointer.extraMarginDb = aboveFloor
            val sig = endpointer.feed(db)
            val copy = buf.copyOf(n)
            when (sig) {
                Signal.Started -> {
                    val u = PcmBuffer()
                    for (f in preRoll) u.append(f, f.size)
                    u.append(copy, n)
                    utter = u
                    tap?.begin(u.toArray())
                    main.post { events.started() }
                }
                else -> if (utter != null) { utter.append(copy, n); tap?.frame(copy, n) }
            }
            if (utter == null) {
                preRoll.addLast(copy)
                while (preRoll.size > preMax) preRoll.removeFirst()
            }
            when (sig) {
                Signal.Ended, Signal.Cut -> {
                    utter?.let { emit(it, endpointer.tailMs, sig == Signal.Cut) }
                    utter = null
                }
                Signal.Discarded -> { if (utter != null) tap?.drop(); utter = null }
                else -> {}
            }
            if (++frames % 3 == 0) {
                val speaking = endpointer.speaking
                val floor = endpointer.floorDb
                main.post { events.level(db, floor, speaking) }
            }
        }
        utter?.let { if (keepOnStop && endpointer.voicedMs >= cfg.minSpeechMs) emit(it, 0, false) else tap?.drop() }
    }

    /** On the capture thread: the utterance is over, with [tail] ms of silence at its end. */
    private fun emit(u: PcmBuffer, tail: Int, cut: Boolean) {
        val token = tap?.end()
        u.drop((tail - 400).coerceAtLeast(0) * WavFile.SAMPLE_RATE / 1000)
        val pcm = u.toArray()
        val speech = endpointer.voicedMs
        val peak = endpointer.peakDb
        val floor = endpointer.floorDb
        val at = android.os.SystemClock.elapsedRealtime() - tail
        main.post { events.utterance(pcm, speech, peak, floor, at, cut, token) }
    }
}
