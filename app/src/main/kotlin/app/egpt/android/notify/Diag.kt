package app.egpt.android.notify

import android.content.Context
import android.os.Build
import app.egpt.android.net.ApiException
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Persisted service state, last error, event counters and a small log ring, so failures survive a crash. */
object Diag {
    private const val MAX_LINES = 50

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("diag", Context.MODE_PRIVATE)
    private fun logFile(c: Context) = File(c.applicationContext.filesDir, "service.log")
    private fun hms(ms: Long) = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ms))
    private fun hm(ms: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

    @Synchronized
    fun log(c: Context, msg: String) {
        try {
            val f = logFile(c)
            val lines = if (f.exists()) f.readLines() else emptyList()
            f.writeText((lines + "${hms(System.currentTimeMillis())} $msg").takeLast(MAX_LINES).joinToString("\n") + "\n")
        } catch (_: Exception) {
        }
    }

    fun lines(c: Context): List<String> = try { logFile(c).readLines() } catch (_: Exception) { emptyList() }

    /** state: starting | connected | reconnecting | stopped: <reason> */
    fun setState(c: Context, state: String, retryAt: Long = 0) {
        prefs(c).edit().putString("state", state).putLong("since", System.currentTimeMillis())
            .putLong("retryAt", retryAt).commit()
        log(c, "state -> $state" + if (retryAt > 0) " (retry in ${(retryAt - System.currentTimeMillis()) / 1000}s)" else "")
    }

    fun error(c: Context, where: String, t: Throwable? = null, msg: String? = null) {
        val what = when {
            t is ApiException -> "${t.javaClass.simpleName}: ${t.message}"
            t != null -> "${t.javaClass.name}: ${t.message}"
            else -> msg.orEmpty()
        }
        val line = "${hms(System.currentTimeMillis())} $where: $what"
        prefs(c).edit().putString("error", line).commit()
        log(c, "ERROR $where: $what")
    }

    fun event(c: Context, cursor: String) {
        val p = prefs(c)
        p.edit().putLong("lastEventAt", System.currentTimeMillis()).putString("lastCursor", cursor)
            .putInt("count", p.getInt("count", 0) + 1).apply()
    }

    fun resetCounters(c: Context) = prefs(c).edit().clear().apply()

    /** Multi-line status for the Node tab. `running` is whether the service object is alive in this process. */
    fun summary(c: Context, running: Boolean): String {
        val p = prefs(c)
        val state = p.getString("state", null)
        val since = p.getLong("since", 0)
        val now = System.currentTimeMillis()
        val st = when {
            state == null -> "not running"
            state.startsWith("stopped") -> state
            !running -> "not running (last: $state at ${hm(since)})"
            state == "connected" -> "connected since ${hm(since)}"
            state == "reconnecting" ->
                "reconnecting in ${((p.getLong("retryAt", 0) - now) / 1000).coerceAtLeast(0)}s"
            else -> state
        }
        val ev = p.getLong("lastEventAt", 0)
        return buildString {
            appendLine("Service: $st")
            appendLine("Last error: " + (p.getString("error", null) ?: "none"))
            appendLine(
                "Last event: " + if (ev > 0) "${hms(ev)}, cursor ${p.getString("lastCursor", "")}" else "none yet"
            )
            append("Events received: ${p.getInt("count", 0)}")
        }
    }

    fun report(c: Context, running: Boolean, appName: String, appCode: Long): String = buildString {
        appendLine("egpt-android $appName ($appCode)")
        appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine(Notifier.health(c))
        appendLine("Enabled: ${NotifyPrefs(c).enabled}, stored cursor: ${NotifyPrefs(c).cursor.ifBlank { "(none)" }}")
        appendLine(summary(c, running))
        appendLine("--- service log (last ${MAX_LINES}) ---")
        lines(c).forEach { appendLine(it) }
    }
}
