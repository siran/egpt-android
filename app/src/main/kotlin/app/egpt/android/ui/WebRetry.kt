package app.egpt.android.ui

/** When the page loads again by itself: a node restarting answers 502/503/504 from its front door, and is back soon. */
object WebRetry {
    /** The node (or what is in front of it) is not reachable now; any other error is real and waits for the user. */
    fun retryable(httpCode: Int) = httpCode == 502 || httpCode == 503 || httpCode == 504

    /** Wait before automatic attempt [attempt] (0, 1, 2...): 3, 6, 12, 24, then 30 seconds. */
    fun delayMs(attempt: Int): Long = (3000L shl attempt.coerceIn(0, 4)).coerceAtMost(30_000L)
}
