package app.egpt.android.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

class ApiException(val code: Int, message: String) : IOException(message)

data class Being(val handle: String, val emoji: String, val name: String)
data class Background(val being: String, val title: String, val minutes: Double)
data class NodeStatus(
    val node: String,
    val version: String,
    val head: String,
    val uptimeS: Long,
    val beings: List<Being>,
    val background: List<Background>,
    val health: Map<String, String>
)
data class ChatInfo(val id: String, val title: String, val being: String, val lastTs: Long)
data class Message(val seq: Long, val id: String, val from: String, val text: String, val ts: Long, val edited: Boolean)
data class MessagePage(val seq: Long, val messages: List<Message>)
data class PairResult(val token: String, val nodeName: String, val nodeVersion: String)

private val JSON = "application/json; charset=utf-8".toMediaType()

fun parseMessage(o: JSONObject) = Message(
    seq = o.optLong("seq"),
    id = o.optString("id"),
    from = o.optString("from"),
    text = o.optString("text"),
    ts = o.optLong("ts"),
    edited = o.optBoolean("edited", false)
)

/** Client for the eGPT node `app` limb (API v0.1). `token` is null only for pairing. */
class NodeApi(baseUrl: String, private val token: String?) {
    private val base = baseUrl.trim().trimEnd('/')
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val sseHttp = http.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()

    private fun req(path: String) = Request.Builder().url(base + path).apply {
        token?.let { header("Authorization", "Bearer $it") }
    }

    private fun failure(code: Int, body: String): ApiException {
        val msg = try { JSONObject(body).optString("error") } catch (e: Exception) { "" }
        return ApiException(code, msg.ifBlank { "HTTP $code" })
    }

    private suspend fun call(rb: Request.Builder): String = withContext(Dispatchers.IO) {
        http.newCall(rb.build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw failure(r.code, body)
            body
        }
    }

    private fun post(path: String, body: JSONObject) =
        req(path).post(body.toString().toRequestBody(JSON))

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    suspend fun pair(code: String, device: String): PairResult {
        val o = JSONObject(call(post("/app/pair", JSONObject().put("code", code).put("device", device))))
        val n = o.optJSONObject("node")
        return PairResult(o.getString("token"), n?.optString("name").orEmpty(), n?.optString("version").orEmpty())
    }

    suspend fun status(): NodeStatus {
        val o = JSONObject(call(req("/app/status")))
        val beings = o.optJSONArray("beings") ?: JSONArray()
        val bg = o.optJSONArray("background") ?: JSONArray()
        val health = o.optJSONObject("health")
        return NodeStatus(
            node = o.optString("node"),
            version = o.optString("version"),
            head = o.optString("head"),
            uptimeS = o.optLong("uptime_s"),
            beings = (0 until beings.length()).map {
                val b = beings.getJSONObject(it)
                Being(b.optString("handle"), b.optString("emoji"), b.optString("name"))
            },
            background = (0 until bg.length()).map {
                val b = bg.getJSONObject(it)
                Background(b.optString("being"), b.optString("title"), b.optDouble("minutes", 0.0))
            },
            health = health?.keys()?.asSequence()?.associateWith { health.optString(it) } ?: emptyMap()
        )
    }

    private fun chat(o: JSONObject) =
        ChatInfo(o.optString("id"), o.optString("title"), o.optString("being"), o.optLong("last_ts"))

    suspend fun chats(): List<ChatInfo> {
        val a = JSONArray(call(req("/app/chats")))
        return (0 until a.length()).map { chat(a.getJSONObject(it)) }
    }

    suspend fun openChat(being: String): ChatInfo =
        chat(JSONObject(call(post("/app/chats", JSONObject().put("being", being)))))

    suspend fun messages(chatId: String, since: Long): MessagePage {
        val o = JSONObject(call(req("/app/chats/${enc(chatId)}/messages?since=$since")))
        val a = o.optJSONArray("messages") ?: JSONArray()
        return MessagePage(o.optLong("seq"), (0 until a.length()).map { parseMessage(a.getJSONObject(it)) })
    }

    suspend fun send(chatId: String, text: String, clientId: String, note: Boolean = false): Message {
        val b = JSONObject().put("text", text).put("id", clientId)
        if (note) b.put("note", true)
        val o = JSONObject(call(post("/app/chats/${enc(chatId)}/messages", b)))
        return parseMessage(o.getJSONObject("message"))
    }

    /** Live messages via SSE; reconnects from the last seen seq until collection stops. */
    fun events(chatId: String, since: () -> Long): Flow<Message> = callbackFlow {
        val factory = EventSources.createFactory(sseHttp)
        val loop = launch(Dispatchers.IO) {
            var backoff = 1000L
            while (isActive) {
                val request = req("/app/chats/${enc(chatId)}/events?since=${since()}")
                    .header("Accept", "text/event-stream").build()
                var source: EventSource? = null
                suspendCancellableCoroutine { cont ->
                    val listener = object : EventSourceListener() {
                        override fun onOpen(eventSource: EventSource, response: Response) { backoff = 1000L }
                        override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                            try { trySend(parseMessage(JSONObject(data))) } catch (_: Exception) {}
                        }
                        override fun onClosed(eventSource: EventSource) { if (cont.isActive) cont.resume(Unit) }
                        override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                            if (response?.code == 401) close(ApiException(401, "unauthorized"))
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }
                    source = factory.newEventSource(request, listener)
                    cont.invokeOnCancellation { source?.cancel() }
                }
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(15000L)
            }
        }
        awaitClose { loop.cancel() }
    }
}
