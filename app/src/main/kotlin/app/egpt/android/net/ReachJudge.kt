package app.egpt.android.net

/** Decides from probe results whether a node is up. One failed probe is not proof: a phone waking its network often fails the first. */
object ReachJudge {
    /** Pause between the failed probe and the one that settles it. */
    const val RETRY_DELAY_MS = 2000L

    fun retryNeeded(firstOk: Boolean) = !firstOk

    /**
     * [prev] is what was believed before. Null means undecided: either nothing probed yet, or the first probe
     * failed and the second has not run, and then the belief stays as it was. A failure while the app was not
     * [foreground] proves nothing either: with power saving on, Android cuts the network of an app out of sight.
     */
    fun verdict(prev: Boolean?, firstOk: Boolean, retryOk: Boolean?, foreground: Boolean = true): Boolean? = when {
        firstOk || retryOk == true -> true
        retryOk == null || !foreground -> prev
        else -> false
    }

    /** What is still believed when the app comes back to the front: a node marked down is undecided again. */
    fun onReturn(up: Boolean?): Boolean? = if (up == false) null else up
}
