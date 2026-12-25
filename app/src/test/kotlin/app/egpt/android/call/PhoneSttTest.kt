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

    private fun no(reason: String) = PhoneDecision.Fallback(reason)
    private fun yes(text: String, lang: String) = PhoneDecision.Send(text, lang)
    private fun tries(pref: SttLang = SttLang.Auto, primary: String = "es", speech: Long = 1600) = PhoneTries(pref, primary, speech, 10_000)
    private fun again(n: PhoneTries.Next) = (n as PhoneTries.Next.Again).lang

    @Test fun aCleanLiveAnswerIsSentAtOnce() {
        assertEquals(PhoneTries.Next.Send("hola", "es"), tries().after(yes("hola", "es"), fin("hola", conf = 0.4f), 10_200))
    }

    @Test fun aFailedSwitchIsTriedInTheDetectedLanguage() {
        val t = tries(primary = "en")
        assertEquals("es", again(t.after(no("language switch failed"), fin("ola k ase", lang = "es", switchFailed = true), 10_300)))
        assertEquals(PhoneTries.Next.Send("hola qué haces", "es"), t.after(yes("hola qué haces", "es"), fin("hola qué haces"), 10_900))
    }

    @Test fun withoutADetectedLanguageThePrimaryGoesFirstThenTheOther() {
        val t = tries(primary = "en")
        assertEquals("en", again(t.after(no("error 5"), null, 10_100)))
        assertEquals("es", again(t.after(no("no match"), null, 10_500)))
        assertEquals(PhoneTries.Next.GiveUp(askAgain = false, cannotStart = false), t.after(no("no match"), null, 10_900))
    }

    @Test fun oneFixedLanguageIsTriedOnceMore() {
        val t = tries(SttLang.Es)
        assertEquals(PhoneTries.Next.Again("es", 3300), t.after(no("no match"), null, 10_200))
        assertTrue(t.after(no("no match"), null, 10_900) is PhoneTries.Next.GiveUp)
    }

    @Test fun thePassesShareTheTimeAndStopWhenItIsOver() {
        val t = tries()
        assertEquals(PhoneTries.Next.Again("es", 750), t.after(no("no final result in 2.0 s"), null, 12_000))
        assertEquals(PhoneTries.Next.Again("en", 750), t.after(no("no final result in 0.8 s"), null, 12_750))
        val late = tries()
        assertTrue(late.after(no("error 5"), null, 13_300) is PhoneTries.Next.GiveUp)
    }

    @Test fun anUnsureAnswerIsComparedWithTheOtherLanguage() {
        val t = tries()
        t.after(no("empty result"), fin(""), 10_100)
        assertEquals("en", again(t.after(yes("o la", "es"), fin("o la", conf = 0.4f), 10_600)))
        assertEquals(PhoneTries.Next.Send("hello", "en"), t.after(yes("hello", "en"), fin("hello", conf = 0.8f, lang = "en"), 11_000))
        val tie = tries()
        tie.after(no("empty result"), fin(""), 10_100)
        tie.after(yes("uno", "es"), fin("uno", conf = 0.5f), 10_600)
        assertEquals(PhoneTries.Next.Send("uno", "es"), tie.after(yes("one", "en"), fin("one", conf = 0.5f, lang = "en"), 11_000))
    }

    @Test fun anUnsureAnswerStandsWhenTheOtherLanguageGivesNothing() {
        val t = tries()
        t.after(no("empty result"), fin(""), 10_100)
        t.after(yes("vale", "es"), fin("vale", conf = 0.5f), 10_600)
        assertEquals(PhoneTries.Next.Send("vale", "es"), t.after(no("no match"), null, 11_000))
    }

    @Test fun wordsThatAreNeverTrustedAreAskedForAgain() {
        val t = tries(SttLang.Es, speech = 900)
        t.after(no("low confidence 0.20"), fin("eh", conf = 0.2f), 10_100)
        assertEquals(PhoneTries.Next.GiveUp(askAgain = true, cannotStart = false), t.after(no("no match"), null, 10_500))
    }

    @Test fun aBrokenRecognizerAsksAgainOnlyForLongSpeech() {
        fun end(speech: Long): PhoneTries.Next {
            val t = tries(SttLang.Es, speech = speech)
            t.after(no("recognizer busy"), null, 10_100)
            return t.after(no("recognizer busy"), null, 10_200)
        }
        assertEquals(PhoneTries.Next.GiveUp(askAgain = false, cannotStart = false), end(900))
        assertEquals(PhoneTries.Next.GiveUp(askAgain = true, cannotStart = false), end(2500))
    }

    @Test fun cannotStartOnlyWhenNoPassCouldRun() {
        val t = tries(SttLang.Es)
        t.after(no("start: SecurityException: x"), null, 10_100)
        assertEquals(PhoneTries.Next.GiveUp(askAgain = false, cannotStart = true), t.after(no("language not downloaded"), null, 10_200))
        val once = tries(SttLang.Es)
        once.after(no("no match"), null, 10_100)
        assertFalse((once.after(no("start: x"), null, 10_200) as PhoneTries.Next.GiveUp).cannotStart)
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

    @Test fun aPassTheServiceDroppedIsDoneOnceMore() {
        val t = PhoneTries(SttLang.Auto, "en", 1100, 0)
        val dropped = PhoneDecision.Fallback("recognizer disconnected")
        assertEquals("es", (t.after(PhoneDecision.Fallback("language switch failed"), fin("go", lang = "es", switchFailed = true), 0) as PhoneTries.Next.Again).lang)
        assertEquals("en", (t.after(PhoneDecision.Fallback("empty result"), fin("", lang = "es"), 300) as PhoneTries.Next.Again).lang)
        assertEquals("en", (t.after(dropped, null, 500) as PhoneTries.Next.Again).lang)
        assertEquals(PhoneTries.Next.Send("go ahead", "en"), t.after(PhoneDecision.Send("go ahead", "en"), fin("go ahead", lang = "en"), 900))
        val u = PhoneTries(SttLang.En, "en", 1100, 0)
        u.after(PhoneDecision.Fallback("no match"), null, 0)
        u.after(dropped, null, 300)
        assertTrue(u.after(dropped, null, 600) is PhoneTries.Next.GiveUp)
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
