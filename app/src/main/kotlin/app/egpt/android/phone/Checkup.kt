package app.egpt.android.phone

import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.location.LocationManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.storage.StorageManager
import android.provider.Settings
import app.egpt.android.call.CallTurnLog
import androidx.core.app.NotificationManagerCompat
import androidx.core.location.LocationManagerCompat
import java.time.LocalDate

/** Collects the facts of the phone for [PhoneChecks]. Blocking (storage and the camera photos may take a moment): call off the main thread. */
object Checkup {
    class Result(val facts: PhoneChecks.Facts, val camera: CameraDiagnosis.Report?, val lastCall: List<String>)

    private inline fun <T> safe(f: () -> T): T? = try { f() } catch (_: Exception) { null }

    /** [withCamera]: also run the camera-location check (the chat only when its own switch is on). */
    @Suppress("DEPRECATION")
    fun run(ctx: Context, withCamera: Boolean): Result {
        val cr = ctx.contentResolver
        val ssm = ctx.getSystemService(StorageStatsManager::class.java)
        val free = safe { ssm.getFreeBytes(StorageManager.UUID_DEFAULT) }
        val total = safe { ssm.getTotalBytes(StorageManager.UUID_DEFAULT) }

        val battery = safe {
            val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return@safe null
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            val cycles = if (Build.VERSION.SDK_INT >= 34) i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1) else -1
            PhoneChecks.Battery(
                level = if (level >= 0 && scale > 0) level * 100 / scale else null,
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
                health = when (i.getIntExtra(BatteryManager.EXTRA_HEALTH, 1)) {
                    BatteryManager.BATTERY_HEALTH_GOOD -> "good"
                    BatteryManager.BATTERY_HEALTH_OVERHEAT -> "overheat"
                    BatteryManager.BATTERY_HEALTH_DEAD -> "dead"
                    BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "over_voltage"
                    BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "failure"
                    BatteryManager.BATTERY_HEALTH_COLD -> "cold"
                    else -> null
                },
                tempC = if (temp != Int.MIN_VALUE) temp / 10.0 else null,
                cycles = if (cycles > 0) cycles else null
            )
        }

        val mem = safe { ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) } }

        val net = safe {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return@safe PhoneChecks.Net("none", null, false))
            val vpn = cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
            PhoneChecks.Net(
                type = when {
                    caps == null -> "none"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                    else -> "other"
                },
                validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                vpn = vpn
            )
        }

        val lm = ctx.getSystemService(LocationManager::class.java)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        fun global(name: String): Int? = safe { Settings.Global.getInt(cr, name) }

        val own = PhoneChecks.Own(
            notificationsAllowed = safe { NotificationManagerCompat.from(ctx).areNotificationsEnabled() },
            batteryExempt = safe { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) },
            mirrorOn = PhonePrefs.mirror(ctx),
            listenerGranted = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName),
            locationOn = PhonePrefs.location(ctx),
            locationPermission = granted(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION) || granted(ctx, android.Manifest.permission.ACCESS_COARSE_LOCATION),
            locationAlways = Build.VERSION.SDK_INT < 29 || granted(ctx, android.Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            cameraOn = PhonePrefs.camera(ctx),
            photoAccess = CameraCheck.imageAccess(ctx) != CameraDiagnosis.Access.NONE,
            photoLocation = Build.VERSION.SDK_INT < 29 || granted(ctx, android.Manifest.permission.ACCESS_MEDIA_LOCATION),
            usageAccess = AppsInfo.hasUsageAccess(ctx),
            writeSettings = Settings.System.canWrite(ctx),
            dndAccess = safe { nm.isNotificationPolicyAccessGranted } == true,
            screenService = ScreenService.connected
        )
        val camera = if (withCamera) safe { CameraCheck.run(ctx) } else null

        val facts = PhoneChecks.Facts(
            storageFree = free, storageTotal = total, battery = battery,
            ramAvail = mem?.availMem, ramTotal = mem?.totalMem, lowMemory = mem?.lowMemory,
            net = net,
            release = Build.VERSION.RELEASE.orEmpty(), sdk = Build.VERSION.SDK_INT, patch = Build.VERSION.SECURITY_PATCH,
            today = LocalDate.now(),
            locationOn = safe { LocationManagerCompat.isLocationEnabled(lm) },
            airplane = global(Settings.Global.AIRPLANE_MODE_ON)?.let { it == 1 },
            ringer = safe { PhoneControls.choiceOfRinger(ctx.getSystemService(AudioManager::class.java).ringerMode) },
            dnd = safe { PhoneControls.choiceOfFilter(nm.currentInterruptionFilter) },
            autoTime = global(Settings.Global.AUTO_TIME)?.let { it == 1 },
            screenLock = safe { ctx.getSystemService(KeyguardManager::class.java).isDeviceSecure },
            developerOptions = global(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)?.let { it == 1 },
            usbDebugging = global(Settings.Global.ADB_ENABLED)?.let { it == 1 },
            batterySaver = safe { ctx.getSystemService(PowerManager::class.java).isPowerSaveMode },
            own = own,
            camera = camera?.let { CameraDiagnosis.verdict(it) }
        )
        return Result(facts, camera, CallTurnLog.lines(ctx))
    }

    private fun granted(ctx: Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    /** The answer for a being: findings (problems first) and the main numbers. */
    fun json(r: Result, cameraSwitchOff: Boolean): Map<String, Any?> {
        val f = r.facts
        val findings = PhoneChecks.findings(f)
        fun mb(v: Long?) = v?.let { it / 1_048_576 }
        return buildMap<String, Any?> {
            put("device", mapOf("manufacturer" to Build.MANUFACTURER, "model" to Build.MODEL, "android" to f.release, "sdk" to f.sdk, "security_patch" to f.patch))
            put("summary", mapOf(
                "problems" to findings.count { it.level == PhoneChecks.Level.PROBLEM },
                "notices" to findings.count { it.level == PhoneChecks.Level.NOTICE }
            ))
            put("findings", findings.map { it.json() })
            put("last_call", r.lastCall)
            put("storage", mapOf("free_mb" to mb(f.storageFree), "total_mb" to mb(f.storageTotal)))
            put("battery", f.battery?.let { mapOf("level" to it.level, "charging" to it.charging, "health" to it.health, "temperature_c" to it.tempC, "cycles" to it.cycles) })
            put("ram", mapOf("free_mb" to mb(f.ramAvail), "total_mb" to mb(f.ramTotal), "low" to f.lowMemory))
            put("network", f.net?.let { mapOf("type" to it.type, "validated" to it.validated, "vpn" to it.vpn) })
            put("camera", if (r.camera != null) PhoneJson.toMap(CameraCheck.json(r.camera)) else mapOf("skipped" to if (cameraSwitchOff) "the camera switch is off on the phone" else "not run"))
        }
    }
}
