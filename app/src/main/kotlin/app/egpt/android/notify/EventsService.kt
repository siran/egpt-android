package app.egpt.android.notify

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import app.egpt.android.data.Pairing
import app.egpt.android.data.PairingStore
import app.egpt.android.net.NodeApi
import app.egpt.android.net.describeError
import app.egpt.android.net.parseMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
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
    private val kick = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null
    @Volatile private var current: EventSource? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private var nodeName = ""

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
            .setContentTitle("Connected to " + nodeName.ifBlank { "your node" })
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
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
        val p = try { PairingStore(this).load() } catch (t: Throwable) { Diag.error(this, "load pairing", t); null }
        nodeName = p?.nodeName.orEmpty()
        try {
            foreground("Connecting")
        } catch (t: Throwable) {
            Diag.error(this, "startForeground", t)
            Diag.setState(this, "stopped: startForeground failed (${t.javaClass.simpleName})")
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        if (p == null) {
            Diag.setState(this, "stopped: not paired")
            running = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (job == null) {
            Diag.setState(this, "starting")
            watchNetwork()
            job = scope.launch { stream(p) }
        }
        return START_STICKY
    }

    private fun watchNetwork() {
        try {
            val cm = getSystemService(ConnectivityManager::class.java)
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Diag.log(this@EventsService, "network available, reconnecting")
                    current?.cancel()
                    kick.trySend(Unit)
                }
            }
            netCallback = cb
            cm.registerDefaultNetworkCallback(cb)
        } catch (t: Throwable) {
            Diag.error(this, "network callback", t)
        }
    }

    private suspend fun stream(p: Pairing) {
        val prefs = NotifyPrefs(this)
        val api = NodeApi(p.url, p.token)
        var backoff = 1000L
        while (scope.isActive) {
            val closed = CompletableDeferred<Int>()
            try {
                Diag.log(this, "connecting, since=${prefs.cursor.ifBlank { "(none)" }}")
                val es = api.openEvents(prefs.cursor, object : EventSourceListener() {
                    override fun onOpen(eventSource: EventSource, response: Response) {
                        backoff = 1000L
                        if (prefs.cursor.isBlank()) {
                            response.header("X-Egpt-Cursor")?.trim()?.takeIf { it.isNotEmpty() }?.let { prefs.cursor = it }
                        }
                        Diag.setState(this@EventsService, "connected")
                        Diag.log(this@EventsService, "stream open, HTTP ${response.code}")
                        updateStatus("Listening for messages")
                    }

                    override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                        try {
                            handle(prefs, id, data)
                        } catch (t: Throwable) {
                            Diag.error(this@EventsService, "handle event", t)
                        }
                    }

                    override fun onClosed(eventSource: EventSource) {
                        Diag.log(this@EventsService, "stream closed by node")
                        closed.complete(0)
                    }

                    override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                        val code = response?.code ?: -1
                        val canceled = t is java.io.IOException && t.message == "Canceled"
                        val normalClose = response != null && response.isSuccessful
                        if (normalClose) {
                            Diag.log(this@EventsService, "stream closed (reconnecting)")
                        } else if (!canceled) {
                            val body = try { response?.body?.string()?.take(200).orEmpty() } catch (_: Exception) { "" }
                            if (code > 0) Diag.error(this@EventsService, "stream", null, "HTTP $code $body")
                            else Diag.error(this@EventsService, "stream", t)
                        } else {
                            Diag.log(this@EventsService, "stream canceled (network change or stop)")
                        }
                        closed.complete(code)
                    }
                })
                current = es
                val code = try { closed.await() } finally { es.cancel() }
                if (code == 401) {
                    Diag.setState(this, "stopped: 401 unauthorized, the node rejected this device (pair again)")
                    running = false
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                Diag.error(this, "stream loop", t)
            }
            Diag.setState(this, "reconnecting", System.currentTimeMillis() + backoff)
            updateStatus("Reconnecting")
            withTimeoutOrNull(backoff) { kick.receive() }
            backoff = (backoff * 2).coerceAtMost(60000L)
        }
    }

    private fun handle(prefs: NotifyPrefs, sseId: String?, data: String) {
        val o = JSONObject(data)
        val cursor = sseId ?: o.optString("cursor")
        Diag.event(this, cursor)
        val c = o.optJSONObject("chat")
        val m = o.optJSONObject("message")
        if (c != null && m != null) {
            val chat = ChatRef(c.optString("id"), c.optString("title"), c.optString("being"), c.optString("emoji"))
            val hidden = prefs.isMuted(chat.id) || (NotifyState.foreground && NotifyState.viewing == chat.id)
            val msg = parseMessage(m)
            val stale = msg.ts in 1 until prefs.enabledAt
            if (chat.id.isNotBlank() && !hidden && !stale) {
                if (m.optString("kind") == "work") handleWork(prefs, chat, m, msg.seq, o.optBoolean("work_done", false))
                else Notifier.show(this, chat, msg)
            } else {
                Diag.log(this, "event skipped (muted/viewing/stale/blank): chat=${chat.id}")
            }
        }
        if (cursor.isNotBlank() && cursor != "null") prefs.cursor = cursor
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
        current?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "app.egpt.android.STOP_EVENTS"
        private const val FG_ID = 4242
        @Volatile var running = false
    }
}
