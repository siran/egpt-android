package app.egpt.android.phone

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.view.accessibility.AccessibilityManager
import androidx.core.app.NotificationManagerCompat
import java.io.File

/** The installed apps with a launcher entry (visible through <queries>), their size, use, permissions and roles. Blocking. */
object AppsInfo {
    class Collected(val apps: List<AppsLogic.App>, val usageAccess: Boolean, val otherWithRoles: List<Map<String, Any?>>)

    @Suppress("DEPRECATION")
    fun hasUsageAccess(ctx: Context): Boolean = try {
        ctx.getSystemService(AppOpsManager::class.java)
            .checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (_: Exception) {
        false
    }

    private const val DAY = 86_400_000L

    private fun roles(ctx: Context): Map<String, Set<String>> {
        val out = HashMap<String, MutableSet<String>>()
        fun add(pkg: String?, role: String) { if (!pkg.isNullOrEmpty()) out.getOrPut(pkg) { HashSet() }.add(role) }
        try {
            ctx.getSystemService(AccessibilityManager::class.java)
                .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .forEach { add(it.resolveInfo?.serviceInfo?.packageName, "accessibility") }
        } catch (_: Exception) {}
        try { NotificationManagerCompat.getEnabledListenerPackages(ctx).forEach { add(it, "notification_listener") } } catch (_: Exception) {}
        try { ctx.getSystemService(DevicePolicyManager::class.java).activeAdmins?.forEach { add(it.packageName, "device_admin") } } catch (_: Exception) {}
        return out
    }

    fun collect(ctx: Context): Collected {
        val pm = ctx.packageManager
        val access = hasUsageAccess(ctx)
        val now = System.currentTimeMillis()
        val launcher = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .distinctBy { it.activityInfo.packageName }
        val roleMap = roles(ctx)
        val ssm = ctx.getSystemService(StorageStatsManager::class.java)
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val week = if (access) try { usm.queryAndAggregateUsageStats(now - 7 * DAY, now) } catch (_: Exception) { null } else null
        val long = if (access) try { usm.queryAndAggregateUsageStats(now - 180 * DAY, now) } catch (_: Exception) { null } else null
        fun has(p: String, pkg: String) = pm.checkPermission(p, pkg) == PackageManager.PERMISSION_GRANTED

        val apps = launcher.map { r ->
            val pkg = r.activityInfo.packageName
            val ai = r.activityInfo.applicationInfo
            var size: Long? = null
            var apkOnly = false
            if (access) size = try {
                val s = ssm.queryStatsForPackage(ai.storageUuid, pkg, Process.myUserHandle())
                s.appBytes + s.dataBytes
            } catch (_: Exception) { null }
            if (size == null) {
                size = try { (listOf(ai.sourceDir) + (ai.splitSourceDirs ?: emptyArray())).sumOf { File(it).length() } } catch (_: Exception) { null }
                apkOnly = size != null
            }
            val perms = buildSet {
                if (has(Manifest.permission.ACCESS_FINE_LOCATION, pkg) || has(Manifest.permission.ACCESS_COARSE_LOCATION, pkg)) add("location")
                if (has(Manifest.permission.ACCESS_BACKGROUND_LOCATION, pkg)) add("background_location")
                if (has(Manifest.permission.CAMERA, pkg)) add("camera")
                if (has(Manifest.permission.RECORD_AUDIO, pkg)) add("microphone")
                if (has(Manifest.permission.READ_CONTACTS, pkg)) add("contacts")
                if (has(Manifest.permission.READ_SMS, pkg) || has(Manifest.permission.SEND_SMS, pkg)) add("sms")
            }
            AppsLogic.App(
                pkg = pkg, label = r.loadLabel(pm).toString(), sizeBytes = size, sizeIsApkOnly = apkOnly,
                lastUsed = if (access) maxOf(week?.get(pkg)?.lastTimeUsed ?: 0L, long?.get(pkg)?.lastTimeUsed ?: 0L) else null,
                screenMs7d = if (access) week?.get(pkg)?.totalTimeInForeground ?: 0L else null,
                permissions = perms, roles = roleMap[pkg].orEmpty()
            )
        }
        val shown = apps.map { it.pkg }.toSet()
        val other = roleMap.filterKeys { it !in shown && it != ctx.packageName }
            .map { (p, r) -> mapOf("package" to p, "roles" to r.sorted()) }
        return Collected(apps, access, other)
    }

    /** The answer for a being, or an error text. */
    fun answer(ctx: Context, args: Map<String, Any?>): Pair<Map<String, Any?>?, String?> {
        val (q, err) = AppsLogic.parse(args)
        if (q == null) return null to err
        val c = collect(ctx)
        val missing = if (c.usageAccess) emptyList<String>() else listOf(
            "usage_access: without it sizes are the package file only, and last use and 7-day screen time are not known; the user grants it in Settings > Usage access (page usage_access)"
        )
        val head = mapOf<String, Any?>(
            "sort" to q.sort, "permission" to q.filter, "installed_with_launcher" to c.apps.size,
            "missing" to missing,
            "other_with_roles" to c.otherWithRoles.take(20),
            "note" to "permissions are those granted now; roles are enabled accessibility services, notification listeners and device admins"
        )
        return AppsLogic.answer(head, AppsLogic.select(c.apps, q, ctx.packageName), System.currentTimeMillis()) to null
    }
}
