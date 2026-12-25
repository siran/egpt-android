package app.egpt.android.call

enum class FocusEvent { Gain, Loss, LossTransient, Tick }

/** Keep: nothing to do. Wait: look again soon. */
enum class FocusVerdict { Keep, Wait, Pause, AskAgain }

/** The moment an event is judged. [own]: our recognizer has an utterance, or the app is speaking; [ownEndedAt]: when that last ended (0 never). */
data class FocusScene(val now: Long, val own: Boolean, val ownEndedAt: Long, val phoneCall: Boolean, val otherPlaying: Boolean)

/**
 * A loss of audio focus that our own recognizer or speech engine may have caused does not pause the call: it waits, and the
 * focus is asked for again once they are done. A phone call pauses at once; another app playing pauses once it keeps playing;
 * a loss with nothing of ours under way pauses at once.
 */
class FocusJudge(private val graceMs: Long = GRACE_MS, private val playingMs: Long = PLAYING_MS) {
    private var waiting = false
    private var playingSince = -1L
    /** The loss judged last comes back by itself (a GAIN will follow). */
    var transient = false
        private set

    fun judge(e: FocusEvent, s: FocusScene): FocusVerdict {
        if (e == FocusEvent.Gain) { reset(); return FocusVerdict.Keep }
        if (e == FocusEvent.Tick) {
            if (!waiting) return FocusVerdict.Keep
        } else {
            // A permanent loss stays permanent, whatever follows it.
            transient = e == FocusEvent.LossTransient && (!waiting || transient)
        }
        val ours = s.own || (s.ownEndedAt > 0 && s.now - s.ownEndedAt < graceMs)
        if (s.phoneCall || (!ours && !waiting)) return pause()
        if (s.otherPlaying) {
            if (playingSince < 0) playingSince = s.now
            if (s.now - playingSince >= playingMs) return pause()
        } else playingSince = -1
        if (ours || s.otherPlaying) { waiting = true; return FocusVerdict.Wait }
        reset()
        return FocusVerdict.AskAgain
    }

    fun reset() { waiting = false; playingSince = -1 }

    private fun pause(): FocusVerdict { reset(); return FocusVerdict.Pause }

    companion object {
        /** How long after our own recognizer or speech a loss may still be theirs. */
        const val GRACE_MS = 1500L
        /** Sound of another app that lasts this long is not a beep. */
        const val PLAYING_MS = 1500L
    }
}
