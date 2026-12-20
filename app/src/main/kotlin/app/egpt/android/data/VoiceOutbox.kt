package app.egpt.android.data

import android.content.Context
import app.egpt.android.net.ApiException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** A recorded voice note waiting for its node. The audio file sits next to a JSON sidecar of the same base name. */
data class VoiceItem(
    val nodeId: String, val chatId: String, val label: String, val clientId: String,
    val mime: String, val createdAt: Long, val nodeName: String = ""
) {
    val ext: String get() = if (mime.contains("ogg")) "ogg" else "m4a"
    val fileName: String get() = "voice-$createdAt.$ext"
}

/** The queue rules, free of Android so they can be tested: which notes go, when to stop, what is deleted. */
object VoiceQueue {
    const val MIN_MS = 1000L
    const val MAX_MS = 10 * 60 * 1000L

    /** A tap-tap shorter than this is a mistake, not a message. */
    fun tooShort(durationMs: Long) = durationMs < MIN_MS

    class Result(val sent: List<VoiceItem>, val stoppedOnIo: Boolean)

    /**
     * Sends the items of [nodeId], oldest first. [onSent] runs right after each success (that is where files get
     * deleted, so a crash later cannot resend). IOException: keep it and stop. ApiException: [onRefused], keep it,
     * go on with the next.
     */
    suspend fun drain(
        items: List<VoiceItem>, nodeId: String,
        send: suspend (VoiceItem) -> Unit,
        onSent: (VoiceItem) -> Unit = {},
        onRefused: (VoiceItem, ApiException) -> Unit = { _, _ -> }
    ): Result {
        val sent = ArrayList<VoiceItem>()
        for (it in items.filter { v -> v.nodeId == nodeId }.sortedBy { v -> v.createdAt }) {
            try {
                send(it)
                sent.add(it)
                onSent(it)
            } catch (e: ApiException) {
                onRefused(it, e)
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
        val j = JSONObject().put("nodeId", v.nodeId).put("chatId", v.chatId).put("label", v.label)
            .put("clientId", v.clientId).put("mime", v.mime).put("createdAt", v.createdAt).put("nodeName", v.nodeName)
        sidecar(c, v.clientId).writeText(j.toString())
    }

    fun pending(c: Context): List<VoiceItem> =
        (dir(c).listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).mapNotNull {
            try {
                val o = JSONObject(it.readText())
                val v = VoiceItem(
                    o.getString("nodeId"), o.getString("chatId"), o.optString("label"), o.getString("clientId"),
                    o.optString("mime", "audio/ogg"), o.optLong("createdAt"), o.optString("nodeName")
                )
                if (audio(c, v).exists()) v else null
            } catch (e: Exception) {
                null
            }
        }

    fun isPending(c: Context, clientId: String) = pending(c).any { it.clientId == clientId }

    fun delete(c: Context, v: VoiceItem) {
        sidecar(c, v.clientId).delete()
        audio(c, v).delete()
    }
}
