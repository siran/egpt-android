package app.egpt.android.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallLogicTest {
    @Test fun theFirstThingThatAppliesIsShown() {
        assertEquals(Phase.Listening, CallPhase.of(false, false, false, false, 0, 0))
        assertEquals(Phase.Hearing, CallPhase.of(false, false, false, true, 1, 1))
        assertEquals(Phase.Sending, CallPhase.of(false, false, false, false, 1, 1))
        assertEquals(Phase.Thinking, CallPhase.of(false, false, false, false, 0, 1))
        assertEquals(Phase.Speaking, CallPhase.of(false, false, true, true, 1, 1))
        assertEquals(Phase.Paused, CallPhase.of(false, true, true, true, 1, 1))
        assertEquals(Phase.Ended, CallPhase.of(true, true, true, true, 1, 1))
    }

    @Test fun aSlowBeingGetsAToneThenWordsThenAGiveUp() {
        fun act(waited: Long, toned: Boolean = false, says: Int = 0, last: Long = 0, gave: Boolean = false) = StillWorking.next(waited, toned, says, last, gave)
        assertEquals(StillWorking.Act.None, act(7_000))
        assertEquals(StillWorking.Act.Tone, act(8_000))
        assertEquals(StillWorking.Act.None, act(20_000, toned = true))
        assertEquals(StillWorking.Act.Say, act(25_000, toned = true))
        assertEquals(StillWorking.Act.None, act(60_000, toned = true, says = 1, last = 25_000))
        assertEquals(StillWorking.Act.Say, act(85_000, toned = true, says = 1, last = 25_000))
        assertEquals(StillWorking.Act.None, act(400_000, toned = true, says = StillWorking.SAYS_MAX, last = 340_000))
        assertEquals(StillWorking.Act.GiveUp, act(StillWorking.GIVE_UP_MS, toned = true, says = StillWorking.SAYS_MAX, last = 340_000))
        assertEquals(StillWorking.Act.None, act(StillWorking.GIVE_UP_MS + 60_000, toned = true, says = 2, last = 100_000, gave = true))
    }

    @Test fun theTimingsLineGivesEachStageAfterTheEndOfSpeech() {
        val t = CallTimings()
        t.endOfSpeech = 10_000; t.detected = 11_200; t.sent = 12_000; t.transcribed = 14_500; t.firstWords = 17_000; t.speechStart = 17_300
        t.audioMs = 4200; t.bytes = 140_000
        assertEquals(
            "call turn (voice note, 4.2s of speech, 136 KB): end of speech 0, noticed 1.2, sent 2.0, transcribed 4.5, first words 7.0, speaking 7.3 (s)",
            t.line()
        )
    }

    @Test fun aStageNotReachedIsADash() {
        val t = CallTimings()
        t.endOfSpeech = 5_000; t.detected = 6_000; t.sent = 6_500
        assertEquals(true, t.line().endsWith("transcribed -, first words -, speaking - (s)"))
    }

    @Test fun theLogNamesOnlyTheKindOfDevice() {
        assertEquals("bluetooth sco", Route.name(Route.BLUETOOTH_SCO))
        assertEquals("none", Route.name(null))
        assertEquals("type 99", Route.name(99))
        assertEquals("communication", Route.modeName(3))
    }

    @Test fun aHeadsetWinsThenTheSpeakerOrTheEarpiece() {
        assertEquals(Route.BLUETOOTH_SCO, Route.choose(listOf(Route.EARPIECE, Route.SPEAKER, Route.BLUETOOTH_SCO), true))
        assertEquals(Route.WIRED_HEADSET, Route.choose(listOf(Route.EARPIECE, Route.SPEAKER, Route.WIRED_HEADSET), false))
        assertEquals(Route.SPEAKER, Route.choose(listOf(Route.EARPIECE, Route.SPEAKER), true))
        assertEquals(Route.EARPIECE, Route.choose(listOf(Route.EARPIECE, Route.SPEAKER), false))
        assertEquals(Route.SPEAKER, Route.choose(listOf(Route.SPEAKER), false))
        assertNull(Route.choose(emptyList(), true))
    }
}
