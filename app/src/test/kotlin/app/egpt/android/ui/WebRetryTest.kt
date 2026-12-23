package app.egpt.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebRetryTest {
    @Test fun onlyAGatewayThatCannotReachTheNodeIsRetried() {
        for (c in listOf(502, 503, 504)) assertTrue(WebRetry.retryable(c))
        for (c in listOf(400, 401, 403, 404, 500, 501, 200)) assertFalse(WebRetry.retryable(c))
    }

    @Test fun theWaitGrowsAndStopsAtThirtySeconds() {
        assertEquals(listOf(3000L, 6000L, 12000L, 24000L, 30000L, 30000L), (0..5).map { WebRetry.delayMs(it) })
        assertEquals(3000L, WebRetry.delayMs(-1))
        assertEquals(30000L, WebRetry.delayMs(1000))
    }
}
