package app.egpt.android.data

import app.egpt.android.ui.Lang
import app.egpt.android.R
import android.content.Context
import app.egpt.android.net.ApiException
import app.egpt.android.net.ChatInfo
import app.egpt.android.net.NodeApi
import app.egpt.android.notify.Diag
import app.egpt.android.notify.Notifier
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** The chats known from the last successful /app/chats, per node, for the offline screen. */
object ChatCache {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("chatcache", Context.MODE_PRIVATE)

    fun save(c: Context, nodeId: String, chats: List<ChatInfo>) {
        val arr = JSONArray()
        chats.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("title", it.title).put("being", it.being)
                    .put("emoji", it.emoji).put("last_ts", it.lastTs).put("kind", it.kind).put("person", it.person)
            )
        }
        prefs(c).edit().putString(nodeId, arr.toString()).apply()
    }

    fun load(c: Context, nodeId: String): List<ChatInfo> = try {
        val arr = JSONArray(prefs(c).getString(nodeId, "[]"))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            ChatInfo(o.optString("id"), o.optString("title"), o.optString("being"), o.optLong("last_ts"), o.optString("emoji"), null, o.optString("kind"), o.optString("person"))
        }
    } catch (e: Exception) {
        emptyList()
    }
}

/** Sends notes marked as outbox to their chat once the node answers; the client id makes retries safe. */
object OutboxSender {
    private val lock = Mutex()

    suspend fun flush(ctx: Context, node: Pairing) = lock.withLock {
        val store = NotesStore.get(ctx)
        val pending = store.notes.value.filter { val o = it.outbox; o != null && !o.sent && o.nodeId == node.id }
        val voice = VoiceStore.pending(ctx).filter { it.nodeId == node.id && it.sendable }
        if (pending.isEmpty() && voice.isEmpty()) return@withLock
        Notifier.ensureChannels(ctx)
        val api = NodeApi(node.url, node.token)
        for (n in pending.sortedBy { it.updatedAt }) {
            val o = n.outbox ?: continue
            try {
                api.send(o.chatId, n.text, o.clientId)
                store.markSent(n.id)
                Notifier.outboxSent(ctx, n.id, o.label, n.title)
                Diag.log(ctx, "outbox: sent note to ${o.label} on ${o.nodeName}")
            } catch (e: ApiException) {
                Diag.log(ctx, "outbox: ${o.label} refused: ${e.message}")
            } catch (e: IOException) {
                Diag.log(ctx, "outbox: ${node.nodeName} not answering, will retry")
                return@withLock
            }
        }
        VoiceQueue.drain(
            voice, node.id,
            send = { v ->
                val f = VoiceStore.audio(ctx, v)
                api.upload(v.chatId, v.fileName, v.mime, f.length(), "", v.clientId, { f.inputStream() }, voice = true) {}
            },
            onSent = { v ->
                VoiceStore.delete(ctx, v)
                Notifier.outboxSent(ctx, v.clientId, v.label, Lang.str(ctx, R.string.voice_note))
                Diag.log(ctx, "outbox: sent voice note to ${v.label} on ${v.nodeName}")
            },
            onRefused = { v, e -> Diag.log(ctx, "outbox: ${v.label} refused voice note: ${e.message}") },
            onFailed = { v, why ->
                VoiceStore.markFailed(ctx, v, why)
                Notifier.voiceFailed(ctx, v.clientId, v.label, why)
                Diag.log(ctx, "outbox: voice note to ${v.label} permanently refused: $why")
            }
        ).also { if (it.stoppedOnIo) Diag.log(ctx, "outbox: ${node.nodeName} not answering, will retry voice") }
        Unit
    }
}
