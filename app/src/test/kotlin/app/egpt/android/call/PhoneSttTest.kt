package app.egpt.android.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSttTest {
    private fun fin(text: String, conf: Float? = 0.9f, lang: String = "es", switchFailed: Boolean = false, fed: Long = 3000) = SttFinal(text, conf, lang, switchFailed, fed)

    private fun ended(t: PhoneTurn, now: Long = 10_000, speech: Long = 2500, fed: Long = 3000) = t.audioEnded(now, speech, fed)

    @Test fun aGoodFinalAfterTheEndIsSent() {
        val t = PhoneTurn()
        assertNull(ended(t))
        assertEquals(PhoneDecision.Send("hola, qué tal", "es"), t.gotFinal(fin("  hola,   qué tal ")))
    }

    @Test fun aFinalBeforeTheEndWaitsForIt() {
        val t = PhoneTurn()
        assertNull(t.gotFinal(fin("buenos días a todos")))
        assertEquals(PhoneDecision.Send("buenos días a todos", "es"), ended(t))
    }

    @Test fun exactlyOneDecisionIsEverGiven() {
        val t = PhoneTurn()
        ended(t)
        assertTrue(t.gotFinal(fin("hola a todos los presentes")) is PhoneDecision.Send)
        assertNull(t.gotFinal(fin("otra cosa distinta aquí")))
        assertNull(t.failed("late error"))
        assertNull(t.tick(100_000))
        assertTrue(t.isDecided)
    }

    @Test fun noFinalInThreeSecondsFallsBack() {
        val t = PhoneTurn()
        ended(t, now = 10_000)
        assertNull(t.tick(12_999))
        assertEquals(13_000L, t.deadlineAt())
        assertTrue(t.tick(13_000) is PhoneDecision.Fallback)
        assertNull(t.gotFinal(fin("llega tarde pero llega")))
    }

    @Test fun theClockStartsOnlyWhenTheAudioEnded() {
        val t = PhoneTurn()
        assertNull(t.tick(1_000_000))
        assertEquals(Long.MAX_VALUE, t.deadlineAt())
    }

    @Test fun anErrorFallsBackAtOnceAfterTheEndAndWaitsBeforeIt() {
        val a = PhoneTurn()
        ended(a)
        assertEquals("recognizer busy", (a.failed("recognizer busy") as PhoneDecision.Fallback).reason)
        val b = PhoneTurn()
        assertNull(b.failed("recognizer busy"))
        assertTrue(ended(b) is PhoneDecision.Fallback)
    }

    @Test fun emptyOrWordlessIsAFallback() {
        for (x in listOf("", "   ", "...", "¿?")) {
            val t = PhoneTurn(); ended(t)
            assertEquals("empty result", (t.gotFinal(fin(x)) as PhoneDecision.Fallback).reason)
        }
    }

    @Test fun veryLowConfidenceIsAFallbackButUnknownIsNot() {
        val a = PhoneTurn(); ended(a)
        assertTrue(a.gotFinal(fin("esto lo entendí mal", conf = 0.2f)) is PhoneDecision.Fallback)
        val b = PhoneTurn(); ended(b)
        assertTrue(b.gotFinal(fin("esto lo entendí bien", conf = null)) is PhoneDecision.Send)
    }

    @Test fun aRecognizerThatStoppedEarlyIsNotTrusted() {
        val t = PhoneTurn()
        t.gotFinal(fin("solo la primera parte", fed = 1500))
        assertTrue(ended(t, fed = 4000) is PhoneDecision.Fallback)
        val ok = PhoneTurn()
        ok.gotFinal(fin("todo lo que dije fue esto", fed = 3600))
        assertTrue(ended(ok, fed = 4000) is PhoneDecision.Send)
    }

    @Test fun aLongUtteranceWithAWordOrTwoIsCutOff() {
        val t = PhoneTurn(); ended(t, speech = 8000)
        assertTrue(t.gotFinal(fin("sí")) is PhoneDecision.Fallback)
    }

    @Test fun onlySpanishOrEnglishIsEverAccepted() {
        val t = PhoneTurn(); ended(t)
        assertTrue(t.gotFinal(fin("γεια σου κόσμε", lang = "el")) is PhoneDecision.Fallback)
    }

    @Test fun aShortUtteranceBackInAnotherLanguageIsNotTrusted() {
        val a = PhoneTurn(primary = "es"); ended(a, speech = 900)
        assertTrue(a.gotFinal(fin("hello", lang = "en")) is PhoneDecision.Fallback)
        val b = PhoneTurn(primary = "es"); ended(b, speech = 5000)
        assertTrue(b.gotFinal(fin("this is a longer sentence in english", lang = "en")) is PhoneDecision.Send)
    }

    @Test fun aFailedSwitchIsAFallback() {
        val t = PhoneTurn(); ended(t)
        assertTrue(t.gotFinal(fin("texto en el idioma equivocado", switchFailed = true)) is PhoneDecision.Fallback)
    }

    @Test fun threeFailuresInARowTurnItOffOnceAndASuccessResets() {
        val s = PhoneStreak()
        assertFalse(s.record(false)); assertFalse(s.record(false))
        assertFalse(s.record(true))
        assertFalse(s.record(false)); assertFalse(s.record(false))
        assertTrue(s.record(false))
        assertTrue(s.off)
        assertFalse(s.record(false))
    }

    @Test fun segmentsJoinAndTheSmallestKnownConfidenceCounts() {
        assertEquals("hola qué tal", SttJudge.join(listOf("hola", " qué ", "tal")))
        assertEquals(0.4f, SttJudge.confidence(listOf(0.9f, -1f, 0.4f, null))!!, 0.0001f)
        assertNull(SttJudge.confidence(listOf(-1f, 0f, null)))
    }

    @Test fun theStateShownFollowsWhatThePhoneHas() {
        fun st(s: SttSupport?, pref: SttLang = SttLang.Es, down: Boolean = false, sdk: Int = 35, rec: Boolean = true, failed: Boolean = false) =
            SttLangs.status(sdk, rec, s, failed, pref, down)
        assertEquals(SttReason.OldAndroid, st(null, sdk = 32).reason)
        assertEquals(SttReason.NoRecognizer, st(null, rec = false).reason)
        assertEquals(SttState.NotSupported, st(null, failed = true).state)
        assertEquals(SttState.Checking, st(null).state)
        val have = SttSupport(listOf("es-ES"), listOf("en-US"), emptyList())
        assertEquals(SttState.Available, st(have).state)
        assertEquals(SttState.Missing, st(have, SttLang.Auto).state)
        assertEquals(listOf("en"), st(have, SttLang.Auto).missing)
        assertEquals(SttState.Downloading, st(have, SttLang.Auto, down = true).state)
        assertEquals(SttState.Downloading, st(SttSupport(listOf("es-ES"), emptyList(), listOf("en-US")), SttLang.Auto).state)
        val none = st(SttSupport(listOf("es-ES"), emptyList(), emptyList()), SttLang.En)
        assertEquals(SttState.NotSupported, none.state)
        assertEquals(SttReason.LanguageNotOffered, none.reason)
    }

    @Test fun theLanguageAskedForFollowsTheSettingAndTheLastOne() {
        val s = SttSupport(listOf("es-US"), listOf("en-GB"), emptyList())
        assertEquals(SttPlan("es-US", emptyList(), false), SttPlanner.plan(SttLang.Es, "en", s))
        assertEquals(SttPlan("en-GB", emptyList(), false), SttPlanner.plan(SttLang.En, "es", s))
        assertEquals(SttPlan("en-GB", listOf("es-US", "en-GB"), true), SttPlanner.plan(SttLang.Auto, "en", s))
        assertEquals("es-US", SttPlanner.plan(SttLang.Auto, "fr", s).primary)
        assertEquals("es", SttPlanner.plan(SttLang.Es, "es", null).primary)
    }

    @Test fun theCallLogKeepsTheLastSixtyLinesEachOneLine() {
        var l = emptyList<String>()
        for (i in 1..65) l = TurnLogLogic.append(l, "line $i")
        assertEquals(60, l.size)
        assertEquals("line 6", l.first())
        assertEquals("line 65", l.last())
        assertEquals("a b", TurnLogLogic.append(emptyList(), "a\nb").single())
        assertEquals(200, TurnLogLogic.append(emptyList(), "x".repeat(500)).single().length)
    }

    @Test fun thePhoneTurnLineSaysTheWayAndOmitsAnEmptySize() {
        val t = CallTimings()
        t.endOfSpeech = 1000; t.detected = 1100; t.sent = 1300; t.transcribed = 1200; t.audioMs = 2000; t.how = "on the phone, es"
        assertEquals("call turn (on the phone, es, 2.0s of speech): end of speech 0, noticed 0.1, sent 0.3, transcribed 0.2, first words -, speaking - (s)", t.line())
    }
}
