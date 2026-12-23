package app.egpt.android.call

import kotlin.math.log10
import kotlin.math.sqrt

/** The level of a frame of 16-bit PCM, in dB below full scale (0 = full scale, [FLOOR_DB] = digital silence). */
object Levels {
    const val FLOOR_DB = -96f

    fun db(pcm: ShortArray, count: Int = pcm.size): Float {
        if (count <= 0) return FLOOR_DB
        var sum = 0.0
        for (i in 0 until count) {
            val s = pcm[i] / 32768.0
            sum += s * s
        }
        val rms = sqrt(sum / count)
        return if (rms <= 0.0) FLOOR_DB else maxOf(FLOOR_DB, (20 * log10(rms)).toFloat())
    }

    /** True when every sample is exactly 0: what a capture the system silenced (another app, a call) delivers. */
    fun allZero(pcm: ShortArray, count: Int = pcm.size): Boolean {
        for (i in 0 until count) if (pcm[i].toInt() != 0) return false
        return true
    }
}

/** What the end-of-speech detector is told to do; the defaults are the guesses to tune after a real call. */
data class EndpointConfig(
    val frameMs: Int = 20,
    /** Silence after speech that ends the utterance (the setting). */
    val silenceMs: Int = 1200,
    /** Less voiced time than this is a noise, not something said. */
    val minSpeechMs: Int = 400,
    /** Longer than this is cut and sent; what follows starts a new utterance. */
    val maxUtteranceMs: Int = 60_000,
    /** Frames above the threshold in a row that start an utterance (a click is shorter). */
    val startMs: Int = 60,
    /** Speech is this far above the noise floor. */
    val marginDb: Float = 14f,
    /** Never speech below this, whatever the floor says. */
    val minAbsDb: Float = -52f,
    /** The floor before anything was heard. */
    val initialFloorDb: Float = -62f,
    /** While calibrating, the floor follows fast and nothing can start. */
    val calibrateMs: Int = 300,
    /** Louder than the threshold for this long with no dip of [dipMs], and flat (within [flatDb]), is a noise (a fan), not a voice. */
    val noiseRunMs: Int = 10_000,
    val flatDb: Float = 10f,
    val dipMs: Int = 200
)

enum class Signal { None, Started, Ended, Discarded, Cut }

/**
 * Energy-based end-of-speech detection over frame levels. No audio here: the caller keeps the samples and cuts them
 * at [Signal.Started] / [Signal.Ended] / [Signal.Cut]. The noise floor follows what is heard while nobody speaks (falls
 * quickly, rises slowly), so a fan that starts is first taken for a voice and then stops being one.
 */
class Endpointer(private val cfg: EndpointConfig = EndpointConfig()) {
    var floorDb = cfg.initialFloorDb
        private set
    var speaking = false
        private set
    /** Voiced time of the utterance now going, or of the one that just ended. */
    var voicedMs = 0
        private set
    /** Length of the utterance now going, or of the one that just ended (from its start to its last frame). */
    var lengthMs = 0
        private set
    var peakDb = Levels.FLOOR_DB
        private set
    /** The silence at the end of the utterance that just ended: the caller may cut most of it off. */
    var tailMs = 0
        private set
    /** Added to the threshold while the app itself speaks (barge-in). */
    var extraMarginDb = 0f

    private var heardMs = 0
    private var aboveRun = 0
    private var silenceRun = 0
    private var loudRun = 0
    private var runMin = 0f
    private var runMax = Levels.FLOOR_DB

    fun threshold(): Float = maxOf(floorDb + cfg.marginDb, cfg.minAbsDb) + extraMarginDb

    fun reset() {
        speaking = false; aboveRun = 0; silenceRun = 0; loudRun = 0; voicedMs = 0; lengthMs = 0
    }

    fun feed(db: Float): Signal {
        heardMs += cfg.frameMs
        val calibrating = heardMs <= cfg.calibrateMs
        val loud = !calibrating && db > threshold()
        if (!speaking) {
            // Slow rise, fast fall; at first it follows fast.
            floorDb = when {
                calibrating -> floorDb + (db - floorDb) * 0.3f
                db < floorDb -> floorDb + (db - floorDb) * 0.2f
                else -> floorDb + (db - floorDb) * 0.005f
            }.coerceIn(Levels.FLOOR_DB, -20f)
            if (!loud) { aboveRun = 0; return Signal.None }
            aboveRun += cfg.frameMs
            if (aboveRun < cfg.startMs) return Signal.None
            speaking = true
            voicedMs = aboveRun; lengthMs = aboveRun; peakDb = db; silenceRun = 0; newRun(aboveRun)
            return Signal.Started
        }
        lengthMs += cfg.frameMs
        if (db > peakDb) peakDb = db
        if (loud) {
            voicedMs += cfg.frameMs
            silenceRun = 0
            loudRun += cfg.frameMs
            if (db < runMin) runMin = db
            if (db > runMax) runMax = db
            // A voice goes up and down: only a flat run is a noise; otherwise what he says goes on.
            if (loudRun > cfg.noiseRunMs && runMax - runMin > cfg.flatDb) newRun(0)
            else if (loudRun > cfg.noiseRunMs) {
                // Flat and loud for too long: a noise. The floor takes it in.
                floorDb = (db - cfg.marginDb / 2).coerceIn(Levels.FLOOR_DB, -20f)
                finish()
                return Signal.Discarded
            }
        } else {
            silenceRun += cfg.frameMs
            if (silenceRun >= cfg.dipMs) newRun(0)
        }
        if (lengthMs >= cfg.maxUtteranceMs) { tailMs = silenceRun; finish(); return Signal.Cut }
        if (silenceRun >= cfg.silenceMs) {
            val ok = voicedMs >= cfg.minSpeechMs
            tailMs = silenceRun
            finish()
            return if (ok) Signal.Ended else Signal.Discarded
        }
        return Signal.None
    }

    private fun newRun(ms: Int) { loudRun = ms; runMin = 0f; runMax = Levels.FLOOR_DB }

    private fun finish() { speaking = false; aboveRun = 0; silenceRun = 0; loudRun = 0 }
}

/** A capture that delivers digital silence for [deadMs] is dead (the system gave the microphone to something else). */
class MicWatch(private val frameMs: Int = 20, private val deadMs: Int = 3000) {
    private var zeroMs = 0

    /** True once, when the capture has been all zeros for [deadMs]. */
    fun feed(allZero: Boolean): Boolean {
        if (!allZero) { zeroMs = 0; return false }
        zeroMs += frameMs
        return zeroMs == (deadMs / frameMs) * frameMs
    }

    fun reset() { zeroMs = 0 }
}
