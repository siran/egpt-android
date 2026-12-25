package app.egpt.android.call

import app.egpt.android.call.FocusEvent.Gain
import app.egpt.android.call.FocusEvent.Loss
import app.egpt.android.call.FocusEvent.LossTransient
import app.egpt.android.call.FocusEvent.Tick
import app.egpt.android.call.FocusVerdict.AskAgain
import app.egpt.android.call.FocusVerdict.Keep
import app.egpt.android.call.FocusVerdict.Pause
import app.egpt.android.call.FocusVerdict.Wait
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusJudgeTest {
    private fun at(now: Long, own: Boolean = false, endedAt: Long = 0, call: Boolean = false, playing: Boolean = false) =
        FocusScene(now, own, endedAt, call, playing)

    @Test fun aLossWithNothingOfOursPausesAtOnce() {
        val j = FocusJudge()
        assertEquals(Pause, j.judge(Loss, at(10_000)))
        assertFalse(j.transient)
        assertEquals(Pause, j.judge(LossTransient, at(20_000)))
        assertTrue(j.transient)
    }

    @Test fun aLossDuringOurOwnWorkWaitsThenAsksAgain() {
        for (e in listOf(Loss, LossTransient)) {
            val j = FocusJudge()
            assertEquals(Wait, j.judge(e, at(10_000, own = true)))
            assertEquals(Wait, j.judge(Tick, at(40_000, own = true)))
            assertEquals(Wait, j.judge(Tick, at(41_000, endedAt = 40_500)))
            assertEquals(AskAgain, j.judge(Tick, at(42_100, endedAt = 40_500)))
            assertEquals(Keep, j.judge(Tick, at(43_000, endedAt = 40_500)))
        }
    }

    @Test fun theGraceAfterOurOwnWorkCounts() {
        assertEquals(Wait, FocusJudge().judge(Loss, at(10_000, endedAt = 9_000)))
        assertEquals(Pause, FocusJudge().judge(Loss, at(10_000, endedAt = 8_000)))
    }

    @Test fun theFocusComingBackEndsTheWait() {
        val j = FocusJudge()
        assertEquals(Wait, j.judge(LossTransient, at(10_000, own = true)))
        assertEquals(Keep, j.judge(Gain, at(10_500, own = true)))
        assertEquals(Keep, j.judge(Tick, at(20_000)))
    }

    @Test fun aPhoneCallPausesEvenDuringOurOwnWork() {
        assertEquals(Pause, FocusJudge().judge(Loss, at(10_000, own = true, call = true)))
        val j = FocusJudge()
        assertEquals(Wait, j.judge(LossTransient, at(10_000, own = true)))
        assertEquals(Pause, j.judge(Tick, at(10_500, own = true, call = true)))
        assertTrue(j.transient)
    }

    @Test fun anotherAppThatKeepsPlayingPauses() {
        val j = FocusJudge()
        assertEquals(Wait, j.judge(Loss, at(10_000, own = true, playing = true)))
        assertEquals(Wait, j.judge(Tick, at(11_000, own = true, playing = true)))
        assertEquals(Pause, j.judge(Tick, at(11_500, own = true, playing = true)))
    }

    @Test fun aShortSoundDoesNotPause() {
        val j = FocusJudge()
        assertEquals(Wait, j.judge(LossTransient, at(10_000, own = true, playing = true)))
        assertEquals(Wait, j.judge(Tick, at(10_500, own = true)))
        assertEquals(Wait, j.judge(Tick, at(12_000, own = true, playing = true)))
        assertEquals(AskAgain, j.judge(Tick, at(15_000, endedAt = 13_000)))
    }

    @Test fun playingAfterOurWorkIsStillTimed() {
        val j = FocusJudge()
        assertEquals(Wait, j.judge(Loss, at(10_000, own = true)))
        assertEquals(Wait, j.judge(Tick, at(20_000, endedAt = 18_000, playing = true)))
        assertEquals(Pause, j.judge(Tick, at(21_500, endedAt = 18_000, playing = true)))
    }

    @Test fun aPermanentLossStaysPermanent() {
        val j = FocusJudge()
        j.judge(Loss, at(10_000, own = true))
        j.judge(LossTransient, at(10_100, own = true))
        assertFalse(j.transient)
    }
}
