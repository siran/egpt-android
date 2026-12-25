package app.egpt.android.phone

import android.app.NotificationManager
import android.content.Context
import android.location.LocationManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.delay

/** Reading and changing the settings of [PhoneControls]. A change is read back from the system, never assumed. */
object PhoneSettings {
    private fun audio(c: Context) = c.getSystemService(AudioManager::class.java)
    private fun notif(c: Context) = c.getSystemService(NotificationManager::class.java)

    private fun stream(id: String) = when (id) {
        "media_volume" -> AudioManager.STREAM_MUSIC
        "ring_volume" -> AudioManager.STREAM_RING
        "notification_volume" -> AudioManager.STREAM_NOTIFICATION
        else -> AudioManager.STREAM_ALARM
    }

    private fun range(am: AudioManager, stream: Int): Pair<Int, Int> =
        (if (Build.VERSION.SDK_INT >= 28) am.getStreamMinVolume(stream) else 0) to am.getStreamMaxVolume(stream)

    private fun sysInt(c: Context, name: String): Int? = try { Settings.System.getInt(c.contentResolver, name) } catch (_: Exception) { null }

    private fun globalInt(c: Context, name: String): Int? = try { Settings.Global.getInt(c.contentResolver, name) } catch (_: Exception) { null }

    /** The value as the screen and the being see it: percent, choice text, on/off (true/false), seconds; null when not readable. */
    suspend fun read(ctx: Context, id: String): Any? = try {
        val app = ctx.applicationContext
        when (id) {
            "media_volume", "ring_volume", "notification_volume", "alarm_volume" -> {
                val am = audio(app); val s = stream(id); val (mn, mx) = range(am, s)
                PhoneControls.percentOf(am.getStreamVolume(s), mn, mx)
            }
            "ringer_mode" -> PhoneControls.choiceOfRinger(audio(app).ringerMode)
            "do_not_disturb" -> PhoneControls.choiceOfFilter(notif(app).currentInterruptionFilter)
            "brightness" -> sysInt(app, Settings.System.SCREEN_BRIGHTNESS)?.let { PhoneControls.brightnessPercent(it) }
            "auto_brightness" -> sysInt(app, Settings.System.SCREEN_BRIGHTNESS_MODE)?.let { it == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC }
            "screen_timeout" -> sysInt(app, Settings.System.SCREEN_OFF_TIMEOUT)?.let { it / 1000 }
            "auto_rotate" -> sysInt(app, Settings.System.ACCELEROMETER_ROTATION)?.let { it == 1 }
            "torch" -> Torch.read(app)
            "wifi" -> app.getSystemService(WifiManager::class.java).isWifiEnabled
            "bluetooth" -> app.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.isEnabled
            "location" -> LocationManagerCompat.isLocationEnabled(app.getSystemService(LocationManager::class.java))
            "mobile_data" -> globalInt(app, "mobile_data")?.let { it == 1 }
            "airplane" -> globalInt(app, Settings.Global.AIRPLANE_MODE_ON)?.let { it == 1 }
            else -> AppSettings.read(app, id)
        }
    } catch (_: Exception) {
        null
    }

    /** The special access [spec] lacks right now ([PhoneControls.needName]), or null. */
    fun missing(ctx: Context, spec: PhoneControls.Spec): String? = when (spec.need) {
        PhoneControls.Need.WRITE_SETTINGS -> if (Settings.System.canWrite(ctx)) null else "write_settings"
        PhoneControls.Need.DND_ACCESS -> if (notif(ctx).isNotificationPolicyAccessGranted) null else "dnd_access"
        PhoneControls.Need.FULL_CONTROL -> if (PhonePrefs.control(ctx) && ScreenService.connected) null else "screen_service"
        null -> null
    }

    /** The page that grants what [missing] names. */
    fun fixPage(missing: String?): String? = when (missing) {
        "write_settings" -> "write_settings"
        "dnd_access" -> "dnd_access"
        "screen_service" -> "accessibility"
        else -> null
    }

    /** `settings`: every setting with its value now, its allowed values and what it lacks. */
    suspend fun describeAll(ctx: Context): Map<String, Any?> {
        val rows = PhoneControls.ALL.map { s ->
            val miss = missing(ctx, s)
            PhoneControls.describe(s) + buildMap<String, Any?> {
                put("value", if (s.id == "call_models") AppSettings.models(ctx.applicationContext) else read(ctx, s.id))
                put("access", if (miss == null) "ok" else "missing: $miss")
                fixPage(miss)?.let { put("fix_page", it) }
            }
        }
        return mapOf(
            "settings" to rows,
            "changes_from_chat" to PhonePrefs.changes(ctx),
            "full_control_from_chat" to PhonePrefs.control(ctx),
            "note" to "changing needs the phone's switch \"Changes from the chat\"; wifi, bluetooth, location, mobile_data, airplane and camera_location_tags also need \"Full control from the chat\" and the accessibility service"
        )
    }

    fun show(spec: PhoneControls.Spec, v: Any?): String = when {
        v == null -> "?"
        spec.kind == PhoneControls.Kind.PERCENT -> "$v%"
        spec.kind == PhoneControls.Kind.SECONDS -> "$v s"
        spec.kind == PhoneControls.Kind.SWITCH -> if (v == true) "on" else "off"
        else -> v.toString()
    }

    private fun name(spec: PhoneControls.Spec) = spec.id.replace('_', ' ')

    suspend fun set(ctx: Context, node: String, args: Map<String, Any?>): Outcome {
        val parsed = PhoneControls.parse(args)
        if (parsed is PhoneControls.Parsed.Err) return Outcome.err(parsed.message)
        val p = parsed as PhoneControls.Parsed.Ok
        val spec = p.spec
        val app = ctx.applicationContext
        missing(app, spec)?.let { m ->
            return Outcome.err(
                when (m) {
                    "write_settings" -> "${spec.id} needs the permission \"Modify system settings\", which the user grants on the phone (open page write_settings)"
                    "dnd_access" -> "${spec.id} needs Do Not Disturb access, which the user grants on the phone (open page dnd_access)"
                    else -> "${spec.id} needs the switch \"Full control from the chat\" and the accessibility service turned on, on the phone"
                }
            )
        }
        if (spec.id == "call_models") return AppSettings.download(app)
        if (spec in PhoneControls.SCREEN_SPECS) return ScreenControl.setSwitch(app, node, spec, (p.target as PhoneControls.Target.Flag).v, p.forSeconds)

        val before = read(app, spec.id)
        var refused: String? = null
        try {
            apply(app, spec, p.target)
        } catch (e: SecurityException) {
            refused = "Android refused: ${e.message ?: "not allowed"}" + if (spec.note != null) " (${spec.note})" else ""
        } catch (e: Exception) {
            refused = "could not change ${spec.id}: ${e.message}"
        }
        val want = expected(app, spec, p.target)
        if (refused == null) {
            // The volume, brightness and do not disturb services apply a change a moment later.
            for (i in 0 until 10) { if (read(app, spec.id) == want) break; delay(100) }
        }
        val after = read(app, spec.id)
        val took = refused == null && after == want
        val line = "${name(spec)} ${show(spec, before)} → ${show(spec, after)}"
        if (!took) {
            val why = refused ?: buildString {
                append("did not take: asked ${show(spec, want)}, the system now says ${show(spec, after)} (before ${show(spec, before)})")
                if (spec.id == "do_not_disturb") append("; since Android 15 an app only switches its own Do Not Disturb rule, so a mode the user or another rule turned on stays")
                if (spec.id == "brightness" && read(app, "auto_brightness") == true) append("; automatic brightness is on and may override it")
            }
            return Outcome.err("${spec.id}: $why", log = "$line (not applied)", notice = if (before != after) line else null)
        }
        val data = mutableMapOf<String, Any?>("setting" to spec.id, "before" to before, "after" to after, "requested" to want, "took" to true)
        if (spec.id == "brightness" && read(app, "auto_brightness") == true) data["note"] = "automatic brightness is on: the screen may not follow this value"
        return Outcome.ok(data, log = line, notice = if (before != after) line else null)
    }

    /** What reading the setting back should give when the change took. */
    private fun expected(ctx: Context, spec: PhoneControls.Spec, t: PhoneControls.Target): Any? = when (t) {
        is PhoneControls.Target.Pct -> when (spec.id) {
            "brightness" -> PhoneControls.brightnessPercent(PhoneControls.brightnessValue(t.v))
            "voice_pitch" -> t.v
            else -> { val am = audio(ctx); val (mn, mx) = range(am, stream(spec.id)); PhoneControls.percentOf(PhoneControls.stepsFor(t.v, mn, mx), mn, mx) }
        }
        is PhoneControls.Target.Secs -> t.v
        is PhoneControls.Target.Choice -> t.v
        is PhoneControls.Target.Flag -> t.v
    }

    private val APP_IDS = PhoneControls.APP_SPECS.map { it.id }.toSet()

    private suspend fun apply(ctx: Context, spec: PhoneControls.Spec, t: PhoneControls.Target) {
        val cr = ctx.contentResolver
        when (spec.id) {
            "media_volume", "ring_volume", "notification_volume", "alarm_volume" -> {
                val am = audio(ctx); val s = stream(spec.id); val (mn, mx) = range(am, s)
                am.setStreamVolume(s, PhoneControls.stepsFor((t as PhoneControls.Target.Pct).v, mn, mx), 0)
            }
            "ringer_mode" -> audio(ctx).ringerMode = PhoneControls.ringerOf((t as PhoneControls.Target.Choice).v)
            "do_not_disturb" -> notif(ctx).setInterruptionFilter(PhoneControls.filterOf((t as PhoneControls.Target.Choice).v))
            "brightness" -> check(Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, PhoneControls.brightnessValue((t as PhoneControls.Target.Pct).v))) { "the system did not store the value" }
            "auto_brightness" -> check(Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
                if ((t as PhoneControls.Target.Flag).v) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)) { "the system did not store the value" }
            "screen_timeout" -> check(Settings.System.putInt(cr, Settings.System.SCREEN_OFF_TIMEOUT, (t as PhoneControls.Target.Secs).v * 1000)) { "the system did not store the value" }
            "auto_rotate" -> check(Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, if ((t as PhoneControls.Target.Flag).v) 1 else 0)) { "the system did not store the value" }
            in APP_IDS -> AppSettings.apply(ctx, spec.id, t)
            "torch" -> { val (_, err) = Torch.set(ctx, (t as PhoneControls.Target.Flag).v); if (err != null) throw IllegalStateException(err) }
        }
    }
}
