package app.egpt.android.data

import app.egpt.android.ui.Lang
import app.egpt.android.R
import android.content.Context
import app.egpt.android.net.ApiException
import app.egpt.android.notes.DiaryLogic
import app.egpt.android.net.ChatInfo
import app.egpt.android.net.NodeApi
import app.egpt.android.notify.Diag
import app.egpt.android.notify.Notifier
import app.egpt.android.share.ShareNote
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
        var notesSent = false
        VoiceQueue.drain(
            voice, node.id,
            send = { v ->
                val f = VoiceStore.audio(ctx, v)
                if (v.isNoteFile) attachToNote(ctx, api, v, f)
                else if (v.isNotes) sendToNotes(ctx, api, v, f)
                else api.upload(v.chatId, v.fileName, v.mime, f.length(), "", v.clientId, { f.inputStream() }, voice = true) {}
            },
            onSent = { v ->
                VoiceStore.delete(ctx, v)
                if (v.isNotes) notesSent = true
                else Notifier.outboxSent(ctx, v.clientId, v.label, Lang.str(ctx, R.string.voice_note))
                Diag.log(ctx, "outbox: sent ${if (v.isNoteFile) "a note's file" else "voice note"} to ${v.label} on ${v.nodeName}")
            },
            onRefused = { v, e -> Diag.log(ctx, "outbox: ${v.label} refused ${if (v.isNoteFile) "a note's file" else "voice note"}: ${e.message}") },
            onFailed = { v, why ->
                VoiceStore.markFailed(ctx, v, why)
                Notifier.voiceFailed(ctx, v.clientId, v.label, why, v.isNoteFile)
                Diag.log(ctx, "outbox: ${if (v.isNoteFile) "a note's file" else "voice note"} to ${v.label} permanently refused: $why")
            }
        ).also { if (it.stoppedOnIo) Diag.log(ctx, "outbox: ${node.nodeName} not answering, will retry voice") }
        if (notesSent) try { NotesSync.syncAll(ctx) } catch (_: Exception) {}
        Unit
    }

    /** A file of a note made from a share; the note's text was saved on the phone when the share was. */
    private suspend fun attachToNote(ctx: Context, api: NodeApi, v: VoiceItem, f: java.io.File) =
        ShareNote.attachOnce(
            v.noteId, v.name, sync = { NotesSync.syncAll(ctx) }, body = { NotesStore.get(ctx).get(v.noteId)?.text },
            attach = { api.noteFile(v.noteId, v.name, v.mime, f.length()) { f.inputStream() } }
        )

    /**
     * A voice note for the Notes: a section of that day's diary note, with the audio attached. Steps, each kept in the sidecar once
     * done so a retry repeats none: the node's transcription (a refusal, as 501 or a failed whisper, is not fatal: the section says
     * "(no transcription)"); the section added to the day's note here and the note synced to the nodes; the audio attached to that note
     * (the node adds its link at the end of the note). The phone's own copy of the link comes by NotesSync.
     */
    private suspend fun sendToNotes(ctx: Context, api: NodeApi, item: VoiceItem, f: java.io.File) {
        var v = item
        val at = java.time.Instant.ofEpochMilli(v.createdAt).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
        val noteId = DiaryLogic.noteId(at.toLocalDate())
        if (v.noteBody.isEmpty()) {
            val heard = try {
                api.transcribe(v.fileName, v.mime, f.length()) { f.inputStream() }
            } catch (e: ApiException) {
                if (e.code == 401) throw e
                Diag.log(ctx, "outbox: transcription refused: ${e.message}")
                ""
            }
            v = v.copy(noteBody = heard.ifEmpty { Lang.str(ctx, R.string.note_no_transcription) })
            VoiceStore.update(ctx, v)
        }
        if (!v.noted) {
            NotesStore.get(ctx).edit(noteId) { DiaryLogic.appendSection(it, at.toLocalDate(), at.toLocalTime(), v.noteBody) }
            // The node must hold the note before the audio can be attached to it.
            if (!NotesSync.syncAll(ctx)) throw IOException("the note is not on the node yet")
            v = v.copy(noted = true)
            VoiceStore.update(ctx, v)
        }
        api.noteFile(noteId, v.fileName, v.mime, f.length()) { f.inputStream() }
    }
}
