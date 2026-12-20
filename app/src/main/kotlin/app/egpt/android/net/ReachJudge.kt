package app.egpt.android.net

/** Decides from probe results whether a node is up. One failed probe is not proof: a phone waking its network often fails the first. */
object ReachJudge {
    /** Pause between the failed probe and the one that settles it. */
    const val RETRY_DELAY_MS = 2000L

    fun retryNeeded(firstOk: Boolean) = !firstOk

    /**
     * [prev] is what was believed before. Null means undecided: either nothing probed yet, or the first probe
     * failed and the second has not run, and then the belief stays as it was.
     */
    fun verdict(prev: Boolean?, firstOk: Boolean, retryOk: Boolean?): Boolean? = when {
        firstOk -> true
        retryOk == null -> prev
        else -> retryOk
    }
}
