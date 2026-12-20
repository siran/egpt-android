package app.egpt.android.notify

import android.content.Context

/** Process-wide view of what the user is looking at, used to suppress notifications for the open chat. */
object NotifyState {
    @Volatile var viewing: String? = null
    /** The plugin tab on screen, so its own pending count does not notify. */
    @Volatile var pluginViewing: String? = null
    @Volatile private var started = 0

    val foreground: Boolean get() = started > 0

    fun onStart() { started++ }
    fun onStop() { if (started > 0) started-- }
}

/** A node's health alerts silenced: the chat mute set, under a key no chat has. */
fun healthMuteKey(nodeId: String) = "$nodeId|health:alerts"

/** Persisted notification settings and the event-stream cursor. */
class NotifyPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("notify", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(v) {
            val e = prefs.edit().putBoolean("enabled", v)
            if (v && !enabled) e.putLong("enabledAt", System.currentTimeMillis())
            e.apply()
        }

    /** When notifications were last switched on; older messages are never announced. */
    val enabledAt: Long get() = prefs.getLong("enabledAt", 0L)

    fun cursor(node: String): String = prefs.getString("cursor.$node", "") ?: ""

    fun setCursor(node: String, v: String) = prefs.edit().putString("cursor.$node", v).apply()

    fun clearNode(node: String) {
        val e = prefs.edit().remove("cursor.$node")
        prefs.all.keys.filter { it.startsWith("health.$node.") }.forEach { e.remove(it) }
        e.apply()
    }

    /** Alert when a node or one of its networks goes down, and when it is back (default on). */
    var healthAlerts: Boolean
        get() = prefs.getBoolean("healthAlerts", true)
        set(v) = prefs.edit().putBoolean("healthAlerts", v).apply()

    /** When a node ("<id>.node") or one of its networks ("<id>.limb.<name>") was said down; 0: not said. Kept over restarts. */
    fun healthSince(key: String): Long = prefs.getLong("health.$key", 0L)

    fun setHealthSince(key: String, v: Long) =
        (if (v == 0L) prefs.edit().remove("health.$key") else prefs.edit().putLong("health.$key", v)).apply()

    /** Notify when background work finishes (default on). */
    var workDone: Boolean
        get() = prefs.getBoolean("workDone", true)
        set(v) = prefs.edit().putBoolean("workDone", v).apply()

    /** Show a quiet notification for running background work (default off). */
    var showRunning: Boolean
        get() = prefs.getBoolean("showRunning", false)
        set(v) = prefs.edit().putBoolean("showRunning", v).apply()

    val muted: Set<String> get() = prefs.getStringSet("muted", emptySet()) ?: emptySet()

    fun isMuted(chatId: String) = chatId in muted

    fun setMuted(chatId: String, mute: Boolean) {
        val s = muted.toMutableSet()
        if (mute) s.add(chatId) else s.remove(chatId)
        prefs.edit().putStringSet("muted", s).apply()
    }

    fun reset() = prefs.edit().clear().apply()
}
