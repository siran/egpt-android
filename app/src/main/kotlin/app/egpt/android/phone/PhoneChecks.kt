package app.egpt.android.phone

import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/** Pure part of the phone checkup: the facts found, and the findings drawn from them. No names, addresses, serials or coordinates. */
object PhoneChecks {
    enum class Level { OK, NOTICE, PROBLEM }

    /** [code] names the sentence (see [TEXT] and the `chk_*` strings); [args] fill its placeholders; [fix] is a [PhonePages] id. */
    data class Finding(val id: String, val code: String, val level: Level, val args: List<String>, val fix: String?) {
        val text: String get() = TEXT.getValue(code).format(*args.toTypedArray())
        fun json(): Map<String, Any?> = buildMap<String, Any?> {
            put("id", id); put("level", level.name.lowercase()); put("text", text)
            fix?.let { put("fix_page", it) }
        }
    }

    data class Battery(val level: Int?, val charging: Boolean?, val health: String?, val tempC: Double?, val cycles: Int?)

    /** [type]: wifi, cellular, ethernet, other or none. */
    data class Net(val type: String?, val validated: Boolean?, val vpn: Boolean?)

    /** The app's own state, with the switches that decide what it needs. */
    data class Own(
        val notificationsAllowed: Boolean?,
        val batteryExempt: Boolean?,
        val mirrorOn: Boolean, val listenerGranted: Boolean,
        val locationOn: Boolean, val locationPermission: Boolean, val locationAlways: Boolean,
        val cameraOn: Boolean, val photoAccess: Boolean, val photoLocation: Boolean,
        val usageAccess: Boolean, val writeSettings: Boolean, val dndAccess: Boolean, val screenService: Boolean
    )

    data class Facts(
        val storageFree: Long?, val storageTotal: Long?,
        val battery: Battery?,
        val ramAvail: Long?, val ramTotal: Long?, val lowMemory: Boolean?,
        val net: Net?,
        val release: String, val sdk: Int, val patch: String?, val today: LocalDate,
        val locationOn: Boolean?, val airplane: Boolean?,
        val ringer: String?, val dnd: String?,
        val autoTime: Boolean?, val screenLock: Boolean?,
        val developerOptions: Boolean?, val usbDebugging: Boolean?, val batterySaver: Boolean?,
        val own: Own,
        val camera: CameraDiagnosis.Verdict?
    )

    private const val GIB = 1024L * 1024 * 1024

    val TEXT: Map<String, String> = linkedMapOf(
        "storage.critical" to "Storage is almost full: %s free of %s.",
        "storage.low" to "Storage is getting full: %s free of %s.",
        "storage.ok" to "Storage is fine: %s free of %s.",
        "battery.critical" to "Battery is at %s%% and not charging.",
        "battery.low" to "Battery is low: %s%% and not charging.",
        "battery.ok" to "Battery is at %s%%.",
        "battery_health.bad" to "The battery reports its health as %s.",
        "battery_health.cold" to "The battery reports being cold, which can lower the charge shown.",
        "battery_health.ok" to "Battery health is good.",
        "battery_temp.hot" to "The battery is hot: %s °C.",
        "battery_temp.warm" to "The battery is warm: %s °C.",
        "battery_temp.ok" to "Battery temperature is normal: %s °C.",
        "battery_cycles.high" to "The battery has gone through %s charge cycles.",
        "battery_cycles.ok" to "The battery has gone through %s charge cycles.",
        "ram.low" to "Memory is short: the system reports low memory (%s MB free of %s MB).",
        "ram.ok" to "Memory is fine: %s MB free of %s MB.",
        "network.none" to "The phone has no network connection.",
        "network.unvalidated" to "Connected by %s, but Android found no working internet through it.",
        "network.ok" to "Connected by %s with working internet.",
        "vpn.on" to "A VPN is on.",
        "android.ok" to "Android %s (API %s).",
        "patch.old" to "The security patch is %s, %s days old: updates are overdue.",
        "patch.aging" to "The security patch is %s, %s days old.",
        "patch.ok" to "The security patch is %s, %s days old.",
        "location.off" to "Device location is off, so apps cannot find the phone's position.",
        "location.ok" to "Device location is on.",
        "airplane.on" to "Airplane mode is on: no mobile or Wi-Fi radios.",
        "ringer.quiet" to "The ringer is %s: calls and notifications will not ring.",
        "ringer.ok" to "The ringer is on.",
        "dnd.on" to "Do Not Disturb is on (%s).",
        "auto_time.off" to "Automatic date and time is off; the clock can drift.",
        "auto_time.ok" to "Automatic date and time is on.",
        "screen_lock.off" to "No screen lock is set: anyone who holds the phone can use it.",
        "screen_lock.ok" to "A screen lock is set.",
        "developer.on" to "Developer options are on.",
        "developer.off" to "Developer options look off (Android may report off to ordinary apps).",
        "usb_debugging.on" to "USB debugging is on.",
        "battery_saver.on" to "Battery saver is on: background work is limited.",
        "own_notifications.off" to "Notifications from this app are blocked.",
        "own_battery.limited" to "This app is not exempt from battery optimisation, so Android may stop its background work.",
        "own_missing.some" to "This app lacks what some switches need: %s.",
        "own_access.some" to "Not granted yet (each is optional): %s.",
        "camera.problem" to "Camera location check: %s",
        "camera.notice" to "Camera location check: %s",
        "camera.ok" to "Camera location check: %s"
    )

    private fun f(id: String, code: String, level: Level, fix: String? = null, vararg args: String) =
        Finding(id, code, level, args.toList(), fix)

    fun patchAgeDays(patch: String?, today: LocalDate): Long? {
        val d = try { LocalDate.parse(patch ?: return null) } catch (_: DateTimeParseException) { return null }
        return ChronoUnit.DAYS.between(d, today)
    }

    private fun gib(b: Long) = String.format(java.util.Locale.ROOT, "%.1f GB", b / GIB.toDouble())

    private fun missing(o: Own): List<String> = buildList {
        if (o.mirrorOn && !o.listenerGranted) add("notification access")
        if (o.locationOn && !o.locationPermission) add("location")
        if (o.locationOn && o.locationPermission && !o.locationAlways) add("location all the time")
        if (o.cameraOn && !o.photoAccess) add("photos")
        if (o.cameraOn && !o.photoLocation) add("photo location")
    }

    private fun notGranted(o: Own): List<String> = buildList {
        if (!o.usageAccess) add("usage access")
        if (!o.writeSettings) add("modify system settings")
        if (!o.dndAccess) add("Do Not Disturb access")
        if (!o.screenService) add("accessibility service")
    }

    fun cameraLevel(v: CameraDiagnosis.Verdict) = when (v) {
        CameraDiagnosis.Verdict.PHOTOS_HAVE_GPS -> Level.OK
        CameraDiagnosis.Verdict.LOCATION_OFF, CameraDiagnosis.Verdict.CAMERA_NO_PERMISSION,
        CameraDiagnosis.Verdict.LAST_PHOTO_NO_GPS, CameraDiagnosis.Verdict.NO_CAMERA_APP -> Level.PROBLEM
        else -> Level.NOTICE
    }

    private fun cameraFix(v: CameraDiagnosis.Verdict) = when (v) {
        CameraDiagnosis.Verdict.LOCATION_OFF -> "location"
        CameraDiagnosis.Verdict.NO_PHOTO_ACCESS, CameraDiagnosis.Verdict.ORIGINALS_UNREADABLE -> "app_permissions"
        else -> null
    }

    /** Every finding the facts support, problems first, then notices, then what is fine. */
    fun findings(x: Facts): List<Finding> {
        val out = ArrayList<Finding>()
        if (x.storageFree != null && x.storageTotal != null && x.storageTotal > 0) {
            val pct = x.storageFree * 100.0 / x.storageTotal
            val (code, lvl) = when {
                pct < 5 || x.storageFree < GIB -> "storage.critical" to Level.PROBLEM
                pct < 15 -> "storage.low" to Level.NOTICE
                else -> "storage.ok" to Level.OK
            }
            out += f("storage", code, lvl, if (lvl == Level.OK) null else "storage", gib(x.storageFree), gib(x.storageTotal))
        }
        x.battery?.let { b ->
            if (b.level != null && b.level >= 0) {
                val on = b.charging == true
                val (code, lvl) = when {
                    !on && b.level <= 5 -> "battery.critical" to Level.PROBLEM
                    !on && b.level <= 15 -> "battery.low" to Level.NOTICE
                    else -> "battery.ok" to Level.OK
                }
                out += f("battery", code, lvl, if (lvl == Level.OK) null else "battery", b.level.toString())
            }
            when (b.health) {
                "good" -> out += f("battery_health", "battery_health.ok", Level.OK)
                "cold" -> out += f("battery_health", "battery_health.cold", Level.NOTICE)
                "overheat", "dead", "over_voltage", "failure" ->
                    out += f("battery_health", "battery_health.bad", Level.PROBLEM, "battery", (b.health ?: "").replace('_', ' '))
            }
            b.tempC?.let { t ->
                val (code, lvl) = when { t >= 50 -> "battery_temp.hot" to Level.PROBLEM; t >= 42 -> "battery_temp.warm" to Level.NOTICE; else -> "battery_temp.ok" to Level.OK }
                out += f("battery_temp", code, lvl, null, String.format(java.util.Locale.ROOT, "%.1f", t))
            }
            b.cycles?.takeIf { it > 0 }?.let { out += f("battery_cycles", if (it >= 1500) "battery_cycles.high" else "battery_cycles.ok", if (it >= 1500) Level.NOTICE else Level.OK, null, it.toString()) }
        }
        if (x.ramAvail != null && x.ramTotal != null) {
            val mb = { v: Long -> (v / (1024 * 1024)).toString() }
            out += if (x.lowMemory == true) f("ram", "ram.low", Level.NOTICE, null, mb(x.ramAvail), mb(x.ramTotal))
            else f("ram", "ram.ok", Level.OK, null, mb(x.ramAvail), mb(x.ramTotal))
        }
        x.net?.let { n ->
            when {
                n.type == "none" -> out += f("network", "network.none", Level.PROBLEM, "wifi")
                n.validated == false -> out += f("network", "network.unvalidated", Level.PROBLEM, "network", n.type ?: "?")
                else -> out += f("network", "network.ok", Level.OK, null, n.type ?: "?")
            }
            if (n.vpn == true) out += f("vpn", "vpn.on", Level.OK)
        }
        out += f("android", "android.ok", Level.OK, null, x.release, x.sdk.toString())
        patchAgeDays(x.patch, x.today)?.let { age ->
            val (code, lvl) = when { age > 240 -> "patch.old" to Level.PROBLEM; age > 120 -> "patch.aging" to Level.NOTICE; else -> "patch.ok" to Level.OK }
            out += f("security_patch", code, lvl, if (lvl == Level.OK) null else "about", x.patch!!, age.toString())
        }
        x.locationOn?.let { out += if (it) f("location", "location.ok", Level.OK) else f("location", "location.off", Level.NOTICE, "location") }
        if (x.airplane == true) out += f("airplane", "airplane.on", Level.PROBLEM, "airplane")
        x.ringer?.let { out += if (it == "normal") f("ringer", "ringer.ok", Level.OK) else f("ringer", "ringer.quiet", Level.NOTICE, "sound", it) }
        if (x.dnd != null && x.dnd != "off") out += f("dnd", "dnd.on", Level.NOTICE, "sound", x.dnd)
        x.autoTime?.let { out += if (it) f("auto_time", "auto_time.ok", Level.OK) else f("auto_time", "auto_time.off", Level.NOTICE, "date") }
        x.screenLock?.let { out += if (it) f("screen_lock", "screen_lock.ok", Level.OK) else f("screen_lock", "screen_lock.off", Level.PROBLEM, "security") }
        x.developerOptions?.let { out += if (it) f("developer", "developer.on", Level.NOTICE, "developer") else f("developer", "developer.off", Level.OK) }
        if (x.usbDebugging == true) out += f("usb_debugging", "usb_debugging.on", Level.NOTICE, "developer")
        if (x.batterySaver == true) out += f("battery_saver", "battery_saver.on", Level.NOTICE, "battery_saver")
        if (x.own.notificationsAllowed == false) out += f("own_notifications", "own_notifications.off", Level.NOTICE, "notifications")
        if (x.own.batteryExempt == false) out += f("own_battery", "own_battery.limited", Level.NOTICE, "battery_optimization")
        missing(x.own).takeIf { it.isNotEmpty() }?.let { out += f("own_missing", "own_missing.some", Level.NOTICE, "app_permissions", it.joinToString(", ")) }
        val ng = notGranted(x.own)
        if (ng.isNotEmpty()) {
            val fix = when {
                !x.own.usageAccess -> "usage_access"
                !x.own.writeSettings -> "write_settings"
                !x.own.dndAccess -> "dnd_access"
                else -> "accessibility"
            }
            out += f("own_access", "own_access.some", Level.NOTICE, fix, ng.joinToString(", "))
        }
        x.camera?.let { v ->
            val lvl = cameraLevel(v)
            out += f("camera", "camera.${lvl.name.lowercase()}", lvl, cameraFix(v), CameraDiagnosis.summary(v))
        }
        return out.sortedByDescending { it.level.ordinal }
    }
}
