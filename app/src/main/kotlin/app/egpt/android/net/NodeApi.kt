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
import java.io.File
import java.io.IOException
import java.io.InputStream
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody
import okio.BufferedSink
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
    val health: Map<String, String>,
    val youName: String = "",
    val youRole: String = ""
)
data class ChatInfo(val id: String, val title: String, val being: String, val lastTs: Long, val emoji: String = "",
    val conversation: String? = null, val kind: String = "", val person: String = ""
)
data class PeerRow(val name: String, val url: String, val status: String, val lastSync: String, val lastError: String)
data class Invite(val code: String, val url: String, val node: String)
data class Contact(val kind: String, val id: String, val name: String, val emoji: String, val node: String)

val ChatInfo.isDm: Boolean get() = kind.equals("dm", true) || person.isNotBlank()

/** Emoji and name for a list row; a direct message with a person gets a person avatar. */
fun ChatInfo.display(): String =
    "${emoji.ifBlank { if (isDm) "\uD83D\uDC64" else "" }} ${title.ifBlank { person.ifBlank { being } }}".trim()
data class Conversation(val conversation: String, val title: String, val surface: String)
data class FileInfo(val id: String, val name: String, val size: Long, val mime: String)
data class Message(
    val seq: Long, val id: String, val from: String, val text: String, val ts: Long,
    val edited: Boolean, val file: FileInfo? = null
)
data class UpdateInfo(
    val versionName: String, val versionCode: Long, val size: Long, val fileId: String,
    val channel: String = "stable"
)
data class PutResult(val note: app.egpt.android.data.RemoteNote, val conflict: Boolean)
data class MessagePage(val seq: Long, val messages: List<Message>)
data class PairResult(val token: String, val nodeName: String, val nodeVersion: String, val role: String = "", val you: String = "")

private val JSON = "application/json; charset=utf-8".toMediaType()

fun parseMessage(o: JSONObject) = Message(
    seq = o.optLong("seq"),
    id = o.optString("id"),
    from = o.optString("from"),
    text = o.optString("text"),
    ts = o.optLong("ts"),
    edited = o.optBoolean("edited", false),
    file = o.optJSONObject("file")?.let {
        FileInfo(it.optString("id"), it.optString("name"), it.optLong("size"), it.optString("mime"))
    }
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
        return ApiException(code, "HTTP $code: ${body.trim().take(500).ifBlank { "(empty body)" }}")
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
        val role = (n?.optString("role").orEmpty()).ifBlank { o.optString("role") }
        val you = o.optJSONObject("you")?.optString("name").orEmpty()
        return PairResult(o.getString("token"), n?.optString("name").orEmpty(), n?.optString("version").orEmpty(), role, you)
    }

    /** Exchanges the bearer for the web-UI session cookie(s); returns raw Set-Cookie values. */
    suspend fun uiSession(): List<String> = withContext(Dispatchers.IO) {
        http.newCall(post("/app/ui/session", JSONObject()).build()).execute().use { r ->
            if (!r.isSuccessful) throw failure(r.code, r.body?.string().orEmpty())
            r.headers("Set-Cookie")
        }
    }

    /** Quick reachability check: any 2xx or a 401 from /app/status means a node answered. */
    suspend fun probe(): Boolean = withContext(Dispatchers.IO) {
        val quick = http.newBuilder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).build()
        try {
            quick.newCall(req("/app/status").build()).execute().use { it.code in 200..299 || it.code == 401 }
        } catch (e: IOException) {
            false
        }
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
            health = health?.keys()?.asSequence()?.associateWith { health.optString(it) } ?: emptyMap(),
            youName = o.optJSONObject("you")?.optString("name").orEmpty(),
            youRole = o.optJSONObject("you")?.optString("role").orEmpty()
        )
    }

    private fun str(o: JSONObject, k: String) = if (o.isNull(k)) "" else o.optString(k)

    private fun chat(o: JSONObject) = ChatInfo(
        str(o, "id"), str(o, "title"), str(o, "being"), o.optLong("last_ts"), str(o, "emoji"),
        if (o.isNull("conversation")) null else o.optString("conversation"), str(o, "kind"), str(o, "person")
    )

    suspend fun conversations(being: String): List<Conversation> {
        val a = JSONArray(call(req("/app/conversations?being=${enc(being)}")))
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Conversation(str(o, "conversation"), str(o, "title"), str(o, "surface"))
        }
    }

    suspend fun chats(): List<ChatInfo> {
        val a = JSONArray(call(req("/app/chats")))
        return (0 until a.length()).map { chat(a.getJSONObject(it)) }
    }

    /** Beings and people this device may write to; the operator is a person contact for a guest. */
    suspend fun contacts(): List<Contact> {
        val a = JSONArray(call(req("/app/contacts")))
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Contact(str(o, "kind"), str(o, "id"), str(o, "name"), str(o, "emoji"), str(o, "node"))
        }
    }

    /** Start (or get) the direct-message chat with a person. */
    suspend fun openPerson(person: String): ChatInfo =
        chat(JSONObject(call(post("/app/chats", JSONObject().put("person", person)))))

    suspend fun openChat(being: String, conversation: String? = null): ChatInfo {
        val b = JSONObject().put("being", being)
        if (conversation != null) b.put("conversation", conversation)
        return chat(JSONObject(call(post("/app/chats", b))))
    }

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

    private val bulk = http.newBuilder().readTimeout(120, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS).build()

    private fun pct(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    suspend fun upload(
        chatId: String, name: String, mime: String, size: Long, caption: String, clientId: String,
        open: () -> InputStream, onProgress: (Long) -> Unit
    ): Message = withContext(Dispatchers.IO) {
        val body = object : RequestBody() {
            override fun contentType() = mime.ifBlank { "application/octet-stream" }.toMediaTypeOrNull()
            override fun contentLength() = size
            override fun writeTo(sink: BufferedSink) {
                open().use { input ->
                    val buf = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        sink.write(buf, 0, n)
                        total += n
                        onProgress(total)
                    }
                }
            }
        }
        val rb = req("/app/chats/${enc(chatId)}/files").post(body)
            .header("X-Filename", pct(name)).header("X-Id", clientId)
        if (caption.isNotBlank()) rb.header("X-Caption", pct(caption))
        bulk.newCall(rb.build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw failure(r.code, text)
            parseMessage(JSONObject(text).getJSONObject("message"))
        }
    }

    suspend fun download(fileId: String, dest: File, onProgress: (Long, Long) -> Unit) = withContext(Dispatchers.IO) {
        bulk.newCall(req("/app/files/${enc(fileId)}").build()).execute().use { r ->
            if (!r.isSuccessful) throw failure(r.code, r.body?.string().orEmpty())
            val total = r.body?.contentLength() ?: -1L
            dest.parentFile?.mkdirs()
            val tmp = File(dest.path + ".part")
            r.body!!.byteStream().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(65536)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            }
            dest.delete()
            tmp.renameTo(dest)
        }
    }

    private fun updateOf(o: JSONObject, channel: String) =
        UpdateInfo(o.optString("versionName"), o.optLong("versionCode"), o.optLong("size"), o.optString("file_id"), channel)

    /**
     * The stable and candidate builds the node offers. A flat answer is stable; a candidate missing
     * from the answer is asked for with ?channel=candidate. Null means the node offers none.
     */
    suspend fun updates(): Pair<UpdateInfo?, UpdateInfo?> {
        val o = try { JSONObject(call(req("/app/update"))) } catch (e: ApiException) {
            if (e.code != 404) throw e
            null
        }
        var stable: UpdateInfo? = null
        var candidate: UpdateInfo? = null
        if (o != null) {
            val s = o.optJSONObject("stable")
            val c = o.optJSONObject("candidate")
            if (s != null || c != null) {
                stable = s?.let { updateOf(it, "stable") }
                candidate = c?.let { updateOf(it, "candidate") }
            } else {
                stable = updateOf(o, "stable")
            }
        }
        if (candidate == null) {
            candidate = try {
                updateOf(JSONObject(call(req("/app/update?channel=candidate"))), "candidate")
            } catch (e: ApiException) {
                if (e.code in 400..499) null else throw e
            }
        }
        return stable to candidate
    }

    // ---- peer links between nodes (operator only) ----

    suspend fun peers(): List<PeerRow> {
        val text = call(req("/app/peers")).trim()
        val a = if (text.startsWith("[")) JSONArray(text) else JSONObject(text).optJSONArray("peers") ?: JSONArray()
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            PeerRow(str(o, "name"), str(o, "url"), str(o, "status"), str(o, "last_sync"), str(o, "last_error"))
        }
    }

    suspend fun peersInvite(name: String? = null): Invite {
        val b = JSONObject()
        if (!name.isNullOrBlank()) b.put("name", name)
        val o = JSONObject(call(post("/app/peers/invite", b)))
        return Invite(str(o, "code"), str(o, "url"), str(o, "node"))
    }

    /** Ask this node to dial another node with the code that node issued. */
    suspend fun peersLink(url: String, code: String) {
        call(post("/app/peers", JSONObject().put("url", url).put("code", code)))
    }

    suspend fun peersDelete(name: String) {
        call(req("/app/peers/${enc(name)}").delete())
    }

    // ---- phone limb ----

    suspend fun postPhoneNotifications(items: JSONArray) {
        call(req("/app/phone/notifications").post(items.toString().toRequestBody(JSON)))
    }

    suspend fun postPhoneResult(id: String, ok: Boolean, data: JSONObject?, error: String?) {
        val b = JSONObject().put("id", id).put("ok", ok)
        if (ok && data != null) b.put("data", data)
        if (!ok) b.put("error", error ?: "failed")
        call(post("/app/phone/results", b))
    }

    // ---- notes ----

    private fun remoteNote(o: JSONObject) = app.egpt.android.data.RemoteNote(
        o.optString("id"), o.optLong("created"), o.optLong("updated"), o.optInt("rev"),
        o.optBoolean("deleted"), o.optString("body"), o.optJSONObject("outbox")
    )

    suspend fun notes(since: Long): Pair<List<app.egpt.android.data.RemoteNote>, Long> {
        val o = JSONObject(call(req("/app/notes?since=$since")))
        val a = o.optJSONArray("notes") ?: JSONArray()
        return (0 until a.length()).map { remoteNote(a.getJSONObject(it)) } to o.optLong("now")
    }

    suspend fun putNote(id: String, body: String, baseRev: Int, outbox: JSONObject?): PutResult {
        val b = JSONObject().put("body", body).put("base_rev", baseRev)
        if (outbox != null) b.put("outbox", outbox)
        val o = JSONObject(call(req("/app/notes/${enc(id)}").put(b.toString().toRequestBody(JSON))))
        return PutResult(remoteNote(o.getJSONObject("note")), o.optBoolean("conflict", false))
    }

    suspend fun deleteNote(id: String, baseRev: Int): PutResult {
        val b = JSONObject().put("base_rev", baseRev)
        val o = JSONObject(call(req("/app/notes/${enc(id)}").delete(b.toString().toRequestBody(JSON))))
        return PutResult(remoteNote(o.getJSONObject("note")), o.optBoolean("conflict", false))
    }

    /** Node-wide event stream for notifications; resumes after `since`. */
    fun openEvents(since: String, listener: EventSourceListener, notes: Boolean = false, phone: Boolean = false): EventSource {
        val q = listOfNotNull(
            if (since.isNotBlank()) "since=${enc(since)}" else null,
            if (notes) "notes=1" else null,
            if (phone) "phone=1" else null
        ).joinToString("&")
        val rb = req("/app/events" + if (q.isNotEmpty()) "?$q" else "")
            .header("Accept", "text/event-stream")
        if (since.isNotBlank()) rb.header("Last-Event-ID", since)
        val client = http.newBuilder().readTimeout(70, TimeUnit.SECONDS).build()
        return EventSources.createFactory(client).newEventSource(rb.build(), listener)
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
