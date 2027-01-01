package app.egpt.android.notify

import app.egpt.android.ui.Lang
import app.egpt.android.R
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import app.egpt.android.data.Pairing
import app.egpt.android.data.NotesSync
import app.egpt.android.phone.PhoneNode
import app.egpt.android.phone.PhoneRequests
import app.egpt.android.phone.PhoneUpload
import app.egpt.android.data.PairingStore
import app.egpt.android.net.HealthJudge
import app.egpt.android.net.NodeApi
import app.egpt.android.net.describeError
import app.egpt.android.net.parseMessage
import app.egpt.android.plugins.PluginHub
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import org.json.JSONObject

/** Holds the node's /app/events stream open and turns messages into notifications. */
class EventsService : Service() {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, t ->
            Diag.error(this, "service coroutine", t)
            Diag.setState(this, "stopped: crashed (${t.javaClass.simpleName})")
        }
    )
    private val kicks = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    private val jobs = HashMap<String, Pair<String, Job>>()
    private val currents = java.util.concurrent.ConcurrentHashMap<String, EventSource>()
    private val judges = java.util.concurrent.ConcurrentHashMap<String, HealthJudge>()
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private var title = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Diag.log(this, "service onCreate")
    }

    private fun statusNotification(text: String): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, EventsService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, app.egpt.android.MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CH_CONNECTION)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(Lang.str(this, R.string.connected_to, title.ifBlank { Lang.str(this, R.string.your_node) }))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .addAction(0, Lang.str(this, R.string.stop), stop)
            .build()
    }

    private fun foreground(text: String) {
        val type = when {
            Build.VERSION.SDK_INT >= 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
            Build.VERSION.SDK_INT >= 29 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            else -> 0
        }
        ServiceCompat.startForeground(this, FG_ID, statusNotification(text), type)
    }

    private fun updateStatus(text: String) {
        try { NotificationManagerCompat.from(this).notify(FG_ID, statusNotification(text)) } catch (_: SecurityException) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Diag.log(this, "onStartCommand action=${intent?.action} startId=$startId")
        try { Notifier.ensureChannels(this) } catch (t: Throwable) { Diag.error(this, "create channels", t) }
        if (intent?.action == ACTION_STOP) {
            NotifyPrefs(this).enabled = false
            Diag.setState(this, "stopped: Stop button")
            running = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val nodes = try { PairingStore(this).all().filter { it.notify } } catch (t: Throwable) { Diag.error(this, "load nodes", t); emptyList() }
        title = nodes.joinToString(", ") { it.nodeName.ifBlank { Lang.str(this, R.string.node_default) } }
        try {
            foreground(Lang.str(this, R.string.connecting))
        } catch (t: Throwable) {
            Diag.error(this, "startForeground", t)
            Diag.setState(this, "stopped: startForeground failed (${t.javaClass.simpleName})")
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        if (nodes.isEmpty()) {
            Diag.setState(this, "stopped: no node has notifications on")
            running = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        reconcile(nodes)
        if (netCallback == null) watchNetwork()
        return START_STICKY
    }

    /** One stream per enabled node: start new ones, restart changed ones, drop the rest. */
    private fun reconcile(nodes: List<Pairing>) = synchronized(jobs) {
        jobs.entries.toList().forEach { (id, v) ->
            val n = nodes.firstOrNull { it.id == id }
            if (n == null || v.first != n.url + n.token) {
                v.second.cancel()
                currents.remove(id)?.cancel()
                jobs.remove(id)
                if (n == null) Diag.setState(this, "stopped: notifications off for this node", node = id)
            }
        }
        nodes.forEach { n ->
            if (n.id !in jobs) {
                Diag.setState(this, "starting", node = n.id)
                jobs[n.id] = (n.url + n.token) to scope.launch { stream(n) }
            }
        }
    }

    private fun nodeEnded(id: String) {
        val empty = synchronized(jobs) { jobs.remove(id); jobs.isEmpty() }
        if (empty) {
            running = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun watchNetwork() {
        try {
            val cm = getSystemService(ConnectivityManager::class.java)
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Diag.log(this@EventsService, "network available, reconnecting")
                    judges.values.forEach { synchronized(it) { it.onNetworkChange() } }
                    currents.values.forEach { it.cancel() }
                    kicks.tryEmit(Unit)
                }
            }
            netCallback = cb
            cm.registerDefaultNetworkCallback(cb)
        } catch (t: Throwable) {
            Diag.error(this, "network callback", t)
        }
    }

    private suspend fun stream(node: Pairing) {
        val prefs = NotifyPrefs(this)
        val id = node.id
        val api = NodeApi(node.url, node.token)
        var backoff = 1000L
        var quiet = false
        var usePhone = PhoneNode.isOperator(node)
        var usePlugins = node.home && !node.guest
        var useNotes = !node.guest && (node.home || node.role.equals("operator", ignoreCase = true))
        var useHealth = PhoneNode.isOperator(node)
        var useSeen = PhoneNode.isOperator(node)
        var catchUp: Job? = null
        val judge = judges.getOrPut(id) { HealthJudge(prefs.healthSince("$id.node")) }
        while (scope.isActive) {
            val closed = CompletableDeferred<Int>()
            try {
                if (!quiet) Diag.log(this, "[${node.nodeName}] connecting, since=${prefs.cursor(id).ifBlank { "(none)" }}")
                val es = api.openEvents(prefs.cursor(id), notes = useNotes, phone = usePhone, plugins = usePlugins, health = useHealth, seen = useSeen, listener = object : EventSourceListener() {
                    override fun onOpen(eventSource: EventSource, response: Response) {
                        backoff = 1000L
                        quiet = false
                        Diag.clearErrorStreak(this@EventsService, id)
                        healthNode(node, prefs, judge, opened = true)
                        if (prefs.cursor(id).isBlank()) {
                            response.header("X-Egpt-Cursor")?.trim()?.takeIf { it.isNotEmpty() }?.let { prefs.setCursor(id, it) }
                        }
                        Diag.setState(this@EventsService, "connected", node = id)
                        scope.launch { try { app.egpt.android.data.OutboxSender.flush(this@EventsService, node) } catch (_: Exception) {} }
                        if (PhoneNode.isTarget(this@EventsService, node)) scope.launch { try { PhoneUpload.flush(this@EventsService) } catch (_: Exception) {} }
                        Diag.log(this@EventsService, "[${node.nodeName}] stream open, HTTP ${response.code}")
                        updateStatus(Lang.str(this@EventsService, R.string.listening))
                        // Items missed while away are not replayed; the pause lets the backlog post first.
                        if (useSeen) {
                            catchUp?.cancel()
                            catchUp = scope.launch { delay(CATCH_UP_MS); clearSeen(node, null) }
                        }
                    }

                    override fun onEvent(eventSource: EventSource, sseId: String?, type: String?, data: String) {
                        try {
                            handle(node, prefs, sseId, data)
                        } catch (t: Throwable) {
                            Diag.error(this@EventsService, "handle event", t, node = id)
                        }
                    }

                    override fun onClosed(eventSource: EventSource) {
                        if (!quiet) Diag.log(this@EventsService, "[${node.nodeName}] stream closed by node")
                        closed.complete(0)
                    }

                    override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                        val code = response?.code ?: -1
                        val canceled = t is java.io.IOException && t.message == "Canceled"
                        val normalClose = response != null && response.isSuccessful
                        if (normalClose) {
                            if (!quiet) Diag.log(this@EventsService, "[${node.nodeName}] stream closed (reconnecting)")
                        } else if (!canceled) {
                            val body = try { response?.body?.string()?.take(200).orEmpty() } catch (_: Exception) { "" }
                            if (code > 0) Diag.error(this@EventsService, "stream", null, "HTTP $code $body", id)
                            else Diag.error(this@EventsService, "stream", t, node = id)
                            if (code <= 0 || code >= 500) healthNode(node, prefs, judge, opened = false)
                        } else {
                            if (!quiet) Diag.log(this@EventsService, "[${node.nodeName}] stream canceled (network change or stop)")
                        }
                        closed.complete(code)
                    }
                })
                currents[id] = es
                val code = try { closed.await() } finally { es.cancel() }
                if ((useNotes || usePhone || usePlugins || useHealth || useSeen) && code in 400..499 && code != 401 && code != 404) {
                    useNotes = false
                    usePhone = false
                    usePlugins = false
                    useHealth = false
                    useSeen = false
                    Diag.log(this, "[${node.nodeName}] node does not take ?notes=1 (HTTP $code), reconnecting without ?notes=1, ?phone=1, ?plugins=1, ?health=1 and ?seen=1")
                    continue
                }
                if (code == 401) {
                    Diag.setState(this, "stopped: 401 unauthorized, the node rejected this device (pair again)", node = id)
                    nodeEnded(id)
                    return
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                Diag.error(this, "stream loop", t, node = id)
            }
            quiet = true
            Diag.setState(this, "reconnecting", System.currentTimeMillis() + backoff, id)
            withTimeoutOrNull(backoff) { kicks.first() }
            backoff = (backoff * 2).coerceAtMost(60000L)
        }
    }

    /** The phone has a validated network; with none, a failed stream says nothing about the node. */
    private fun networkUp(): Boolean = try {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (_: Throwable) { false }

    private fun dozing(): Boolean = try { getSystemService(PowerManager::class.java).isDeviceIdleMode } catch (_: Throwable) { false }

    /** The stream [opened] or failed: the node's own alert, "not answering" or "back". */
    private fun healthNode(node: Pairing, prefs: NotifyPrefs, judge: HealthJudge, opened: Boolean) {
        val now = System.currentTimeMillis()
        val v = synchronized(judge) {
            val r = if (opened) judge.onOpen(now) else judge.onFailure(now, networkUp(), dozing())
            if (r != null) prefs.setHealthSince(node.id + ".node", judge.downSince)
            r
        }
        healthSay(node, prefs, v, null)
    }

    /** A {health} event for one network of the node. */
    private fun healthLimb(node: Pairing, prefs: NotifyPrefs, h: JSONObject) {
        val limb = h.optString("limb")
        if (limb.isBlank()) return
        val state = h.optString("state")
        val key = node.id + ".limb." + limb
        val prev = prefs.healthSince(key)
        val v = HealthJudge.limb(prev, state, h.optLong("since", 0L), h.optLong("at", 0L))
        prefs.setHealthSince(key, HealthJudge.limbStored(prev, state, h.optLong("since", 0L)))
        healthSay(node, prefs, v, limb)
    }

    /** Posts or updates the alert; with health alerts off for this node it only clears one. [limb] null: the node itself. */
    private fun healthSay(node: Pairing, prefs: NotifyPrefs, v: HealthJudge.Verdict?, limb: String?) {
        if (v == null) return
        val subject = limb ?: "node"
        if (!prefs.healthAlerts || prefs.isMuted(healthMuteKey(node.id))) { Notifier.cancelHealth(this, node.id, subject); return }
        val name = node.nodeName.ifBlank { Lang.str(this, R.string.node_default) }
        val what = if (limb == null) name else "$name: $limb"
        val text = when (v) {
            is HealthJudge.Verdict.Down -> {
                val at = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(v.since))
                if (limb == null) Lang.str(this, R.string.health_not_answering, what, at) else Lang.str(this, R.string.health_down, what, at)
            }
            is HealthJudge.Verdict.Back ->
                if (limb == null) Lang.str(this, R.string.health_back_node, what, HealthJudge.duration(v.awayMs)) else Lang.str(this, R.string.health_back_limb, what, HealthJudge.duration(v.awayMs))
        }
        Notifier.showHealth(this, node.id, subject, text, v is HealthJudge.Verdict.Back)
    }

    /** Never throws: a bad or unknown event is logged and skipped, and the cursor still advances. */
    private fun handle(node: Pairing, prefs: NotifyPrefs, sseId: String?, data: String) {
        var cursor = sseId.orEmpty()
        try {
            val o = JSONObject(data)
            // Not a message: no cursor, no "last event".
            if (o.has("seen_changed")) {
                cursor = ""
                val s = o.optJSONObject("seen_changed")
                if (s != null && PhoneNode.isOperator(node)) scope.launch { clearSeen(node, s) }
                return
            }
            if (cursor.isBlank()) cursor = o.optString("cursor")
            Diag.event(this, cursor, node.id)
            val c = o.optJSONObject("chat")
            val m = o.optJSONObject("message")
            if (o.has("phone_request")) {
                val pr = o.optJSONObject("phone_request")
                if (pr != null && PhoneNode.isOperator(node)) scope.launch { PhoneRequests.handle(this@EventsService, node, pr) }
            } else if (o.has("health")) {
                val h = o.optJSONObject("health")
                if (h != null && PhoneNode.isOperator(node)) healthLimb(node, prefs, h)
            } else if (o.has("notes_changed")) {
                if (!node.guest && (node.home || node.role.equals("operator", ignoreCase = true))) scope.launch { try { NotesSync.syncAll(this@EventsService) } catch (_: Exception) {} }
            } else if (o.has("plugins_changed")) {
                val name = o.optString("name")
                if (node.home && !node.guest && name.isNotBlank()) {
                    PluginHub.record(this, node.id, name, PluginHub.titleOf(this, name), o.optInt("pending", 0).coerceAtLeast(0), true)
                    PluginHub.changes.tryEmit(Unit)
                }
            } else if (c == null || m == null) {
                Diag.log(this, "[${node.nodeName}] event ignored (no chat+message)")
            } else {
                notify(node, prefs, o, c, m)
            }
        } catch (t: Throwable) {
            Diag.log(this, "[${node.nodeName}] event skipped: ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            if (cursor.isNotBlank() && cursor != "null") prefs.setCursor(node.id, cursor)
        }
    }

    /** Read on another device: [item] is a seen_changed; null asks the node for all its marks. */
    private suspend fun clearSeen(node: Pairing, item: JSONObject?) {
        try {
            var chats = Notifier.showingChats(this, node.id)
            if (item != null) {
                val ids = item.optJSONArray("chats")
                chats = chats intersect (0 until (ids?.length() ?: 0)).map { ids!!.optString(it) }.toSet()
            }
            if (chats.isEmpty()) return
            val api = NodeApi(node.url, node.token)
            val marks = Seen.marks(if (item != null) item.optJSONObject("marks") else api.seen())
            val sole = item != null && marks.size == 1
            // A group's mark is under its conversation, which only /app/chats tells.
            val conversations = if (!sole && chats.any { it !in marks }) api.chats().associate { it.id to it.conversation } else emptyMap()
            chats.forEach { id ->
                Seen.markFor(id, marks, conversations, sole)?.let { Notifier.clearRead(this, "${node.id}|$id", it) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.log(this, "[${node.nodeName}] read marks not applied: ${describeError(e)}")
        }
    }

    private fun notify(node: Pairing, prefs: NotifyPrefs, o: JSONObject, c: JSONObject, m: JSONObject) {
        val being = c.optString("being").ifBlank { c.optString("person") }.ifBlank { c.optString("title") }
        val emoji = c.optString("emoji").ifBlank { if (c.optString("being").isBlank()) "\uD83D\uDC64" else "" }
        val chat = ChatRef(c.optString("id"), c.optString("title"), being, emoji, node.id, node.nodeName)
        val hidden = prefs.isMuted(chat.key) || (NotifyState.foreground && NotifyState.viewing == chat.key)
        val msg = parseMessage(m)
        val stale = msg.ts in 1 until prefs.enabledAt
        if (chat.id.isNotBlank() && !hidden && !stale) {
            if (m.optString("kind") == "work") handleWork(prefs, chat, m, msg.seq, o.optBoolean("work_done", false))
            else Notifier.show(this, chat, msg, askOf(o.optJSONObject("ask")))
        } else {
            Diag.log(this, "event skipped (muted/viewing/stale/blank): chat=${chat.id}")
        }
    }

    /** The event's `ask`, or null when it is no open question (or malformed). */
    private fun askOf(a: JSONObject?): Ask? {
        val chatId = a?.optString("chatId").orEmpty()
        val id = a?.optString("id").orEmpty()
        if (a == null || chatId.isBlank() || id.isBlank()) return null
        val cs = a.optJSONArray("choices")
        return Ask(chatId, id, (0 until (cs?.length() ?: 0)).map { cs!!.optString(it) })
    }

    private fun handleWork(prefs: NotifyPrefs, chat: ChatRef, m: JSONObject, seq: Long, workDone: Boolean) {
        val work = m.optJSONObject("work")
        val items = work?.optJSONArray("items")
        val all = (0 until (items?.length() ?: 0)).map { items!!.getJSONObject(it) }
        if (workDone) {
            if (!prefs.workDone) { Notifier.cancelRunningWork(this, chat); return }
            val finished = all.filter { it.optString("state") in setOf("done", "ended") }.ifEmpty { all }
            val text = finished.map { it.optString("title") }.filter { it.isNotBlank() }.joinToString(", ")
                .ifBlank { Notifier.stripMarkdown(m.optString("text")) }
            Notifier.showWork(this, chat, true, text, seq)
        } else if (prefs.showRunning) {
            val text = all.filter { it.optString("state") == "running" }.ifEmpty { all }.joinToString("\n") {
                val min = it.optDouble("minutes", 0.0).toInt()
                it.optString("title") + if (min > 0) " ($min min)" else ""
            }.ifBlank { Notifier.stripMarkdown(m.optString("text")) }
            Notifier.showWork(this, chat, false, text, seq)
        }
    }

    override fun onDestroy() {
        Diag.log(this, "service onDestroy")
        running = false
        netCallback?.let { try { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } catch (_: Exception) {} }
        currents.values.forEach { it.cancel() }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "app.egpt.android.STOP_EVENTS"
        private const val FG_ID = 4242
        private const val CATCH_UP_MS = 3000L
        @Volatile var running = false
    }
}
