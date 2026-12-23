package app.egpt.android.call

import app.egpt.android.net.NodeApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import org.json.JSONObject

/** One message of the chat as the node's /app/chats/<id>/messages and /events give it. */
data class ChatLine(
    val seq: Long, val id: String, val from: String, val text: String, val ts: Long, val done: Boolean,
    val kind: String, val transcript: Boolean, val fileName: String?
) {
    companion object {
        fun parse(o: JSONObject) = ChatLine(
            seq = o.optLong("seq"), id = o.optString("id"), from = o.optString("from"), text = if (o.isNull("text")) "" else o.optString("text"),
            ts = o.optLong("ts"), done = o.optBoolean("done", true), kind = if (o.isNull("kind")) "" else o.optString("kind"),
            transcript = o.optBoolean("transcript", false), fileName = o.optJSONObject("file")?.optString("name")?.takeIf { it.isNotBlank() }
        )
    }
}

/**
 * The chat live: what it holds when the call starts (those messages are never read out, whatever happens to them), then each
 * message as it is posted, edited and settled, resumed from the last seq after a break. [onLine] and [onLink] run on [scope].
 */
class ChatFeed(
    private val api: NodeApi, private val chatId: String, private val scope: CoroutineScope,
    private val onLine: (ChatLine) -> Unit, private val onLink: (Boolean) -> Unit
) {
    private var lastSeq = 0L
    private var source: EventSource? = null
    private var retry: Job? = null
    private var fails = 0
    @Volatile private var closed = false
    /** The ids the chat held at the start. */
    val before = HashSet<String>()

    suspend fun begin() {
        val o = JSONObject(api.chatMessages(chatId, 0))
        lastSeq = o.optLong("seq")
        val a = o.optJSONArray("messages")
        if (a != null) for (i in 0 until a.length()) before.add(a.getJSONObject(i).optString("id"))
        open()
    }

    private fun open() {
        if (closed) return
        source?.cancel()
        source = api.openChatEvents(chatId, lastSeq, object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) {
                fails = 0
                scope.launch { onLink(true) }
            }

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                val line = try { ChatLine.parse(JSONObject(data)) } catch (e: Exception) { return }
                if (line.seq > lastSeq) lastSeq = line.seq
                scope.launch { onLine(line) }
            }

            override fun onClosed(eventSource: EventSource) = broke(eventSource)

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) = broke(eventSource)
        })
    }

    private fun broke(from: EventSource) {
        if (closed || from !== source) return
        scope.launch {
            onLink(false)
            retry?.cancel()
            retry = launch {
                delay((1000L shl fails.coerceAtMost(4)).coerceAtMost(15_000L))
                fails++
                open()
            }
        }
    }

    fun close() {
        closed = true
        retry?.cancel()
        source?.cancel()
    }
}
