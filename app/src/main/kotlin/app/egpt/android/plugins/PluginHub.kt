package app.egpt.android.plugins

import app.egpt.android.ui.Lang
import app.egpt.android.R
import android.content.Context
import app.egpt.android.notify.Notifier
import app.egpt.android.notify.NotifyPrefs
import app.egpt.android.notify.NotifyState
import kotlinx.coroutines.flow.MutableSharedFlow
import org.json.JSONArray
import org.json.JSONObject

/** Process-wide meeting point of plugin events (from EventsService) and the UI; also the small prefs they need. */
object PluginHub {
    /** Emitted when the node says a plugin changed: the UI fetches the list again. */
    val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("plugins", Context.MODE_PRIVATE)

    /** The last list the node gave, so the tabs are there at launch before the network answers. */
    fun cached(c: Context): List<PluginInfo> = try {
        val a = JSONArray(prefs(c).getString("list", "[]"))
        (0 until a.length()).mapNotNull {
            val o = a.getJSONObject(it)
            PluginLogic.info(o.optString("name"), o.optString("title"), o.optInt("pending"), o.optBoolean("up"))
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun saveList(c: Context, list: List<PluginInfo>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("name", it.name).put("title", it.title).put("pending", it.pending).put("up", it.up)) }
        prefs(c).edit().putString("list", a.toString()).apply()
    }

    fun titleOf(c: Context, name: String): String = cached(c).firstOrNull { it.name == name }?.title ?: name

    /**
     * Notes the pending count of a plugin and posts "TITLE: N pending" when it went up. A refresh that finds
     * no earlier count only sets the baseline; an event with no earlier count counts from zero.
     */
    @Synchronized
    fun record(c: Context, nodeId: String, name: String, title: String, pending: Int, fromEvent: Boolean) {
        val p = prefs(c)
        val key = "pending.$name"
        val prev = if (p.contains(key)) p.getInt(key, 0) else if (fromEvent) 0 else null
        p.edit().putInt(key, pending).apply()
        if (pending <= 0) {
            Notifier.cancelPlugin(c, nodeId, name)
            return
        }
        val looking = NotifyState.foreground && NotifyState.pluginViewing == name
        if (PluginLogic.increased(prev, pending) && NotifyPrefs(c).enabled && !looking) {
            Notifier.showPlugin(c, nodeId, name, Lang.str(c, R.string.plugin_pending, title, pending))
        }
    }
}

/** The tab the user was on, kept across launches. */
object TabPrefs {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("ui", Context.MODE_PRIVATE)
    fun last(c: Context): String? = prefs(c).getString("tab", null)
    fun save(c: Context, tab: String) = prefs(c).edit().putString("tab", tab).apply()
}
