package app.egpt.android.data

import android.content.Context
import app.egpt.android.net.ApiException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** A recorded voice note, or a shared file of a note, waiting for its node. The file sits next to a JSON sidecar of the same base name. */
data class VoiceItem(
    val nodeId: String, val chatId: String, val label: String, val clientId: String,
    val mime: String, val createdAt: Long, val nodeName: String = "",
    /** Stopped by the 10 minute limit: waits for the user to say Send or Delete. */
    val held: Boolean = false,
    /** Permanently refused by the node: short reason, empty while the item is still sendable. */
    val failed: String = "",
    /** Notes kind only: the note's text once built (date-time line, transcription), so a retry never transcribes again. */
    val noteBody: String = "",
    /** Notes kind only: the node already has the note, so a retry goes straight to its audio file. */
    val noted: Boolean = false,
    /** A file of a note made from a share: that note's id and the file's name in it. */
    val noteId: String = "",
    val name: String = ""
) {
    /** A voice note to the Notes: transcribed by the node, saved as a note with the audio attached, posted to no chat. */
    val isNotes: Boolean get() = chatId == NOTES_CHAT
    /** What drain may send: not held, not permanently refused. */
    val sendable: Boolean get() = !held && failed.isEmpty()
    val isNoteFile: Boolean get() = noteId.isNotEmpty()
    val ext: String get() = if (isNoteFile) "bin" else if (mime.contains("ogg")) "ogg" else if (mime.contains("wav")) "wav" else "m4a"
    val fileName: String get() = name.ifEmpty { "voice-$createdAt.$ext" }
}

/** The chat id that stands for "save to Notes" in a [VoiceItem] and in a widget's target. */
const val NOTES_CHAT = "@notes"

/** The queue rules, free of Android so they can be tested: which notes go, when to stop, what is deleted. */
object VoiceQueue {
    const val MIN_MS = 1000L
    const val MAX_MS = 10 * 60 * 1000L

    /** A tap-tap shorter than this is a mistake, not a message. */
    fun tooShort(durationMs: Long) = durationMs < MIN_MS

    class Result(val sent: List<VoiceItem>, val stoppedOnIo: Boolean)

    /** Any 4xx except 401 (pairing lost: may work once paired again), 408 (timeout) and 429 (rate limit) will never succeed on a retry; 5xx and the rest may. */
    fun isPermanent(code: Int) = code in 400..499 && code != 401 && code != 408 && code != 429

    /** Short, single-line reason for the sidecar and the notification. */
    fun reason(e: ApiException): String {
        val m = (e.message ?: "").replace(Regex("\\s+"), " ").trim()
        return (if (m.contains(e.code.toString())) m else "${e.code} $m".trim()).take(120)
    }

    /**
     * Sends the items of [nodeId], oldest first. [onSent] runs right after each success (that is where files get
     * deleted, so a crash later cannot resend). IOException: keep it and stop. ApiException: permanent codes
     * ([isPermanent]) go to [onFailed] and are never tried again; the others go to [onRefused], are kept, and the
     * drain goes on. Held and failed items are skipped.
     * After a refused file of a note its later files wait too, so they reach the note in order.
     */
    suspend fun drain(
        items: List<VoiceItem>, nodeId: String,
        send: suspend (VoiceItem) -> Unit,
        onSent: (VoiceItem) -> Unit = {},
        onRefused: (VoiceItem, ApiException) -> Unit = { _, _ -> },
        onFailed: (VoiceItem, String) -> Unit = { _, _ -> }
    ): Result {
        val sent = ArrayList<VoiceItem>()
        val waiting = HashSet<String>()
        for (it in items.filter { v -> v.nodeId == nodeId && v.sendable }.sortedBy { v -> v.createdAt }) {
            if (it.noteId in waiting) continue
            try {
                send(it)
                sent.add(it)
                onSent(it)
            } catch (e: ApiException) {
                if (isPermanent(e.code)) onFailed(it, reason(e)) else {
                    if (it.isNoteFile) waiting.add(it.noteId)
                    onRefused(it, e)
                }
            } catch (e: IOException) {
                return Result(sent, true)
            }
        }
        return Result(sent, false)
    }
}

/** App-private files under filesDir/outbox-voice: not in NotesStore, because notes sync to the node as text. */
object VoiceStore {
    private fun dir(c: Context) = File(c.applicationContext.filesDir, "outbox-voice").apply { mkdirs() }

    fun audio(c: Context, v: VoiceItem) = File(dir(c), "${v.clientId}.${v.ext}")
    private fun sidecar(c: Context, id: String) = File(dir(c), "$id.json")

    /** Moves the finished recording into the queue; the sidecar is written last, so a half item is never listed. */
    fun enqueue(c: Context, recorded: File, v: VoiceItem) {
        val dest = audio(c, v)
        if (!recorded.renameTo(dest)) {
            recorded.copyTo(dest, overwrite = true)
            recorded.delete()
        }
        writeSidecar(c, v)
    }

    private fun writeSidecar(c: Context, v: VoiceItem) {
        val j = JSONObject().put("nodeId", v.nodeId).put("chatId", v.chatId).put("label", v.label)
            .put("clientId", v.clientId).put("mime", v.mime).put("createdAt", v.createdAt).put("nodeName", v.nodeName)
            .put("held", v.held).put("failed", v.failed).put("noteBody", v.noteBody).put("noted", v.noted)
            .put("noteId", v.noteId).put("name", v.name)
        val tmp = File(dir(c), "${v.clientId}.json.tmp")
        tmp.writeText(j.toString())
        if (!tmp.renameTo(sidecar(c, v.clientId))) { sidecar(c, v.clientId).writeText(j.toString()); tmp.delete() }
    }

    fun find(c: Context, clientId: String): VoiceItem? = pending(c).firstOrNull { it.clientId == clientId }

    fun release(c: Context, clientId: String): VoiceItem? =
        find(c, clientId)?.copy(held = false)?.also { writeSidecar(c, it) }

    /** Keeps the progress of a Notes item (its built body, the note put on the node) across retries. */
    fun update(c: Context, v: VoiceItem) = writeSidecar(c, v)

    fun markFailed(c: Context, v: VoiceItem, reason: String) = writeSidecar(c, v.copy(failed = reason.ifEmpty { "refused" }))

    fun pending(c: Context): List<VoiceItem> =
        (dir(c).listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).mapNotNull {
            try {
                val o = JSONObject(it.readText())
                val v = VoiceItem(
                    o.getString("nodeId"), o.getString("chatId"), o.optString("label"), o.getString("clientId"),
                    o.optString("mime", "audio/ogg"), o.optLong("createdAt"), o.optString("nodeName"),
                    o.optBoolean("held", false), o.optString("failed", ""), o.optString("noteBody", ""), o.optBoolean("noted", false),
                    o.optString("noteId", ""), o.optString("name", "")
                )
                if (audio(c, v).exists()) v else null
            } catch (e: Exception) {
                null
            }
        }

    /** Still waiting and worth retrying: neither held nor permanently refused. */
    fun isPending(c: Context, clientId: String) = find(c, clientId)?.sendable == true

    fun delete(c: Context, v: VoiceItem) {
        sidecar(c, v.clientId).delete()
        audio(c, v).delete()
    }
}
