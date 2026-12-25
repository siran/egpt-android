package app.egpt.android.call

import java.util.Locale

/** What the call screen and the notification say it is doing. */
enum class Phase { Listening, Hearing, Sending, Thinking, Speaking, Paused, Ended }

object CallPhase {
    /** The one thing to show, the first that applies. */
    fun of(ended: Boolean, paused: Boolean, speaking: Boolean, hearing: Boolean, sending: Int, awaiting: Int): Phase = when {
        ended -> Phase.Ended
        paused -> Phase.Paused
        speaking -> Phase.Speaking
        hearing -> Phase.Hearing
        sending > 0 -> Phase.Sending
        awaiting > 0 -> Phase.Thinking
        else -> Phase.Listening
    }
}

/** When the being takes long: one short tone, then a spoken "still working" now and then, and in the end a word that listening goes on. */
object StillWorking {
    enum class Act { None, Tone, Say, GiveUp }

    const val TONE_AFTER_MS = 8_000L
    const val SAY_AFTER_MS = 25_000L
    const val SAY_EVERY_MS = 60_000L
    const val SAYS_MAX = 5
    const val GIVE_UP_MS = 8 * 60_000L

    /** [waitedMs] since the last thing said went out; [toned], [says] and [lastSayMs] what was already done for it. */
    fun next(waitedMs: Long, toned: Boolean, says: Int, lastSayMs: Long, gaveUp: Boolean): Act = when {
        gaveUp -> Act.None
        waitedMs >= GIVE_UP_MS -> Act.GiveUp
        !toned && waitedMs >= TONE_AFTER_MS -> Act.Tone
        says == 0 && waitedMs >= SAY_AFTER_MS -> Act.Say
        says in 1 until SAYS_MAX && waitedMs - lastSayMs >= SAY_EVERY_MS -> Act.Say
        else -> Act.None
    }
}

/** The stages of one turn, as elapsed-realtime milliseconds (0 = not reached): the line that goes to the Diag log. */
class CallTimings {
    var endOfSpeech = 0L
    var detected = 0L
    var sent = 0L
    var transcribed = 0L
    var firstWords = 0L
    var speechStart = 0L
    var audioMs = 0
    var bytes = 0L
    /** The way: "voice note" (the node transcribes), "on the phone, es", or "voice note, phone fell back" (it could not start, or a pause took the utterance). */
    var how = "voice note"

    /** Each stage in seconds after the end of speech. */
    fun line(): String {
        fun at(t: Long) = if (t <= 0L || endOfSpeech <= 0L) "-" else String.format(Locale.ROOT, "%.1f", (t - endOfSpeech) / 1000.0)
        val spoken = String.format(Locale.ROOT, "%.1f", audioMs / 1000.0)
        val size = if (bytes > 0) ", ${bytes / 1024} KB" else ""
        return "call turn ($how, ${spoken}s of speech$size): end of speech 0, noticed ${at(detected)}, sent ${at(sent)}, " +
            "transcribed ${at(transcribed)}, first words ${at(firstWords)}, speaking ${at(speechStart)} (s)"
    }
}

/** Which output the call uses, from the AudioDeviceInfo.TYPE_* numbers the phone offers (a headset when there is one). */
object Route {
    const val EARPIECE = 1
    const val SPEAKER = 2
    const val WIRED_HEADSET = 3
    const val WIRED_HEADPHONES = 4
    const val BLUETOOTH_SCO = 7
    const val USB_HEADSET = 22
    const val HEARING_AID = 23
    const val BLE_HEADSET = 26

    private val headsets = listOf(BLE_HEADSET, BLUETOOTH_SCO, HEARING_AID, USB_HEADSET, WIRED_HEADSET, WIRED_HEADPHONES)

    fun isHeadset(type: Int) = type in headsets

    /** A device type for the log (never a device's own name). */
    fun name(type: Int?): String = when (type) {
        null -> "none"
        EARPIECE -> "earpiece"
        SPEAKER -> "speaker"
        WIRED_HEADSET -> "wired headset"
        WIRED_HEADPHONES -> "wired headphones"
        BLUETOOTH_SCO -> "bluetooth sco"
        8 -> "bluetooth a2dp"
        USB_HEADSET -> "usb headset"
        HEARING_AID -> "hearing aid"
        BLE_HEADSET -> "ble headset"
        27 -> "ble speaker"
        else -> "type $type"
    }

    /** An AudioManager.MODE_* for the log. */
    fun modeName(mode: Int): String = when (mode) {
        0 -> "normal"
        1 -> "ringtone"
        2 -> "phone call"
        3 -> "communication"
        else -> "mode $mode"
    }

    /** The type to select among [available]: the first headset, else the speaker or the earpiece by [speaker]; null when none fits. */
    fun choose(available: List<Int>, speaker: Boolean): Int? =
        headsets.firstOrNull { it in available } ?: (if (speaker) SPEAKER else EARPIECE).takeIf { it in available }
            ?: available.firstOrNull { it == SPEAKER || it == EARPIECE }
}
