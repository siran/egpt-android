package app.egpt.android.phone

import android.app.AlarmManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import app.egpt.android.notify.NotifyState
import kotlinx.coroutines.delay

/**
 * `open` and `alarm`: a whitelisted settings page, an installed app, or a new alarm. Android refuses to start an activity from the
 * background, so with the app out of front the answer is a notification that opens it when tapped (page and app ids are the only input).
 */
object PhoneOpen {
    private fun settings(action: String) = Intent(action)

    private fun pkgUri(pkg: String) = Uri.parse("package:$pkg")

    /** The intents to try for a page, in order; the first that the phone has is used. */
    fun intents(ctx: Context, id: String, pkg: String?): List<Intent> {
        val own = pkg ?: ctx.packageName
        return when (id) {
            "wifi" -> listOf(settings(Settings.ACTION_WIFI_SETTINGS))
            "bluetooth" -> listOf(settings(Settings.ACTION_BLUETOOTH_SETTINGS))
            "location" -> listOf(settings(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            "mobile_data" -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 29) settings(Settings.Panel.ACTION_INTERNET_CONNECTIVITY) else null,
                settings(Settings.ACTION_DATA_ROAMING_SETTINGS), settings(Settings.ACTION_WIRELESS_SETTINGS)
            )
            "network" -> listOf(settings(Settings.ACTION_WIRELESS_SETTINGS))
            "airplane" -> listOf(settings(Settings.ACTION_AIRPLANE_MODE_SETTINGS))
            "battery" -> listOf(settings(Intent.ACTION_POWER_USAGE_SUMMARY), settings(Settings.ACTION_BATTERY_SAVER_SETTINGS))
            "battery_saver" -> listOf(settings(Settings.ACTION_BATTERY_SAVER_SETTINGS))
            "battery_optimization" -> listOf(settings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            "storage" -> listOf(settings(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
            "sound" -> listOf(settings(Settings.ACTION_SOUND_SETTINGS))
            "display" -> listOf(settings(Settings.ACTION_DISPLAY_SETTINGS))
            "date" -> listOf(settings(Settings.ACTION_DATE_SETTINGS))
            "security" -> listOf(settings(Settings.ACTION_SECURITY_SETTINGS))
            "accessibility" -> listOf(settings(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            "notification_access" -> listOf(settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            "dnd_access" -> listOf(settings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            "write_settings" -> listOf(settings(Settings.ACTION_MANAGE_WRITE_SETTINGS).setData(pkgUri(ctx.packageName)), settings(Settings.ACTION_MANAGE_WRITE_SETTINGS))
            "usage_access" -> listOf(settings(Settings.ACTION_USAGE_ACCESS_SETTINGS).setData(pkgUri(ctx.packageName)), settings(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            "developer" -> listOf(settings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            "about" -> listOf(settings(Settings.ACTION_DEVICE_INFO_SETTINGS))
            "app_permissions" -> listOf(settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(pkgUri(own)))
            "notifications" -> listOf(settings(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, own))
            else -> emptyList()
        }.map { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    }

    /** The launcher app named by package or by its label, or null. */
    fun appIntent(ctx: Context, what: String): Pair<Intent, String>? {
        val pm = ctx.packageManager
        val all = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).distinctBy { it.activityInfo.packageName }
        val hits = all.filter { it.activityInfo.packageName == what }.ifEmpty { all.filter { it.loadLabel(pm).toString().equals(what, ignoreCase = true) } }
        val r = hits.singleOrNull() ?: return null
        val i = pm.getLaunchIntentForPackage(r.activityInfo.packageName) ?: return null
        return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) to r.loadLabel(pm).toString()
    }

    /** Starts the first of [intents] the phone can open, with the app in front. */
    fun startNow(ctx: Context, intents: List<Intent>): Boolean {
        for (i in intents) {
            try { ctx.startActivity(i); return true } catch (_: ActivityNotFoundException) {} catch (_: SecurityException) {}
        }
        return false
    }

    /**
     * Opens [intents] if the app is in front (or the screen service can bring them to the front); else a notification waits for a tap.
     * [what]: a short name for the notification. The map is the answer.
     */
    suspend fun show(ctx: Context, node: String, what: String, intents: List<Intent>): Map<String, Any?> {
        if (intents.isEmpty()) return mapOf("opened" to false, "error" to "nothing to open")
        if (NotifyState.foreground) {
            return if (startNow(ctx, intents)) mapOf("opened" to true, "how" to "app in front")
            else mapOf("opened" to false, "error" to "this phone has no screen for it")
        }
        if (PhonePrefs.control(ctx) && ScreenService.connected && ScreenControl.bringToFront(ctx, intents)) {
            return mapOf("opened" to true, "how" to "brought to front by the accessibility service")
        }
        PhoneNotices.tapToOpen(ctx, node, what, intents.first())
        return mapOf(
            "opened" to false, "waiting_for_tap" to true,
            "note" to "the eGPT app is not in front and Android does not let it open screens from the background; a notification on the phone opens it when tapped"
        )
    }

    suspend fun open(ctx: Context, node: String, args: Map<String, Any?>): Outcome {
        val o = PhonePages.parse(args)
        if (o is PhonePages.Open.Err) return Outcome.err(o.message)
        if (o is PhonePages.Open.Page) {
            val data = show(ctx, node, o.id.replace('_', ' '), intents(ctx, o.id, o.pkg))
            return if (data["error"] != null) Outcome.err(data["error"].toString()) else Outcome.ok(data + ("page" to o.id), log = "open page ${o.id}")
        }
        val app = o as PhonePages.Open.App
        val (i, label) = appIntent(ctx, app.what) ?: return Outcome.err("no app with a launcher icon is called \"${app.what}\" (use its package name, or its exact name)")
        val data = show(ctx, node, label, listOf(i))
        return if (data["error"] != null) Outcome.err(data["error"].toString()) else Outcome.ok(data + ("app" to label), log = "open app $label")
    }

    private fun nextAlarm(ctx: Context): Long? = try {
        ctx.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime
    } catch (_: Exception) { null }

    suspend fun alarm(ctx: Context, node: String, args: Map<String, Any?>): Outcome {
        val (a, err) = PhoneAlarm.parse(args)
        if (a == null) return Outcome.err(err.orEmpty())
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, a.hour).putExtra(AlarmClock.EXTRA_MINUTES, a.minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (a.label.isNotEmpty()) i.putExtra(AlarmClock.EXTRA_MESSAGE, a.label)
        val hhmm = "%02d:%02d".format(a.hour, a.minute)
        val before = nextAlarm(ctx)
        val data = show(ctx, node, "alarm $hhmm", listOf(i)).toMutableMap()
        if (data["error"] != null) return Outcome.err(data["error"].toString())
        data["alarm"] = hhmm
        if (data["opened"] == true) {
            delay(1500)
            val after = nextAlarm(ctx)
            data["next_alarm_before_ms"] = before
            data["next_alarm_after_ms"] = after
            data["next_alarm_changed"] = after != before
            data["note"] = "the clock app was asked; whether it kept the alarm is read from the system's next alarm (it only changes if this one is the soonest)"
        }
        return Outcome.ok(data, log = "alarm $hhmm", notice = if (data["opened"] == true) "alarm $hhmm requested" else null)
    }
}
