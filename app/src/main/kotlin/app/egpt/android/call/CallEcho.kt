package app.egpt.android.call

import java.text.Normalizer
import java.util.Locale

/** When the microphone may be open while the app is talking. */
object MicRule {
    /**
     * Never while a sound of the app goes out ([sounding]), unless he may cut in ([bargeIn] and a headset). An answer that only
     * waits its turn ([waiting]) closes it too, but not while he is speaking ([hearing]): the answer waits for him, his words are kept.
     * A muted or paused call is always closed.
     */
    fun open(muted: Boolean, paused: Boolean, sounding: Boolean, waiting: Boolean, hearing: Boolean, bargeIn: Boolean) =
        !muted && !paused && (bargeIn || (!sounding && (!waiting || hearing)))

    /** Cutting in works only when the answer does not come out of a loudspeaker the microphone hears. */
    fun bargeInAllowed(setting: Boolean, headsetOut: Boolean) = setting && headsetOut
}

/** How long after "done" the engine's sound may still be coming out. */
object SpeechTail {
    const val MARGIN_MS = 400L
    /** A fair guess of the time one character takes when the engine gives no audio sizes (about 18 characters a second, on the fast side). */
    const val GUESS_MS_PER_CHAR = 56L

    /**
     * The moment the sound is over: the later of "done" (+ margin) and the first sound + the audio's length (+ margin). [audioMs] is
     * 0 when the engine told no sizes: then the text's length gives the guess.
     */
    fun endsAt(startAt: Long, doneAt: Long, audioMs: Long, textLen: Int): Long {
        val length = if (audioMs > 0) audioMs else textLen * GUESS_MS_PER_CHAR
        return maxOf(doneAt + MARGIN_MS, startAt + length + MARGIN_MS)
    }

    /** Milliseconds of the PCM bytes the engine produced. */
    fun audioMs(bytes: Long, sampleRate: Int, channels: Int, bytesPerSample: Int): Long =
        if (sampleRate <= 0 || channels <= 0 || bytesPerSample <= 0) 0 else bytes * 1000 / (sampleRate.toLong() * channels * bytesPerSample)
}

/** Is what the microphone heard mostly what the app just read aloud? */
object EchoGuard {
    fun words(s: String): List<String> =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
            .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    private fun grams(w: List<String>, n: Int): List<List<String>> = if (w.size < n) emptyList() else (0..w.size - n).map { w.subList(it, it + n) }

    /**
     * True when at least [share] of the word sequences of [heard] (triples; pairs when it is short) are found in what was read
     * ([spoken], the last answers). Fewer than 4 words cannot be judged and are never an echo.
     */
    fun isEcho(heard: String, spoken: List<String>, share: Double = 0.6): Boolean {
        val h = words(heard)
        if (h.size < 4) return false
        val n = if (h.size >= 6) 3 else 2
        val read = HashSet<List<String>>()
        for (t in spoken) read.addAll(grams(words(t), n))
        val g = grams(h, n)
        if (g.isEmpty() || read.isEmpty()) return false
        return g.count { it in read } >= g.size * share
    }
}
