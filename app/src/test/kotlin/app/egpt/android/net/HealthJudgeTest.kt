package app.egpt.android.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HealthJudgeTest {
    private val min = 60_000L
    private val t0 = 1_000_000L

    /** A failure every [stepMs] from [from] to [to], network up, as the backoff retries; the first verdict, if any. */
    private fun run(j: HealthJudge, from: Long, to: Long, stepMs: Long = min): HealthJudge.Verdict? {
        var first: HealthJudge.Verdict? = null
        var t = from
        while (t <= to) {
            val v = j.onFailure(t, networkUp = true, dozing = false)
            if (v != null && first == null) first = v
            t += stepMs
        }
        return first
    }

    @Test fun anUpgradeRestartIsNotAnAlarm() {
        val j = HealthJudge()
        assertNull(run(j, t0, t0 + min, 10_000L))
        assertNull(j.onOpen(t0 + min + 5_000L))
    }

    @Test fun failingForTheWholeWaitSaysDownOnceWithTheTimeItStarted() {
        val j = HealthJudge()
        assertNull(run(j, t0, t0 + HealthJudge.DOWN_AFTER_MS - min))
        assertEquals(HealthJudge.Verdict.Down(t0), j.onFailure(t0 + HealthJudge.DOWN_AFTER_MS, true, false))
        assertNull(run(j, t0 + HealthJudge.DOWN_AFTER_MS + min, t0 + 20 * min))
    }

    @Test fun backSaysHowLongAndOnlyOnce() {
        val j = HealthJudge()
        assertEquals(HealthJudge.Verdict.Down(t0), run(j, t0, t0 + 8 * min))
        assertEquals(HealthJudge.Verdict.Back(t0, 9 * min), j.onOpen(t0 + 9 * min))
        assertNull(j.onOpen(t0 + 10 * min))
    }

    @Test fun noNetworkOrDozeNeverCountsAndRestartsTheWait() {
        val j = HealthJudge()
        assertNull(run(j, t0, t0 + 4 * min))
        assertNull(j.onFailure(t0 + 5 * min, networkUp = false, dozing = false))
        assertNull(run(j, t0 + 6 * min, t0 + 10 * min))
        assertNull(j.onFailure(t0 + 10 * min + 1_000L, networkUp = true, dozing = true))
        assertNull(run(j, t0 + 12 * min, t0 + 16 * min))
        assertEquals(HealthJudge.Verdict.Down(t0 + 12 * min), j.onFailure(t0 + 17 * min, true, false))
    }

    @Test fun aNetworkChangeRestartsTheWait() {
        val j = HealthJudge()
        assertNull(run(j, t0, t0 + 4 * min))
        j.onNetworkChange()
        assertNull(run(j, t0 + 5 * min, t0 + 9 * min))
        assertEquals(HealthJudge.Verdict.Down(t0 + 5 * min), j.onFailure(t0 + 10 * min, true, false))
    }

    @Test fun aLongSilenceBetweenFailuresIsASleepingPhoneNotAnOutage() {
        val j = HealthJudge()
        j.onFailure(t0, true, false)
        // frozen for an hour: the next failure starts a new run
        assertNull(run(j, t0 + 60 * min, t0 + 64 * min))
        assertEquals(HealthJudge.Verdict.Down(t0 + 60 * min), j.onFailure(t0 + 65 * min, true, false))
    }

    @Test fun anAnswerInsideTheWaitForgetsTheRun() {
        val j = HealthJudge()
        assertNull(run(j, t0, t0 + 3 * min))
        assertNull(j.onOpen(t0 + 4 * min))
        assertNull(run(j, t0 + 5 * min, t0 + 9 * min))
    }

    @Test fun whatWasSaidSurvivesAProcessRestart() {
        val j = HealthJudge(downSince = t0)
        assertNull(run(j, t0 + 20 * min, t0 + 28 * min))
        assertEquals(t0, j.downSince)
        assertEquals(HealthJudge.Verdict.Back(t0, 30 * min), j.onOpen(t0 + 30 * min))
        assertEquals(0L, j.downSince)
    }

    // --- a network of the node, told by the node over the stream ---

    @Test fun limbDownIsSaidOnceAndAReplayIsNot() {
        assertEquals(HealthJudge.Verdict.Down(t0), HealthJudge.limb(0L, "down", t0, t0 + 5 * min))
        assertNull(HealthJudge.limb(t0, "down", t0, t0 + 6 * min))
    }

    @Test fun limbBackNeedsADownSaid() {
        assertEquals(HealthJudge.Verdict.Back(t0, 12 * min), HealthJudge.limb(t0, "ok", t0, t0 + 12 * min))
        assertNull(HealthJudge.limb(0L, "ok", t0, t0 + 12 * min))
    }

    @Test fun limbNewOutageAfterAnotherIsSaidAgain() {
        assertEquals(HealthJudge.Verdict.Down(t0 + 20 * min), HealthJudge.limb(t0, "down", t0 + 20 * min, t0 + 25 * min))
    }

    @Test fun durationReadsInMinutesThenHours() {
        assertEquals("0 min", HealthJudge.duration(10_000L))
        assertEquals("12 min", HealthJudge.duration(12 * min))
        assertEquals("1 h 05 min", HealthJudge.duration(65 * min))
        assertEquals("0 min", HealthJudge.duration(-5L))
    }

    @Test fun limbUnknownStateOrNoTimeIsIgnored() {
        assertNull(HealthJudge.limb(t0, "weird", t0, t0 + min))
        assertNull(HealthJudge.limb(0L, "down", 0L, t0))
        assertEquals(t0, HealthJudge.limbStored(t0, "weird", t0))
        assertEquals(t0, HealthJudge.limbStored(0L, "down", t0))
        assertEquals(0L, HealthJudge.limbStored(t0, "ok", t0))
        assertEquals(0L, HealthJudge.limbStored(0L, "down", 0L))
    }
}
