package app.egpt.android.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
import app.egpt.android.plugins.PluginInfo
import app.egpt.android.plugins.PluginLogic
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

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
/** One probe of /app/status: whether a node answered, and what it said ([status] null on a 401 or an unreadable answer). */
data class Probe(val up: Boolean, val status: NodeStatus?)
data class ChatInfo(val id: String, val title: String, val being: String, val lastTs: Long, val emoji: String = "",
    val conversation: String? = null, val kind: String = "", val person: String = ""
)
data class Contact(val kind: String, val id: String, val name: String, val emoji: String, val node: String)

val ChatInfo.isDm: Boolean get() = kind.equals("dm", true) || person.isNotBlank()

/** Emoji and name for a list row; a direct message with a person gets a person avatar. */
fun ChatInfo.display(): String =
    "${emoji.ifBlank { if (isDm) "\uD83D\uDC64" else "" }} ${title.ifBlank { person.ifBlank { being } }}".trim()
data class Conversation(val conversation: String, val title: String, val surface: String)
/** A row of GET /app/conversations: [beings] has the conversation's default first. */
data class ConversationInfo(val conversation: String, val title: String, val surface: String, val beings: List<Being>, val lastTs: Long)
data class FileInfo(val id: String, val name: String, val size: Long, val mime: String)
data class Message(
    val seq: Long, val id: String, val from: String, val text: String, val ts: Long,
    val edited: Boolean, val file: FileInfo? = null
)
data class UpdateInfo(
    val versionName: String, val versionCode: Long, val size: Long, val fileId: String,
    val channel: String = "stable"
)
/** A GET /app/notes answer; [replicas] are the other nodes that share the notes folder with this one, named as /app/status names them (absent on older nodes). */
data class NotesPage(val notes: List<app.egpt.android.data.RemoteNote>, val now: Long, val replicas: List<String> = emptyList())
data class PutResult(val note: app.egpt.android.data.RemoteNote, val conflict: Boolean)
data class PairResult(val token: String, val nodeName: String, val nodeVersion: String, val role: String = "", val you: String = "")

/** The node's GET /app/diary/<day> answer as the timeline items. */
fun parseDiary(raw: String): List<app.egpt.android.notes.DiaryItem> {
    val a = JSONArray(raw)
    return (0 until a.length()).map {
        val o = a.getJSONObject(it)
        app.egpt.android.notes.DiaryItem(
            ts = o.optLong("ts"),
            kind = o.optString("kind"),
            title = o.optString("title").ifBlank { o.optString("name") },
            chatTitle = o.optJSONObject("chat")?.optString("title")?.ifBlank { null },
            url = o.optString("url").ifBlank { null },
            note = o.optString("note").ifBlank { null },
            from = o.optString("from").ifBlank { null },
            caption = o.optString("caption").ifBlank { null },
            thumbUrl = o.optString("thumb_url").ifBlank { null },
            chatId = o.optJSONObject("chat")?.optString("id")?.ifBlank { null },
            hit = o.optJSONObject("msg")?.put("marks", JSONArray())?.toString()
        )
    }
}

/** The days of a month with something in their timeline. */
fun parseDiaryMonth(raw: String): Set<java.time.LocalDate> {
    val a = JSONObject(raw).getJSONArray("days")
    return (0 until a.length()).map { java.time.LocalDate.parse(a.getString(it)) }.toSet()
}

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

/** One of the [count] files of one Send: the node hands the being one line for all of them. */
data class UploadBatch(val id: String, val count: Int, val index: Int)

/** Client for the eGPT node `app` limb (API v0.1). `token` is null only for pairing. */
class NodeApi(baseUrl: String, private val token: String?) {
    private val base = baseUrl.trim().trimEnd('/')
    val baseUrl: String get() = base
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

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
    suspend fun probe(): Boolean = probeStatus().up

    /** [probe], keeping what the node said: with the token, one request serves reach, health and beings. */
    suspend fun probeStatus(): Probe = withContext(Dispatchers.IO) {
        val quick = http.newBuilder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).build()
        try {
            quick.newCall(req("/app/status").build()).execute().use { r ->
                val said = if (!r.isSuccessful) null else try { parseStatus(JSONObject(r.body?.string().orEmpty())) } catch (e: Exception) { null }
                Probe(r.isSuccessful || r.code == 401, said)
            }
        } catch (e: IOException) {
            Probe(false, null)
        }
    }

    /** GET /app/[path] for a page (see [NodeReads]): status and body, status 0 when there was no answer within 10 s. */
    suspend fun read(path: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        val once = http.newBuilder().callTimeout(10, TimeUnit.SECONDS).followRedirects(false).build()
        try {
            once.newCall(req("/app/$path").build()).execute().use { r -> r.code to r.body?.string().orEmpty() }
        } catch (e: Exception) {
            0 to ""
        }
    }

    suspend fun status(): NodeStatus = parseStatus(JSONObject(call(req("/app/status"))))

    private fun parseStatus(o: JSONObject): NodeStatus {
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

    /** Every conversation with a being on it (operator devices; others get 403). */
    suspend fun allConversations(): List<ConversationInfo> {
        val a = JSONArray(call(req("/app/conversations")))
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            val bs = o.optJSONArray("beings") ?: JSONArray()
            ConversationInfo(
                str(o, "conversation"), str(o, "title"), str(o, "surface"),
                (0 until bs.length()).map { i -> bs.getJSONObject(i).let { b -> Being(str(b, "handle"), str(b, "emoji"), "") } },
                o.optLong("last_ts")
            )
        }
    }

    /** How far the operator has read, {key: [ts, n]} (operator devices; older nodes: 404). */
    suspend fun seen(): JSONObject? = JSONObject(call(req("/app/seen"))).optJSONObject("seen")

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

    /** The door already open on a conversation, else a new one with its default being. */
    suspend fun openDoor(conversation: String): ChatInfo =
        chat(JSONObject(call(post("/app/chats", JSONObject().put("conversation", conversation)))))

    suspend fun send(chatId: String, text: String, clientId: String, note: Boolean = false): Message {
        val b = JSONObject().put("text", text).put("id", clientId)
        if (note) b.put("note", true)
        val o = JSONObject(call(post("/app/chats/${enc(chatId)}/messages", b)))
        return parseMessage(o.getJSONObject("message"))
    }

    /** Answers an open /question: "yes", "no" or a choice's number. True answered, false already answered or expired. */
    suspend fun answerPending(chatId: String, id: String, answer: String): Boolean {
        val b = JSONObject().put("answer", answer.toIntOrNull() ?: answer)
        return try { call(post("/app/pending/${enc(chatId)}/${enc(id)}", b)); true }
        catch (e: ApiException) { if (e.code == 410) false else throw e }
    }

    private val bulk = http.newBuilder().readTimeout(120, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS).build()

    private fun pct(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    suspend fun upload(
        chatId: String, name: String, mime: String, size: Long, caption: String, clientId: String,
        open: () -> InputStream, voice: Boolean = false, batch: UploadBatch? = null, onProgress: (Long) -> Unit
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
        if (voice) rb.header("X-Voice", "1")
        batch?.let { rb.header("X-Batch", it.id).header("X-Batch-Count", it.count.toString()).header("X-Batch-Index", it.index.toString()) }
        bulk.newCall(rb.build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw failure(r.code, text)
            parseMessage(JSONObject(text).getJSONObject("message"))
        }
    }

    /** The node's own whisper over [open]'s audio: the text, "" when it could not. Slow audio gets a long read timeout. */
    suspend fun transcribe(name: String, mime: String, size: Long, open: () -> InputStream): String = withContext(Dispatchers.IO) {
        val rb = req("/app/transcribe").post(streamBody(mime, size, open)).header("X-Filename", pct(name))
        slow.newCall(rb.build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw failure(r.code, text)
            JSONObject(text).optString("text").trim()
        }
    }

    /** Attaches a file to note [id] (which the node must already have): kept beside it, a link added to its body. */
    suspend fun noteFile(id: String, name: String, mime: String, size: Long, open: () -> InputStream) = withContext(Dispatchers.IO) {
        val rb = req("/app/notes/${enc(id)}/files").post(streamBody(mime, size, open)).header("X-Filename", pct(name))
        bulk.newCall(rb.build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw failure(r.code, text)
        }
    }

    /** The bytes at [url]; the bearer goes only to this node's own address. */
    suspend fun fetch(url: String, maxBytes: Long = 25L * 1024 * 1024): ByteArray = withContext(Dispatchers.IO) {
        val rb = Request.Builder().url(url)
        if (token != null && url.startsWith("$base/")) rb.header("Authorization", "Bearer $token")
        http.newCall(rb.build()).execute().use { r ->
            if (!r.isSuccessful) throw failure(r.code, "")
            val body = r.body!!
            if (body.contentLength() > maxBytes) throw IOException("image too large")
            body.bytes()
        }
    }

    private val slow = http.newBuilder().readTimeout(15, TimeUnit.MINUTES).writeTimeout(120, TimeUnit.SECONDS).build()

    private fun streamBody(mime: String, size: Long, open: () -> InputStream) = object : RequestBody() {
        override fun contentType() = mime.ifBlank { "application/octet-stream" }.toMediaTypeOrNull()
        override fun contentLength() = size
        override fun writeTo(sink: BufferedSink) {
            open().use { input ->
                val buf = ByteArray(65536)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    sink.write(buf, 0, n)
                }
            }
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

    // ---- plugins ----

    /** The plugin tabs the node offers; a 404 (an older node) means none. */
    suspend fun plugins(): List<PluginInfo> {
        val text = try { call(req("/app/plugins")) } catch (e: ApiException) {
            if (e.code == 404) return emptyList()
            throw e
        }
        val a = JSONArray(text)
        return (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { o ->
                PluginLogic.info(
                    str(o, "name"), str(o, "title"),
                    if (o.isNull("pending")) null else o.optInt("pending"),
                    if (o.isNull("up")) null else o.optBoolean("up")
                )
            }
        }
    }

    /** A fresh temporary pass for a plugin: the path (relative to the node) to load. */
    suspend fun pluginOpen(name: String): String =
        JSONObject(call(post("/app/plugins/${enc(name)}/open", JSONObject()))).getString("url")

    // ---- notes ----

    private fun remoteNote(o: JSONObject) = app.egpt.android.data.RemoteNote(
        o.optString("id"), o.optLong("created"), o.optLong("updated"), o.optInt("rev"),
        o.optBoolean("deleted"), o.optString("body"), o.optJSONObject("outbox")
    )

    suspend fun notesPage(since: Long): NotesPage {
        val o = JSONObject(call(req("/app/notes?since=$since")))
        val a = o.optJSONArray("notes") ?: JSONArray()
        val r = o.optJSONArray("replicas")
        val replicas = if (r == null) emptyList() else (0 until r.length()).mapNotNull { r.optString(it, "").takeIf { n -> n.isNotBlank() } }
        return NotesPage((0 until a.length()).map { remoteNote(a.getJSONObject(it)) }, o.optLong("now"), replicas)
    }

    suspend fun notes(since: Long): Pair<List<app.egpt.android.data.RemoteNote>, Long> = notesPage(since).let { it.notes to it.now }

    suspend fun putNote(id: String, body: String, baseRev: Int, outbox: JSONObject?): PutResult {
        val b = JSONObject().put("body", body).put("base_rev", baseRev)
        if (outbox != null) b.put("outbox", outbox)
        val o = JSONObject(call(req("/app/notes/${enc(id)}").put(b.toString().toRequestBody(JSON))))
        return PutResult(remoteNote(o.getJSONObject("note")), o.optBoolean("conflict", false))
    }

    /** The day's timeline, raw JSON (see [parseDiary]); [tzMin]: minutes east of UTC where the day is kept. */
    suspend fun diary(day: String, tzMin: Int): String = call(req("/app/diary/${enc(day)}?tz=$tzMin"))

    /** The days of [month] (YYYY-MM) with something in their timeline, raw JSON (see [parseDiaryMonth]). */
    suspend fun diaryMonth(month: String, zone: String): String = call(req("/app/diary/${enc(month)}?zone=${enc(zone)}"))

    suspend fun deleteNote(id: String, baseRev: Int): PutResult {
        val b = JSONObject().put("base_rev", baseRev)
        val o = JSONObject(call(req("/app/notes/${enc(id)}").delete(b.toString().toRequestBody(JSON))))
        return PutResult(remoteNote(o.getJSONObject("note")), o.optBoolean("conflict", false))
    }

    /** A chat's messages past [since], as the node's raw JSON {seq, messages}. */
    suspend fun chatMessages(chatId: String, since: Long): String = call(req("/app/chats/${enc(chatId)}/messages?since=$since"))

    /** One chat's own event stream: each message as it is posted, edited, settled; resumes after [since]. */
    fun openChatEvents(chatId: String, since: Long, listener: EventSourceListener): EventSource {
        val rb = req("/app/chats/${enc(chatId)}/events?since=$since").header("Accept", "text/event-stream").header("Last-Event-ID", since.toString())
        val client = http.newBuilder().readTimeout(70, TimeUnit.SECONDS).build()
        return EventSources.createFactory(client).newEventSource(rb.build(), listener)
    }

    /** Node-wide event stream for notifications; resumes after `since`. */
    fun openEvents(since: String, listener: EventSourceListener, notes: Boolean = false, phone: Boolean = false, plugins: Boolean = false, health: Boolean = false, seen: Boolean = false): EventSource {
        val q = listOfNotNull(
            if (since.isNotBlank()) "since=${enc(since)}" else null,
            if (notes) "notes=1" else null,
            if (phone) "phone=1" else null,
            if (plugins) "plugins=1" else null,
            if (health) "health=1" else null,
            if (seen) "seen=1" else null
        ).joinToString("&")
        val rb = req("/app/events" + if (q.isNotEmpty()) "?$q" else "")
            .header("Accept", "text/event-stream")
        if (since.isNotBlank()) rb.header("Last-Event-ID", since)
        val client = http.newBuilder().readTimeout(70, TimeUnit.SECONDS).build()
        return EventSources.createFactory(client).newEventSource(rb.build(), listener)
    }
}
