package app.egpt.android.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReachJudgeTest {
    @Test fun firstProbeOkIsUpWithoutRetry() {
        assertFalse(ReachJudge.retryNeeded(true))
        assertEquals(true, ReachJudge.verdict(null, true, null))
        assertEquals(true, ReachJudge.verdict(false, true, null))
    }

    @Test fun oneFailureDoesNotDeclareDown() {
        assertTrue(ReachJudge.retryNeeded(false))
        assertEquals(null, ReachJudge.verdict(null, false, null))
        assertEquals(true, ReachJudge.verdict(true, false, null))
        assertEquals(true, ReachJudge.verdict(null, false, true))
        assertEquals(true, ReachJudge.verdict(false, false, true))
    }

    @Test fun twoFailuresInARowDeclareDown() {
        assertEquals(false, ReachJudge.verdict(null, false, false))
        assertEquals(false, ReachJudge.verdict(true, false, false))
        assertEquals(false, ReachJudge.verdict(false, false, false))
    }

    @Test fun whileUnsettledTheBeliefStaysWhatItWas() {
        for (prev in listOf<Boolean?>(null, true, false)) assertEquals(prev, ReachJudge.verdict(prev, false, null))
    }

    @Test fun failuresOutOfSightProveNothing() {
        for (prev in listOf<Boolean?>(null, true, false)) assertEquals(prev, ReachJudge.verdict(prev, false, false, foreground = false))
        assertEquals(true, ReachJudge.verdict(false, true, null, foreground = false))
        assertEquals(true, ReachJudge.verdict(false, false, true, foreground = false))
    }

    @Test fun comingBackForgetsDownOnly() {
        assertEquals(null, ReachJudge.onReturn(false))
        assertEquals(true, ReachJudge.onReturn(true))
        assertEquals(null, ReachJudge.onReturn(null))
    }

    @Test fun retryIsSoonNotTwentySeconds() {
        assertTrue(ReachJudge.RETRY_DELAY_MS in 1000L..3000L)
    }
}
