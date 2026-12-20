package app.egpt.android.notify

import android.content.Context
import android.os.Build
import app.egpt.android.data.PairingStore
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

    /** state: starting | connected | reconnecting | stopped: <reason>. A repeated state is not logged again. */
    fun setState(c: Context, state: String, retryAt: Long = 0, node: String = "service") {
        val p = prefs(c)
        val same = p.getString("$node.state", null) == state
        val e = p.edit().putLong("$node.retryAt", retryAt)
        if (!same) e.putString("$node.state", state).putLong("$node.since", System.currentTimeMillis())
        e.commit()
        if (!same) log(c, "[${tag(c, node)}] state -> $state")
    }

    /** A successful connection ends an error streak, so the next failure is logged afresh. */
    fun clearErrorStreak(c: Context, node: String) {
        prefs(c).edit().remove("$node.errSig").remove("$node.errCount").apply()
    }

    @Synchronized
    private fun collapseLast(c: Context, text: String, n: Int) {
        try {
            val f = logFile(c)
            val lines = (if (f.exists()) f.readLines() else emptyList()).toMutableList()
            val idx = lines.indexOfLast { it.contains(text) }
            val line = "${hms(System.currentTimeMillis())} $text (same error \u00d7$n)"
            if (idx < 0) lines.add(line) else lines[idx] = line
            f.writeText(lines.takeLast(MAX_LINES).joinToString("\n") + "\n")
        } catch (_: Exception) {
        }
    }

    fun error(c: Context, where: String, t: Throwable? = null, msg: String? = null, node: String = "service") {
        val what = when {
            t is ApiException -> "${t.javaClass.simpleName}: ${t.message}"
            t != null -> "${t.javaClass.name}: ${t.message}"
            else -> msg.orEmpty()
        }
        val sig = "$where: $what"
        val p = prefs(c)
        val now = System.currentTimeMillis()
        val text = "[${tag(c, node)}] ERROR $sig"
        if (p.getString("$node.errSig", null) == sig) {
            val n = p.getInt("$node.errCount", 1) + 1
            p.edit().putInt("$node.errCount", n).putString("$node.error", "${hms(now)} $sig (same error \u00d7$n)").commit()
            collapseLast(c, text, n)
        } else {
            p.edit().putString("$node.errSig", sig).putInt("$node.errCount", 1).putString("$node.error", "${hms(now)} $sig").commit()
            log(c, text)
        }
    }

    /** Main-frame load state of a node's WebView (session, load, size, errors). */
    fun setWeb(c: Context, text: String, node: String) {
        prefs(c).edit().putString("$node.web", "${hms(System.currentTimeMillis())} $text").apply()
        log(c, "[${tag(c, node)}] web: $text")
    }

    fun event(c: Context, cursor: String, node: String = "service") {
        val p = prefs(c)
        p.edit().putLong("$node.lastEventAt", System.currentTimeMillis()).putString("$node.lastCursor", cursor)
            .putInt("$node.count", p.getInt("$node.count", 0) + 1).apply()
    }

    fun resetNode(c: Context, node: String) {
        val p = prefs(c)
        val e = p.edit()
        p.all.keys.filter { it.startsWith("$node.") }.forEach { e.remove(it) }
        e.apply()
    }

    private fun tag(c: Context, node: String): String =
        if (node == "service") "service" else (PairingStore(c).get(node)?.nodeName?.ifBlank { null } ?: node.take(6))

    /** Multi-line status for the Settings tab. `running` is whether the service object is alive in this process. */
    fun summary(c: Context, running: Boolean, node: String = "service"): String {
        val p = prefs(c)
        val state = p.getString("$node.state", null)
        val since = p.getLong("$node.since", 0)
        val now = System.currentTimeMillis()
        val st = when {
            state == null -> "not running"
            state.startsWith("stopped") -> state
            !running -> "not running (last: $state at ${hm(since)})"
            state == "connected" -> "connected since ${hm(since)}"
            state == "reconnecting" ->
                "reconnecting in ${((p.getLong("$node.retryAt", 0) - now) / 1000).coerceAtLeast(0)}s"
            else -> state
        }
        val ev = p.getLong("$node.lastEventAt", 0)
        return buildString {
            appendLine("Service: $st")
            appendLine("Last error: " + (p.getString("$node.error", null) ?: "none"))
            p.getString("$node.web", null)?.let { appendLine("Web: $it") }
            appendLine(
                "Last event: " + if (ev > 0) "${hms(ev)}, cursor ${p.getString("$node.lastCursor", "")}" else "none yet"
            )
            append("Events received: ${p.getInt("$node.count", 0)}")
        }
    }

    fun report(c: Context, running: Boolean, appName: String, appCode: Long): String = buildString {
        appendLine("egpt-android $appName ($appCode)")
        appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine(Notifier.health(c))
        appendLine("Enabled: ${NotifyPrefs(c).enabled}")
        appendLine("[service]")
        appendLine(summary(c, running))
        PairingStore(c).all().forEach {
            appendLine("[node ${it.nodeName.ifBlank { it.id.take(6) }}${if (it.home) " (home)" else ""}, notify=${it.notify}, cursor=${NotifyPrefs(c).cursor(it.id).ifBlank { "(none)" }}]")
            appendLine(summary(c, running, it.id))
        }
        appendLine("--- service log (last ${MAX_LINES}) ---")
        lines(c).forEach { appendLine(it) }
    }
}
