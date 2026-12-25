package app.egpt.android.phone

import app.egpt.android.ui.VoicePitch
import kotlin.math.max
import kotlin.math.roundToInt

/** What `set` can change, and the checks on a request before anything is touched. No Android classes: unit-tested on the JVM. */
object PhoneControls {
    enum class Kind { PERCENT, CHOICE, SWITCH, SECONDS }

    /** The special access a setting needs before it can change: a phone's own settings page grants each. */
    enum class Need { WRITE_SETTINGS, DND_ACCESS, FULL_CONTROL }

    data class Spec(
        val id: String,
        val kind: Kind,
        val min: Int = 0,
        val max: Int = 0,
        val choices: List<String> = emptyList(),
        val need: Need? = null,
        val note: String? = null
    )

    private const val DND_NOTE = "a change that turns Do Not Disturb on or off needs Do Not Disturb access"

    val SPECS: List<Spec> = listOf(
        Spec("media_volume", Kind.PERCENT, 0, 100),
        Spec("ring_volume", Kind.PERCENT, 0, 100, note = "0 may need Do Not Disturb access"),
        Spec("notification_volume", Kind.PERCENT, 0, 100, note = "0 may need Do Not Disturb access"),
        Spec("alarm_volume", Kind.PERCENT, 0, 100),
        Spec("ringer_mode", Kind.CHOICE, choices = listOf("normal", "vibrate", "silent"), note = DND_NOTE),
        Spec("do_not_disturb", Kind.CHOICE, choices = listOf("off", "priority", "alarms", "total"), need = Need.DND_ACCESS,
            note = "since Android 15 an app only switches its own rule: off cannot cancel a mode the user or another rule turned on"),
        Spec("brightness", Kind.PERCENT, 1, 100, need = Need.WRITE_SETTINGS, note = "percent of the system's 0-255 range; 0 would blank the screen"),
        Spec("auto_brightness", Kind.SWITCH, need = Need.WRITE_SETTINGS),
        Spec("screen_timeout", Kind.SECONDS, 15, 1800, need = Need.WRITE_SETTINGS),
        Spec("auto_rotate", Kind.SWITCH, need = Need.WRITE_SETTINGS),
        Spec("torch", Kind.SWITCH, note = "goes off by itself when the camera is used or the app is stopped")
    )

    /** Done by the screen service, by code, on the phone's own pages; each also needs "Changes from the chat". */
    val SCREEN_SPECS: List<Spec> = listOf("wifi", "bluetooth", "location", "mobile_data", "airplane", "camera_location_tags")
        .map { Spec(it, Kind.SWITCH, need = Need.FULL_CONTROL, note = "done on the phone's screen by the accessibility service") }

    /** This app's own settings (AppSettings). What a chat may do on the phone is never here: only the user changes that, on the phone. */
    val APP_SPECS: List<Spec> = listOf(
        Spec("call_speech", Kind.CHOICE, choices = listOf("node", "phone"), note = "who writes down what is said in a call; from the next call on"),
        Spec("call_language", Kind.CHOICE, choices = listOf("auto", "es", "en"), note = "for call_speech phone"),
        Spec("call_interrupt_by_speaking", Kind.SWITCH, note = "works only with a headset"),
        Spec("call_models", Kind.CHOICE, choices = listOf("download"), note = "the phone's speech models for call_speech phone"),
        Spec("voice_pitch", Kind.PERCENT, VoicePitch.MIN_PERCENT, VoicePitch.MAX_PERCENT, note = "pitch of what the app reads aloud; 100 is the voice as it is, lower is deeper; from the next utterance")
    )

    val ALL: List<Spec> = SPECS + SCREEN_SPECS + APP_SPECS

    /** Switches whose turning off may cut the link to the node; they take `for_seconds`. */
    val LINK_CUTTERS = setOf("wifi", "mobile_data", "airplane")

    const val FOR_SECONDS_MIN = 5
    const val FOR_SECONDS_MAX = 3600

    fun spec(id: String): Spec? = ALL.firstOrNull { it.id == id }

    sealed class Target {
        data class Pct(val v: Int) : Target()
        data class Choice(val v: String) : Target()
        data class Flag(val v: Boolean) : Target()
        data class Secs(val v: Int) : Target()
    }

    sealed class Parsed {
        data class Ok(val spec: Spec, val target: Target, val forSeconds: Int?) : Parsed()
        data class Err(val message: String) : Parsed()
    }

    private fun intOf(v: Any?): Int? = when (v) {
        is Int -> v
        is Long -> if (v in Int.MIN_VALUE..Int.MAX_VALUE) v.toInt() else null
        is Double -> if (v == Math.rint(v) && Math.abs(v) < 1e9) v.toInt() else null
        else -> null
    }

    private fun flagOf(v: Any?): Boolean? = when (v) {
        is Boolean -> v
        is String -> when (v.trim().lowercase()) { "on", "true", "yes" -> true; "off", "false", "no" -> false; else -> null }
        else -> null
    }

    /** [args] is the whole request body: {setting, value, for_seconds?}. */
    fun parse(args: Map<String, Any?>): Parsed {
        val name = (args["setting"] as? String)?.trim().orEmpty()
        val spec = ALL.firstOrNull { it.id == name } ?: return Parsed.Err(
            if (name.isEmpty()) "setting: required; one of ${ALL.joinToString { it.id }}"
            else "unknown setting \"${name.take(40)}\"; one of ${ALL.joinToString { it.id }}"
        )
        val raw = args["value"]
        val target: Target = when (spec.kind) {
            Kind.PERCENT -> {
                val n = intOf(raw) ?: return Parsed.Err("${spec.id}: value must be a whole number from ${spec.min} to ${spec.max} (percent)")
                if (n < spec.min || n > spec.max) return Parsed.Err("${spec.id}: $n is out of range ${spec.min}-${spec.max}")
                Target.Pct(n)
            }
            Kind.SECONDS -> {
                val n = intOf(raw) ?: return Parsed.Err("${spec.id}: value must be a whole number of seconds from ${spec.min} to ${spec.max}")
                if (n < spec.min || n > spec.max) return Parsed.Err("${spec.id}: $n is out of range ${spec.min}-${spec.max} seconds")
                Target.Secs(n)
            }
            Kind.CHOICE -> {
                val s = (raw as? String)?.trim()?.lowercase().orEmpty()
                if (s !in spec.choices) return Parsed.Err("${spec.id}: value must be one of ${spec.choices.joinToString("|")}")
                Target.Choice(s)
            }
            Kind.SWITCH -> Target.Flag(flagOf(raw) ?: return Parsed.Err("${spec.id}: value must be on or off (true or false)"))
        }
        val forRaw = args["for_seconds"]
        var forSeconds: Int? = null
        if (forRaw != null) {
            if (spec.id !in LINK_CUTTERS) return Parsed.Err("for_seconds applies only to ${LINK_CUTTERS.joinToString(", ")}")
            if ((target as Target.Flag).v) return Parsed.Err("for_seconds comes with value off: it turns the switch back on after that many seconds")
            val n = intOf(forRaw)
            if (n == null || n < FOR_SECONDS_MIN || n > FOR_SECONDS_MAX) return Parsed.Err("for_seconds: a whole number from $FOR_SECONDS_MIN to $FOR_SECONDS_MAX")
            forSeconds = n
        }
        return Parsed.Ok(spec, target, forSeconds)
    }

    /** The volume step for [percent]; a percent above 0 is never rounded down to the lowest step (silence). */
    fun stepsFor(percent: Int, min: Int, max: Int): Int {
        if (max <= min) return min
        val s = min + ((percent.coerceIn(0, 100) * (max - min)) / 100.0).roundToInt()
        return if (percent > 0 && s == min) min + 1 else s
    }

    fun percentOf(steps: Int, min: Int, max: Int): Int =
        if (max <= min) 0 else (((steps - min).coerceIn(0, max - min) * 100.0) / (max - min)).roundToInt()

    fun brightnessValue(percent: Int): Int = max(1, (percent.coerceIn(0, 100) * 255 / 100.0).roundToInt())

    fun brightnessPercent(value: Int): Int = (value.coerceIn(0, 255) * 100 / 255.0).roundToInt()

    const val RING_DEFAULT = 30
    const val RING_MAX = 120

    /** `ring` seconds: default 30, at most 120; { seconds } or an error. */
    fun ringSeconds(args: Map<String, Any?>): Pair<Int?, String?> {
        val raw = args["seconds"] ?: return RING_DEFAULT to null
        val n = intOf(raw)
        if (n == null || n < 1 || n > RING_MAX) return null to "seconds: a whole number from 1 to $RING_MAX (default $RING_DEFAULT)"
        return n to null
    }

    /** Do Not Disturb choice <-> NotificationManager.INTERRUPTION_FILTER_* (ALL 1, PRIORITY 2, NONE 3, ALARMS 4). */
    fun filterOf(choice: String): Int = when (choice) { "off" -> 1; "priority" -> 2; "total" -> 3; else -> 4 }

    fun choiceOfFilter(filter: Int): String? = when (filter) { 1 -> "off"; 2 -> "priority"; 3 -> "total"; 4 -> "alarms"; else -> null }

    /** Ringer choice <-> AudioManager.RINGER_MODE_* (SILENT 0, VIBRATE 1, NORMAL 2). */
    fun ringerOf(choice: String): Int = when (choice) { "silent" -> 0; "vibrate" -> 1; else -> 2 }

    fun choiceOfRinger(mode: Int): String? = when (mode) { 0 -> "silent"; 1 -> "vibrate"; 2 -> "normal"; else -> null }

    /** What a being is told about one setting: its type and allowed values. */
    fun describe(s: Spec): Map<String, Any?> = buildMap<String, Any?> {
        put("setting", s.id)
        put("type", when (s.kind) { Kind.PERCENT -> "percent"; Kind.CHOICE -> "choice"; Kind.SWITCH -> "on/off"; Kind.SECONDS -> "seconds" })
        if (s.kind == Kind.PERCENT || s.kind == Kind.SECONDS) { put("min", s.min); put("max", s.max) }
        if (s.kind == Kind.CHOICE) put("allowed", s.choices)
        if (s.id in LINK_CUTTERS) put("for_seconds", "$FOR_SECONDS_MIN-$FOR_SECONDS_MAX, with value off")
        s.note?.let { put("note", it) }
    }

    fun needName(n: Need?): String? = when (n) { Need.WRITE_SETTINGS -> "write_settings"; Need.DND_ACCESS -> "dnd_access"; Need.FULL_CONTROL -> "screen_service"; null -> null }
}

/** `alarm` {hour, minute, label}. */
object PhoneAlarm {
    data class Alarm(val hour: Int, val minute: Int, val label: String)

    const val LABEL_MAX = 80

    fun parse(args: Map<String, Any?>): Pair<Alarm?, String?> {
        fun int(v: Any?): Int? = when (v) { is Int -> v; is Long -> v.toInt(); is Double -> if (v == Math.rint(v)) v.toInt() else null; else -> null }
        val h = int(args["hour"]); val m = int(args["minute"])
        if (h == null || h !in 0..23) return null to "hour: a whole number from 0 to 23"
        if (m == null || m !in 0..59) return null to "minute: a whole number from 0 to 59"
        val label = args["label"]
        if (label != null && label !is String) return null to "label: text"
        val text = (label as? String)?.trim().orEmpty()
        if (text.length > LABEL_MAX) return null to "label: at most $LABEL_MAX characters"
        return Alarm(h, m, text) to null
    }
}
