package app.egpt.android.data

import android.content.Context
import app.egpt.android.net.ApiException
import app.egpt.android.net.NodeApi
import app.egpt.android.notify.Diag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Keeps the local notes in step with the home node's /app/notes: pull what changed, push local edits.
 * Revision conflicts are settled by the node, which keeps both versions; the conflict copy arrives as a note.
 */
object NotesSync {
    private val lock = Mutex()
    val status = MutableStateFlow("Not synced yet")
    @Volatile var lastOkAt = 0L

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("notesync", Context.MODE_PRIVATE)
    private fun hm(ms: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

    suspend fun sync(ctx: Context, home: Pairing): Boolean = lock.withLock {
        val store = NotesStore.get(ctx)
        val p = prefs(ctx)
        val name = home.nodeName.ifBlank { "home node" }
        status.value = "Syncing with $name..."
        try {
            val synced = p.getString("home", null)
            if (synced != home.id) {
                if (synced != null) store.resetSyncState()
                p.edit().putString("home", home.id).putLong("since", 0).apply()
            }
            val api = NodeApi(home.url, home.token)
            var (remote, now) = api.notes(p.getLong("since", 0))
            pull(ctx, store, remote)

            var conflict = false
            for (n in store.all().filter { it.dirty }) {
                if (n.deleted) {
                    try { api.deleteNote(n.id, n.rev) } catch (e: ApiException) { if (e.code != 404 && e.code != 409) throw e }
                    store.removeHard(n.id)
                    continue
                }
                val res = api.putNote(n.id, n.text, n.rev, outboxJson(n))
                if (res.conflict) {
                    store.markClean(n.id, res.note.rev)
                    conflict = true
                } else {
                    store.markPushed(n.id, n.text, res.note.rev)
                }
            }
            if (conflict) {
                val full = api.notes(0)
                pull(ctx, store, full.first)
                now = full.second
            }
            p.edit().putLong("since", now).apply()
            lastOkAt = System.currentTimeMillis()
            status.value = "Synced with $name at ${hm(lastOkAt)}" + if (conflict) " (conflict copy kept)" else ""
            true
        } catch (e: ApiException) {
            Diag.log(ctx, "notes sync: ${e.message}")
            status.value = when (e.code) {
                401, 403 -> "Notes not synced: $name rejected this device (${e.code})"
                404 -> "Notes are local only: $name does not support notes sync yet"
                else -> "Notes not synced: ${e.message}"
            }
            false
        } catch (e: IOException) {
            Diag.log(ctx, "notes sync: $name not reachable")
            status.value = "Local only: $name is not reachable. Notes sync when it answers."
            false
        }
    }

    private fun pull(ctx: Context, store: NotesStore, remote: List<RemoteNote>) {
        val nodes = PairingStore(ctx).all()
        for (r in remote) {
            val l = store.getRaw(r.id)
            when {
                l == null -> if (!r.deleted) store.applyRemote(r, outboxFrom(r, nodes))
                l.dirty -> if (!l.deleted && !r.deleted && l.text == r.body) store.markClean(l.id, r.rev)
                r.deleted -> store.removeHard(l.id)
                r.rev != l.rev || r.body != l.text -> store.applyRemote(r, mergeOutbox(l.outbox, outboxFrom(r, nodes)))
            }
        }
    }

    private fun outboxFrom(r: RemoteNote, nodes: List<Pairing>): Outbox? {
        val o = r.outbox ?: return null
        val nodeName = o.optString("node")
        val chat = o.optString("chat")
        val sentTs = o.optLong("sent_ts")
        return Outbox(
            nodes.firstOrNull { it.nodeName == nodeName }?.id.orEmpty(), nodeName, chat,
            o.optString("label").ifBlank { chat }, o.optString("client_id").ifBlank { UUID.randomUUID().toString() },
            sentTs > 0, sentTs
        )
    }

    /** Keep the local outbox record, but take over "sent" if another device reported it. */
    private fun mergeOutbox(local: Outbox?, remote: Outbox?): Outbox? = when {
        local == null -> remote
        remote != null && remote.sent && !local.sent -> local.copy(sent = true, sentAt = remote.sentAt)
        else -> local
    }

    private fun outboxJson(n: Note): JSONObject? = n.outbox?.let {
        JSONObject().put("node", it.nodeName).put("chat", it.chatId).put("sent_ts", if (it.sent) it.sentAt else 0)
            .put("label", it.label).put("client_id", it.clientId)
    }
}
