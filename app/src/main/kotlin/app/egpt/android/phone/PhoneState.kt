package app.egpt.android.phone

import android.content.Context
import app.egpt.android.data.Pairing
import app.egpt.android.data.PairingStore
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Per-capability switches (all off by default) and the notification-mirror app allowlist (empty by default). */
object PhonePrefs {
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("phone", Context.MODE_PRIVATE)

    fun mirror(c: Context) = p(c).getBoolean("mirror", false)
    fun battery(c: Context) = p(c).getBoolean("battery", false)
    fun location(c: Context) = p(c).getBoolean("location", false)
    fun camera(c: Context) = p(c).getBoolean("camera", false)

    /** checkup, apps, settings. */
    fun diagnostics(c: Context) = p(c).getBoolean("diagnostics", false)

    /** set, ring, open, alarm. */
    fun changes(c: Context) = p(c).getBoolean("changes", false)

    /** screen, act (and the switches of `set` that are done on the phone's screen). */
    fun control(c: Context) = p(c).getBoolean("control", false)

    const val SWITCHES = 7

    /** How many of the [SWITCHES] are on. */
    fun onCount(c: Context) = listOf(mirror(c), battery(c), location(c), camera(c), diagnostics(c), changes(c), control(c)).count { it }

    fun setDiagnostics(c: Context, on: Boolean) {
        p(c).edit().putBoolean("diagnostics", on).apply()
        PhoneLog.add(c, "switch", true, "diagnostics from the chat ${if (on) "on" else "off"}", "")
    }

    fun setChanges(c: Context, on: Boolean) {
        p(c).edit().putBoolean("changes", on).apply()
        if (!on) Ring.stop(c)
        PhoneLog.add(c, "switch", true, "changes from the chat ${if (on) "on" else "off"}", "")
    }

    fun setControl(c: Context, on: Boolean) {
        p(c).edit().putBoolean("control", on).apply()
        if (!on) ScreenControl.ended(c)
        PhoneLog.add(c, "switch", true, "full control from the chat ${if (on) "on" else "off"}", "")
    }

    /** Apps the screen capabilities refuse to look at or touch, besides this app itself. */
    fun excluded(c: Context): Set<String> = p(c).getStringSet("excluded", emptySet()) ?: emptySet()

    fun setExcluded(c: Context, pkg: String, on: Boolean) {
        val s = excluded(c).toMutableSet()
        if (on) s.add(pkg) else s.remove(pkg)
        p(c).edit().putStringSet("excluded", s).apply()
    }

    fun setCamera(c: Context, on: Boolean) {
        p(c).edit().putBoolean("camera", on).apply()
        PhoneLog.add(c, "switch", true, "camera check ${if (on) "on" else "off"}", "")
    }

    fun setMirror(c: Context, on: Boolean) {
        p(c).edit().putBoolean("mirror", on).apply()
        if (!on) PhoneQueue.clear(c)
        PhoneLog.add(c, "switch", true, "notification mirror ${if (on) "on" else "off"}", "")
    }

    fun setBattery(c: Context, on: Boolean) {
        p(c).edit().putBoolean("battery", on).apply()
        PhoneLog.add(c, "switch", true, "battery ${if (on) "on" else "off"}", "")
    }

    fun setLocation(c: Context, on: Boolean) {
        p(c).edit().putBoolean("location", on).apply()
        PhoneLog.add(c, "switch", true, "location ${if (on) "on" else "off"}", "")
    }

    fun allowed(c: Context): Set<String> = p(c).getStringSet("apps", emptySet()) ?: emptySet()

    fun setAllowed(c: Context, pkg: String, on: Boolean) {
        val s = allowed(c).toMutableSet()
        if (on) s.add(pkg) else s.remove(pkg)
        p(c).edit().putStringSet("apps", s).apply()
    }

    /** Every switch off, and whatever was waiting to be uploaded is discarded. */
    fun stopAll(c: Context) {
        p(c).edit().putBoolean("mirror", false).putBoolean("battery", false).putBoolean("location", false).putBoolean("camera", false)
            .putBoolean("diagnostics", false).putBoolean("changes", false).putBoolean("control", false).apply()
        Ring.stop(c)
        ScreenControl.ended(c)
        PhoneQueue.clear(c)
        PhoneLog.add(c, "stop all", true, "every capability switched off, upload queue cleared", "")
    }

    fun enabledCaps(c: Context): List<String> =
        listOfNotNull(if (mirror(c)) "notifications" else null, if (battery(c)) "battery" else null, if (location(c)) "location" else null, if (camera(c)) "camera" else null) +
            (if (diagnostics(c)) listOf("checkup", "apps", "settings") else emptyList()) +
            (if (changes(c)) listOf("set", "ring", "open", "alarm") else emptyList()) +
            (if (control(c)) listOf("screen", "act") else emptyList())
}

/** The node the phone talks to: the home node, or the first operator node if home is a guest node. Never a guest. */
object PhoneNode {
    fun target(c: Context): Pairing? =
        PairingStore(c).all().filter { !it.guest && (it.home || it.role.equals("operator", ignoreCase = true)) }
            .sortedByDescending { it.home }.firstOrNull()

    fun isTarget(c: Context, node: Pairing) = target(c)?.id == node.id

    /** Any of the operator's own nodes may ask the phone for a capability; guest nodes never. */
    fun isOperator(node: Pairing) = !node.guest && (node.home || node.role.equals("operator", ignoreCase = true))
}

data class PhoneEntry(val ts: Long, val cap: String, val ok: Boolean, val node: String, val detail: String, val count: Int = 1)

/** The last 100 requests and mirror uploads; identical consecutive failures collapse into one line. */
object PhoneLog {
    private const val MAX = 100
    val entries = MutableStateFlow<List<PhoneEntry>>(emptyList())
    @Volatile private var loaded = false

    private fun file(c: Context) = File(c.applicationContext.filesDir, "phone_log.json")

    @Synchronized
    private fun ensure(c: Context) {
        if (loaded) return
        loaded = true
        entries.value = try {
            val a = JSONArray(file(c).readText())
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                PhoneEntry(o.optLong("ts"), o.optString("cap"), o.optBoolean("ok"), o.optString("node"), o.optString("detail"), o.optInt("count", 1))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun load(c: Context) = ensure(c)

    @Synchronized
    fun add(c: Context, cap: String, ok: Boolean, detail: String, node: String) {
        ensure(c)
        val list = entries.value.toMutableList()
        val last = list.lastOrNull()
        if (last != null && !ok && !last.ok && last.cap == cap && last.detail == detail && last.node == node) {
            list[list.size - 1] = last.copy(ts = System.currentTimeMillis(), count = last.count + 1)
        } else {
            list.add(PhoneEntry(System.currentTimeMillis(), cap, ok, node, detail))
        }
        val kept = list.takeLast(MAX)
        entries.value = kept
        try {
            val a = JSONArray()
            kept.forEach { a.put(JSONObject().put("ts", it.ts).put("cap", it.cap).put("ok", it.ok).put("node", it.node).put("detail", it.detail).put("count", it.count)) }
            file(c).writeText(a.toString())
        } catch (_: Exception) {
        }
    }

    fun format(e: PhoneEntry): String {
        val t = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(e.ts))
        return "$t  ${e.cap}  ${if (e.ok) "ok" else "ERROR"}  ${e.node}  ${e.detail}" + if (e.count > 1) " (×${e.count})" else ""
    }
}

/** Mirrored notifications waiting for the node; kept across restarts, capped, dropped when the mirror is switched off. */
object PhoneQueue {
    private const val MAX = 500
    private fun file(c: Context) = File(c.applicationContext.filesDir, "phone_queue.json")

    @Synchronized
    private fun read(c: Context): JSONArray = try { JSONArray(file(c).readText()) } catch (_: Exception) { JSONArray() }

    @Synchronized
    private fun write(c: Context, a: JSONArray) { try { file(c).writeText(a.toString()) } catch (_: Exception) {} }

    @Synchronized
    fun add(c: Context, item: JSONObject) {
        val a = read(c)
        val out = JSONArray()
        val start = maxOf(0, a.length() + 1 - MAX)
        for (i in start until a.length()) out.put(a.get(i))
        out.put(item)
        write(c, out)
    }

    @Synchronized
    fun peek(c: Context, n: Int): JSONArray {
        val a = read(c)
        val out = JSONArray()
        for (i in 0 until minOf(n, a.length())) out.put(a.get(i))
        return out
    }

    @Synchronized
    fun drop(c: Context, n: Int) {
        val a = read(c)
        val out = JSONArray()
        for (i in n until a.length()) out.put(a.get(i))
        write(c, out)
    }

    @Synchronized
    fun size(c: Context) = read(c).length()

    @Synchronized
    fun clear(c: Context) = write(c, JSONArray())
}
