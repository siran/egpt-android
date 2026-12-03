package app.egpt.android.data

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records uncaught exceptions to a file and tracks repeated crashes at startup.
 * Two startup crashes in a row with the same signature put the next launch in safe mode.
 */
object CrashLog {
    private const val STARTUP_WINDOW_MS = 15_000L
    private val processStart = System.currentTimeMillis()

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("crash", Context.MODE_PRIVATE)
    private fun file(c: Context) = File(c.applicationContext.filesDir, "last_crash.txt")

    fun install(app: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try { record(app, thread, e) } catch (_: Throwable) {}
            previous?.uncaughtException(thread, e)
        }
    }

    private fun versionOf(c: Context): String = try {
        val i = c.packageManager.getPackageInfo(c.packageName, 0)
        "${i.versionName} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(i)})"
    } catch (_: Throwable) {
        "unknown"
    }

    private fun record(c: Context, thread: Thread, e: Throwable) {
        val now = System.currentTimeMillis()
        val trace = Log.getStackTraceString(e)
        val text = buildString {
            appendLine("egpt-android ${versionOf(c)}")
            appendLine(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(now)))
            appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Thread: ${thread.name}, ${(now - processStart) / 1000}s after process start")
            appendLine()
            append(trace)
        }
        file(c).writeText(text)
        val p = prefs(c)
        if (now - processStart < STARTUP_WINDOW_MS) {
            val sig = e.javaClass.name + "@" + (e.stackTrace.firstOrNull()?.toString() ?: "")
            val same = p.getString("sig", null) == sig
            p.edit().putString("sig", sig).putInt("count", if (same) p.getInt("count", 0) + 1 else 1).commit()
        } else {
            p.edit().putInt("count", 0).remove("sig").commit()
        }
    }

    /** The trace of the last crash, if the user has not dismissed it yet. */
    fun pending(c: Context): String? = try { file(c).takeIf { it.exists() }?.readText() } catch (_: Throwable) { null }

    fun dismiss(c: Context) { try { file(c).delete() } catch (_: Throwable) {} }

    fun safeMode(c: Context): Boolean = prefs(c).getInt("count", 0) >= 2

    /** Called once the UI has been up for a few seconds: the startup crash streak is over. */
    fun markStarted(c: Context) = prefs(c).edit().putInt("count", 0).remove("sig").apply()

    fun resetSafeMode(c: Context) = markStarted(c)
}
