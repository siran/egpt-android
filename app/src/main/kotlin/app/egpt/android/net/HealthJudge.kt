package app.egpt.android.net

/**
 * Decides from the event stream's outcomes when a node counts as not answering, and when it is back. No clock, no
 * Android: the caller passes the time and what it knows of the phone. [downSince] is what was already said (0: nothing).
 */
class HealthJudge(downSince: Long = 0L) {
    sealed class Verdict {
        data class Down(val since: Long) : Verdict()
        data class Back(val since: Long, val awayMs: Long) : Verdict()
    }

    var downSince: Long = downSince
        private set
    private var failingSince = 0L
    private var lastFail = 0L

    /** The stream is open: the node answers. Back, if its absence was said. */
    fun onOpen(now: Long): Verdict? {
        forgetRun()
        if (downSince == 0L) return null
        val v = Verdict.Back(downSince, (now - downSince).coerceAtLeast(0L))
        downSince = 0L
        return v
    }

    /** The phone's own network changed: what failed before proves nothing about now. */
    fun onNetworkChange() = forgetRun()

    /**
     * The node did not answer. Without a [networkUp] network, or while [dozing], that says nothing about the node.
     * Failures count only as one unbroken run: a silence longer than [MAX_GAP_MS] means the app was frozen, not retrying.
     */
    fun onFailure(now: Long, networkUp: Boolean, dozing: Boolean): Verdict? {
        if (!networkUp || dozing) { forgetRun(); return null }
        if (failingSince == 0L || now - lastFail > MAX_GAP_MS) failingSince = now
        lastFail = now
        if (downSince != 0L || now - failingSince < DOWN_AFTER_MS) return null
        downSince = failingSince
        return Verdict.Down(downSince)
    }

    private fun forgetRun() { failingSince = 0L; lastFail = 0L }

    companion object {
        /** Failing this long, network up: an upgrade restart takes under a minute, and the backoff peaks at 60 s. */
        const val DOWN_AFTER_MS = 5 * 60_000L
        /** Longest pause between two failures of one run: the 60 s backoff plus a 15 s connect timeout, with room. */
        const val MAX_GAP_MS = 3 * 60_000L

        /** A node's {health} event for a network. [prev] is what was stored (the down time said, or 0). */
        fun limb(prev: Long, state: String, since: Long, at: Long): Verdict? = when {
            state == "down" && since > 0L && since != prev -> Verdict.Down(since)
            state == "ok" && prev > 0L -> Verdict.Back(prev, (at - prev).coerceAtLeast(0L))
            else -> null
        }

        /** "12 min", "1 h 05 min": how long a node was away. */
        fun duration(ms: Long): String {
            val m = (ms.coerceAtLeast(0L) + 30_000L) / 60_000L
            return if (m < 60L) "$m min" else "${m / 60L} h ${(m % 60L).toString().padStart(2, '0')} min"
        }

        /** What to store after that event. */
        fun limbStored(prev: Long, state: String, since: Long): Long = when {
            state == "down" && since > 0L -> since
            state == "ok" -> 0L
            else -> prev
        }
    }
}
