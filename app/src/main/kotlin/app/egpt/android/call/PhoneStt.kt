package app.egpt.android.call

import java.util.Locale

/** How what he says becomes text: on the node (a voice note, the node's whisper) or on the phone (its own recognizer). */
enum class SttWay { Node, Phone }

/** The language of the phone's recognizer: both of his languages, or one. */
enum class SttLang { Auto, Es, En }

/** What the phone's models are, as the settings show it. */
enum class SttState { Checking, Available, Downloading, Missing, NotSupported }

enum class SttReason { None, OldAndroid, NoRecognizer, CheckFailed, LanguageNotOffered }

data class SttStatus(val state: SttState, val reason: SttReason = SttReason.None, val missing: List<String> = emptyList())

/** What the recognizer says it has, as language tags ("es-ES"). */
data class SttSupport(val installed: List<String>, val downloadable: List<String>, val pending: List<String>)

object SttLangs {
    /** The languages [pref] needs. */
    fun needed(pref: SttLang): List<String> = when (pref) {
        SttLang.Auto -> listOf("es", "en")
        SttLang.Es -> listOf("es")
        SttLang.En -> listOf("en")
    }

    fun lang(tag: String) = tag.substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)

    /** The tag to ask for [lang]: an installed one first, else one that can be downloaded, else the bare language. */
    fun tagFor(lang: String, s: SttSupport?): String =
        s?.installed?.firstOrNull { lang(it) == lang } ?: s?.downloadable?.firstOrNull { lang(it) == lang } ?: lang

    /** What the settings show: [sdk] is the phone's Android version, [recognizer] whether it has an on-device recognizer, [downloading] a download we started. */
    fun status(sdk: Int, recognizer: Boolean, s: SttSupport?, failed: Boolean, pref: SttLang, downloading: Boolean): SttStatus {
        if (sdk < 33) return SttStatus(SttState.NotSupported, SttReason.OldAndroid)
        if (!recognizer) return SttStatus(SttState.NotSupported, SttReason.NoRecognizer)
        if (failed) return SttStatus(SttState.NotSupported, SttReason.CheckFailed)
        if (s == null) return SttStatus(SttState.Checking)
        val need = needed(pref)
        fun has(l: List<String>, x: String) = l.any { lang(it) == x }
        val unoffered = need.filter { !has(s.installed, it) && !has(s.pending, it) && !has(s.downloadable, it) }
        if (unoffered.isNotEmpty()) return SttStatus(SttState.NotSupported, SttReason.LanguageNotOffered, unoffered)
        val missing = need.filter { !has(s.installed, it) }
        if (missing.isEmpty()) return SttStatus(SttState.Available)
        val waiting = downloading || missing.all { has(s.pending, it) }
        return SttStatus(if (waiting) SttState.Downloading else SttState.Missing, SttReason.None, missing)
    }
}

/** What to ask the recognizer for one utterance. */
data class SttPlan(val primary: String, val allowed: List<String>, val switch: Boolean)

object SttPlanner {
    /** [last] is the language of the last thing heard or read ("es" or "en"): the one tried first when both are allowed. */
    fun plan(pref: SttLang, last: String, s: SttSupport?): SttPlan = when (pref) {
        SttLang.Es -> SttPlan(SttLangs.tagFor("es", s), emptyList(), false)
        SttLang.En -> SttPlan(SttLangs.tagFor("en", s), emptyList(), false)
        SttLang.Auto -> {
            val first = if (last == "en") "en" else "es"
            val both = listOf(SttLangs.tagFor("es", s), SttLangs.tagFor("en", s))
            SttPlan(SttLangs.tagFor(first, s), both, true)
        }
    }
}

/** What the recognizer finally said. */
class SttFinal(
    val text: String,
    /** 0..1, or null when the recognizer gave none (-1 or absent): then nothing is held against it. */
    val confidence: Float?,
    /** The language the text is in, as "es" / "en"; "" when unknown. */
    val lang: String,
    /** A language switch was wanted and failed or had no model: the text may be in the wrong language. */
    val switchFailed: Boolean,
    /** Milliseconds of audio fed to the recognizer when this came. */
    val fedMs: Long
)

sealed class PhoneDecision {
    data class Send(val text: String, val lang: String) : PhoneDecision()
    data class Fallback(val reason: String) : PhoneDecision()
}

/**
 * The fate of one pass of the recognizer over one utterance. Feed it what happens; it answers once, with the text or the
 * reason it is not trusted, and never again. [PhoneTries] says what follows.
 */
class PhoneTurn(
    private val minConfidence: Float = MIN_CONFIDENCE, private val waitMs: Long = WAIT_MS,
    /** The language asked for first ("es"/"en"): a short utterance that comes back in another one is not trusted. */
    private val primary: String = ""
) {
    private var audioEndedAt = -1L
    private var speechMs = 0L
    private var fedMs = 0L
    private var final: SttFinal? = null
    private var failure: String? = null
    private var decided = false

    val isDecided: Boolean get() = decided
    /** What the recognizer finally said, if it said anything. */
    val answer: SttFinal? get() = final

    /** The audio has all been fed (the utterance ended) at [now]; [speechMs] is its length. */
    fun audioEnded(now: Long, speechMs: Long, fedMs: Long): PhoneDecision? {
        audioEndedAt = now
        this.speechMs = speechMs
        this.fedMs = fedMs
        return settle()
    }

    fun gotFinal(f: SttFinal): PhoneDecision? {
        if (final == null && failure == null) final = f
        return settle()
    }

    fun failed(reason: String): PhoneDecision? {
        if (final == null && failure == null) failure = reason
        return settle()
    }

    /** Called at [deadlineAt]; the answer is a fallback when the time is up and nothing was decided. */
    fun tick(now: Long): PhoneDecision? {
        if (decided || audioEndedAt < 0 || now < deadlineAt()) return null
        return decide(PhoneDecision.Fallback("no final result in ${"%.1f".format(Locale.ROOT, waitMs / 1000.0)} s"))
    }

    fun deadlineAt(): Long = if (audioEndedAt < 0) Long.MAX_VALUE else audioEndedAt + waitMs

    private fun settle(): PhoneDecision? {
        if (decided || audioEndedAt < 0) return null
        failure?.let { return decide(PhoneDecision.Fallback(it)) }
        val f = final ?: return null
        return decide(judge(f, speechMs, fedMs))
    }

    private fun decide(d: PhoneDecision): PhoneDecision { decided = true; return d }

    private fun judge(f: SttFinal, speechMs: Long, fedMs: Long): PhoneDecision {
        val text = SttJudge.clean(f.text)
        if (!SttJudge.hasWords(text)) return PhoneDecision.Fallback("empty result")
        if (f.confidence != null && f.confidence < minConfidence) return PhoneDecision.Fallback("low confidence ${"%.2f".format(Locale.ROOT, f.confidence)}")
        if (f.switchFailed) return PhoneDecision.Fallback("language switch failed")
        if (f.lang.isNotEmpty() && f.lang != "es" && f.lang != "en") return PhoneDecision.Fallback("language ${f.lang} is neither es nor en")
        if (primary.isNotEmpty() && f.lang.isNotEmpty() && f.lang != primary && SttJudge.isShort(speechMs, text)) return PhoneDecision.Fallback("short utterance came back in ${f.lang}, not ${primary}")
        if (SttJudge.endedEarly(f.fedMs, fedMs)) return PhoneDecision.Fallback("recognizer finished before the end of speech")
        if (SttJudge.tooSparse(text, speechMs)) return PhoneDecision.Fallback("too few words for the speech")
        return PhoneDecision.Send(text, f.lang)
    }

    companion object {
        const val MIN_CONFIDENCE = 0.35f
        const val WAIT_MS = 3000L
    }
}

object SttJudge {
    /** Too short to tell its language from the sound: a word or two, or under two seconds. */
    fun isShort(speechMs: Long, text: String) = speechMs < 2000 || words(text) <= 2

    fun clean(s: String) = s.replace(Regex("\\s+"), " ").trim()

    fun hasWords(s: String) = s.any { it.isLetterOrDigit() }

    fun words(s: String) = s.split(' ').count { w -> w.any { it.isLetterOrDigit() } }

    /** A recognizer that stopped on its own, a second or more of audio before the end, has not heard it all. */
    fun endedEarly(fedAtResultMs: Long, fedTotalMs: Long) = fedTotalMs - fedAtResultMs > EARLY_MS

    /** A long utterance with hardly a word is a cut-off result. */
    fun tooSparse(text: String, speechMs: Long) = speechMs >= 4000 && words(text) * 1000.0 / speechMs < 0.5

    /** The segments of a segmented session, one text. */
    fun join(segments: List<String>) = clean(segments.joinToString(" "))

    /** The smallest confidence of the segments, ignoring the unknown (-1, 0 or absent: some recognizers fill in 0); null when none is known. */
    fun confidence(scores: List<Float?>): Float? = scores.filterNotNull().filter { it > 0f && it <= 1f }.minOrNull()

    const val EARLY_MS = 1000L
}

/**
 * One utterance over as many passes as it takes: the live one, then the same samples again with a fixed language. Give it each
 * pass's outcome; it answers with another pass, the text to send, or nothing. [primary] is the live pass's language, [startedAt]
 * when the utterance's audio was all in.
 */
class PhoneTries(private val pref: SttLang, private val primary: String, private val speechMs: Long, private val startedAt: Long) {
    sealed class Next {
        data class Again(val lang: String, val waitMs: Long) : Next()
        data class Send(val text: String, val lang: String) : Next()
        /** [askAgain]: it was speech, not a noise. [cannotStart]: no pass could even run. */
        data class GiveUp(val askAgain: Boolean, val cannotStart: Boolean) : Next()
    }

    private var queue: MutableList<String>? = null
    private var best: PhoneDecision.Send? = null
    private var bestScore: Float? = null
    private var words = false
    private var broke = false
    private var ran = false
    private var current = primary
    private var redone = false

    /** The outcome of a pass: its decision, and what the recognizer said when it said anything. */
    fun after(d: PhoneDecision, f: SttFinal?, now: Long): Next {
        val live = queue == null
        if (f != null && SttJudge.hasWords(SttJudge.clean(f.text))) words = true
        val cannot = f == null && d is PhoneDecision.Fallback && cannotStart(d.reason)
        if (!cannot) ran = true
        if (f == null && !cannot && d is PhoneDecision.Fallback && d.reason !in NOTHING_HEARD) broke = true
        val left = queue ?: order(f).also { queue = it }
        if (d is PhoneDecision.Send) {
            val score = f?.confidence
            // The language tried first keeps a tie, and wins when a score is unknown.
            val old = bestScore
            if (best == null || (score != null && old != null && score > old)) { best = d; bestScore = score }
            if (live || score == null || score >= SURE) left.clear()
        }
        // The service dropped the pass, which says nothing about the words: the same language once more.
        if (!live && f == null && !redone && d is PhoneDecision.Fallback && d.reason in DROPPED) { redone = true; left.add(0, current) }
        val time = startedAt + TOTAL_MS - now
        if (left.isNotEmpty() && time >= MIN_PASS_MS) {
            val wait = time / left.size
            current = left.removeAt(0)
            return Next.Again(current, wait)
        }
        best?.let { return Next.Send(it.text, it.lang) }
        return Next.GiveUp(words || (broke && speechMs >= LONG_MS), !ran)
    }

    /** The languages of the further passes. A switch that failed says which language to try first. */
    private fun order(f: SttFinal?): MutableList<String> = when (pref) {
        SttLang.Es -> mutableListOf("es")
        SttLang.En -> mutableListOf("en")
        SttLang.Auto -> {
            val heard = f?.takeIf { it.switchFailed }?.lang?.takeIf { it == "es" || it == "en" }
            val first = heard ?: if (primary == "en") "en" else "es"
            mutableListOf(first, if (first == "es") "en" else "es")
        }
    }

    companion object {
        /** What the live pass is given after the end of speech, and what all passes are given together. */
        const val LIVE_MS = 2000L
        const val TOTAL_MS = 3500L
        const val MIN_PASS_MS = 300L
        /** A further pass this confident needs no comparing with the other language. */
        const val SURE = 0.7f
        /** Speech this long that the recognizer broke on is worth asking for again. */
        const val LONG_MS = 2000L
        private val NOTHING_HEARD = setOf("no match", "no speech heard")
        private val DROPPED = setOf("recognizer disconnected", "recognizer busy")
        /** Between a pass and the next: a recognizer started while the last one is closing is cut off. */
        const val GAP_MS = 200L

        fun cannotStart(reason: String) = reason.startsWith("start:") || reason == "no permission" ||
            reason == "language not downloaded" || reason == "language not supported"
    }
}

/** The last call's lines: a short ring kept on the phone, with no text of what was said and no names. */
object TurnLogLogic {
    const val MAX = 60
    const val LINE_MAX = 200

    fun append(old: List<String>, line: String, max: Int = MAX): List<String> = (old + line.replace('\n', ' ').take(LINE_MAX)).takeLast(max)
}
