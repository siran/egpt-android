package app.egpt.android.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointerTest {
    private val quiet = -70f
    private val voice = -30f

    /** [ms] of frames at [db], each frame's signal. */
    private fun run(ep: Endpointer, db: Float, ms: Int): List<Signal> = List(ms / 20) { ep.feed(db) }

    private fun settled(cfg: EndpointConfig = EndpointConfig()) = Endpointer(cfg).also { run(it, quiet, 500) }

    @Test fun silenceNeverStartsAnything() {
        val ep = Endpointer()
        assertTrue(run(ep, quiet, 5000).all { it == Signal.None })
        assertFalse(ep.speaking)
    }

    @Test fun speechThenSilenceEndsAfterTheSilenceSetting() {
        val ep = settled()
        val talk = run(ep, voice, 1000)
        assertEquals(1, talk.count { it == Signal.Started })
        val after = run(ep, quiet, 1500)
        // 1200 ms of 20 ms frames: the 60th frame ends it, not before.
        assertEquals(59, after.indexOf(Signal.Ended))
        assertEquals(1, after.count { it == Signal.Ended })
        assertTrue(ep.voicedMs >= 400)
        assertEquals(1200, ep.tailMs)
    }

    @Test fun theSilenceIsASetting() {
        val ep = settled(EndpointConfig(silenceMs = 2000))
        run(ep, voice, 1000)
        assertEquals(99, run(ep, quiet, 2400).indexOf(Signal.Ended))
    }

    @Test fun aClickIsNotSpeech() {
        val ep = settled()
        val s = run(ep, voice, 40) + run(ep, quiet, 2000)
        assertTrue(s.all { it == Signal.None })
    }

    @Test fun aShortBurstIsDiscardedNotSent() {
        val ep = settled()
        val s = run(ep, voice, 100) + run(ep, quiet, 2000)
        assertEquals(1, s.count { it == Signal.Started })
        assertEquals(1, s.count { it == Signal.Discarded })
        assertEquals(0, s.count { it == Signal.Ended })
    }

    @Test fun aPauseInsideASentenceDoesNotEndIt() {
        val ep = settled()
        val s = run(ep, voice, 1000) + run(ep, quiet, 800) + run(ep, voice, 500) + run(ep, quiet, 1500)
        assertEquals(1, s.count { it == Signal.Started })
        assertEquals(1, s.count { it == Signal.Ended })
    }

    @Test fun aLongerPauseEndsItAndTheNextStartsAnother() {
        val ep = settled()
        val s = run(ep, voice, 1000) + run(ep, quiet, 1300) + run(ep, voice, 600) + run(ep, quiet, 1500)
        assertEquals(2, s.count { it == Signal.Started })
        assertEquals(2, s.count { it == Signal.Ended })
    }

    @Test fun aSteadyNoiseStopsBeingTakenForVoice() {
        val ep = settled()
        val first = run(ep, -40f, 15_000)
        assertEquals(1, first.count { it == Signal.Started })
        assertEquals(1, first.count { it == Signal.Discarded })
        // The fan is the floor now: it does not start anything again.
        assertTrue(run(ep, -40f, 5000).all { it == Signal.None })
        // And a voice over it still does.
        assertEquals(1, run(ep, -15f, 1000).count { it == Signal.Started })
    }

    @Test fun aLongSentenceWithNoPauseIsKept() {
        val ep = Endpointer()
        run(ep, -65f, 1000)
        val s = ArrayList<Signal>()
        // 25 s that go up and down but never fall silent.
        for (i in 0 until 25_000 / 20) s += ep.feed(if (i / 10 % 2 == 0) -18f else -36f)
        assertEquals(1, s.count { it == Signal.Started })
        assertTrue(s.none { it == Signal.Discarded || it == Signal.Ended })
        assertEquals(1, run(ep, -65f, 1500).count { it == Signal.Ended })
    }

    @Test fun veryQuietSoundsAreNotSpeechWhateverTheFloor() {
        val ep = Endpointer()
        run(ep, -90f, 500)
        assertTrue(run(ep, -58f, 3000).all { it == Signal.None })
    }

    @Test fun aVeryLongUtteranceIsCutAndTheRestStartsAgain() {
        val ep = settled()
        val s = ArrayList<Signal>()
        repeat(15) { s += run(ep, voice, 4000); s += run(ep, quiet, 300) }
        assertEquals(1, s.count { it == Signal.Cut })
        assertTrue(s.count { it == Signal.Started } >= 2)
    }

    @Test fun nothingStartsWhileCalibrating() {
        val ep = Endpointer()
        assertTrue(run(ep, voice, 200).all { it == Signal.None })
    }

    @Test fun whileTheAppSpeaksAVoiceMustBeLouder() {
        val ep = settled()
        ep.extraMarginDb = 8f
        // -30 dB is 40 dB over the floor: still speech; -45 dB (15 over) is not.
        assertTrue(run(ep, -45f, 1000).all { it == Signal.None })
        assertEquals(1, run(ep, voice, 500).count { it == Signal.Started })
    }

    @Test fun levelsOfSamples() {
        val loud = ShortArray(320) { if (it % 2 == 0) 32767 else -32768 }
        assertEquals(0f, Levels.db(loud), 0.1f)
        val half = ShortArray(320) { if (it % 2 == 0) 16384 else -16384 }
        assertEquals(-6f, Levels.db(half), 0.1f)
        assertEquals(Levels.FLOOR_DB, Levels.db(ShortArray(320)), 0f)
        assertTrue(Levels.allZero(ShortArray(320)))
        assertFalse(Levels.allZero(ShortArray(320).also { it[7] = 1 }))
    }

    @Test fun aDeadCaptureIsNoticedOnceAfterThreeSeconds() {
        val w = MicWatch(20, 3000)
        val hits = List(300) { w.feed(true) }
        assertEquals(1, hits.count { it })
        assertEquals(149, hits.indexOf(true))
        assertFalse(w.feed(false))
        assertFalse(List(100) { w.feed(true) }.any { it })
    }
}
