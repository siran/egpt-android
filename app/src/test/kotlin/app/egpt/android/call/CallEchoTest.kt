package app.egpt.android.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallEchoTest {
    @Test fun theMicrophoneStaysClosedWhileTheAppTalksUnlessHeMayCutIn() {
        fun open(muted: Boolean = false, paused: Boolean = false, sounding: Boolean = false, waiting: Boolean = false, hearing: Boolean = false, bargeIn: Boolean = false) =
            MicRule.open(muted, paused, sounding, waiting, hearing, bargeIn)
        assertTrue(open())
        assertFalse(open(sounding = true, waiting = true))
        assertFalse(open(sounding = true, waiting = true, hearing = true))   // what it hears is itself
        assertFalse(open(waiting = true))
        assertTrue(open(waiting = true, hearing = true))   // the answer came while he speaks: his words are not cut
        assertTrue(open(sounding = true, waiting = true, bargeIn = true))
        assertFalse(open(muted = true, bargeIn = true))
        assertFalse(open(paused = true))
    }

    @Test fun cuttingInNeedsAHeadset() {
        assertFalse(MicRule.bargeInAllowed(setting = true, headsetOut = false))
        assertTrue(MicRule.bargeInAllowed(setting = true, headsetOut = true))
        assertFalse(MicRule.bargeInAllowed(setting = false, headsetOut = true))
    }

    @Test fun theSoundEndsAtTheLaterOfDoneAndTheAudiosLength() {
        // done came at once (1 s after the start) but the audio is 20 s long
        assertEquals(0L + 20_000 + SpeechTail.MARGIN_MS, SpeechTail.endsAt(startAt = 0, doneAt = 1_000, audioMs = 20_000, textLen = 10))
        // done came when it should: only the margin
        assertEquals(20_000 + SpeechTail.MARGIN_MS, SpeechTail.endsAt(startAt = 0, doneAt = 20_000, audioMs = 19_000, textLen = 10))
    }

    @Test fun withoutAudioSizesTheTextLengthGivesAGuess() {
        assertEquals(100 * SpeechTail.GUESS_MS_PER_CHAR + SpeechTail.MARGIN_MS, SpeechTail.endsAt(0, 500, 0, 100))
    }

    @Test fun audioLengthFromBytes() {
        assertEquals(1000L, SpeechTail.audioMs(32_000, 16_000, 1, 2))
        assertEquals(500L, SpeechTail.audioMs(44_100, 22_050, 2, 2))
        assertEquals(0L, SpeechTail.audioMs(1000, 0, 1, 2))
    }

    private val read = listOf("Claro, te lo explico. El servidor guardó el archivo en la carpeta de notas y luego envió la confirmación.")

    @Test fun whatTheAppReadIsAnEchoEvenWithAnotherCaseAndAccents() {
        assertTrue(EchoGuard.isEcho("claro te lo explico el servidor guardo el archivo en la carpeta de notas", read))
        assertTrue(EchoGuard.isEcho("EL SERVIDOR GUARDÓ EL ARCHIVO EN LA CARPETA", read))
    }

    @Test fun whatHeSaysIsNotAnEcho() {
        assertFalse(EchoGuard.isEcho("quiero que me muestres la carpeta de fotos del viaje", read))
        assertFalse(EchoGuard.isEcho("hola", read))
        assertFalse(EchoGuard.isEcho("sí el archivo", read))
        assertFalse(EchoGuard.isEcho("el servidor guardó el archivo", emptyList()))
    }

    @Test fun aSentenceThatQuotesAPartIsStillHis() {
        assertFalse(EchoGuard.isEcho("cuando dices que guardó el archivo en la carpeta, ¿dónde queda exactamente esa carpeta en mi teléfono?", read))
    }
}
