package app.egpt.android.plugins

import java.net.URI

/** One plugin tab the node offers. [pending] is only a number, never content. */
data class PluginInfo(val name: String, val title: String, val pending: Int, val up: Boolean)

/** Pure rules for plugin tabs; no Android types, so they are unit-tested on the JVM. */
object PluginLogic {
    const val TAB_PREFIX = "plugin:"

    /** One row of GET /app/plugins. Null when it has no name; a missing title falls back to the name. */
    fun info(name: String?, title: String?, pending: Int?, up: Boolean?): PluginInfo? {
        val n = name?.trim().orEmpty()
        if (n.isEmpty()) return null
        return PluginInfo(n, title?.trim().orEmpty().ifEmpty { n }, (pending ?: 0).coerceAtLeast(0), up ?: false)
    }

    /** True when the count went up from a known earlier value. */
    fun increased(prev: Int?, now: Int): Boolean = prev != null && now > prev

    fun pendingText(title: String, n: Int): String = "$title: $n pending"

    /** The plugin view stays on the node's plugin pages (PLUGIN_PATH) and nowhere else of the node. */
    fun insidePlugin(url: String, base: String): Boolean = try {
        val u = java.net.URI(url); val b = java.net.URI(base)
        u.scheme == b.scheme && u.host == b.host && u.port == b.port && (u.rawPath ?: "").startsWith(PLUGIN_PATH)
    } catch (_: Exception) { false }

    const val PLUGIN_PATH = "/app/p/"

    fun tabKey(name: String) = TAB_PREFIX + name

    /** The plugin name behind a tab key, or null for a built-in tab. */
    fun pluginOf(tab: String): String? = tab.removePrefix(TAB_PREFIX).takeIf { tab.startsWith(TAB_PREFIX) && it.isNotEmpty() }

    /** A tab saved under its old name (the Node tab is Settings now). */
    fun renamed(tab: String?): String? = if (tab == "Node") "Settings" else tab

    /** The tab to show: [tab] if it is a built-in or an existing plugin, else [default]. */
    fun validTab(saved: String?, builtIn: Collection<String>, plugins: Collection<String>, default: String): String {
        val tab = renamed(saved) ?: return default
        if (tab in builtIn) return tab
        val p = pluginOf(tab) ?: return default
        return if (p in plugins) tab else default
    }

    /** Base URL plus the path the node returned; null if the path could leave the node (another host). */
    fun fullUrl(base: String, path: String): String? {
        val p = path.trim()
        if (p.isEmpty() || p.contains("://") || p.startsWith("//") || p.contains('\\')) return null
        return base.trim().trimEnd('/') + if (p.startsWith("/")) p else "/$p"
    }

    /** The main-frame answers that mean the pass is gone or unknown. */
    fun passExpired(code: Int) = code == 401 || code == 404

    /** Schemes a link outside the node may be handed to the phone for. */
    fun externalAllowed(url: String): Boolean = try {
        URI(url).scheme?.lowercase() in setOf("http", "https", "mailto", "tel")
    } catch (e: Exception) {
        false
    }
}
