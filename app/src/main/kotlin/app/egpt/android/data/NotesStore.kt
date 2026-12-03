package app.egpt.android.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** A note written while offline that is to be sent to a chat on a node when it answers again. */
data class Outbox(
    val nodeId: String,
    val nodeName: String,
    val chatId: String,
    val label: String,
    val clientId: String,
    val sent: Boolean = false,
    val sentAt: Long = 0
)

data class Note(val id: String, val text: String, val updatedAt: Long, val outbox: Outbox? = null) {
    val title: String get() = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "(empty)"
}

/** Notes kept in one JSON file in app-private storage; works fully offline. One instance per process. */
class NotesStore private constructor(private val file: File) {
    private val _notes = MutableStateFlow(load())
    val notes: StateFlow<List<Note>> = _notes

    private fun load(): List<Note> = try {
        val arr = JSONArray(file.readText())
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Note(
                o.getString("id"), o.getString("text"), o.getLong("updatedAt"),
                o.optJSONObject("outbox")?.let { b ->
                    Outbox(
                        b.optString("nodeId"), b.optString("nodeName"), b.optString("chatId"), b.optString("label"),
                        b.optString("clientId"), b.optBoolean("sent"), b.optLong("sentAt")
                    )
                }
            )
        }.sortedByDescending { it.updatedAt }
    } catch (e: Exception) {
        emptyList()
    }

    private fun persist(list: List<Note>) {
        val arr = JSONArray()
        list.forEach { n ->
            val o = JSONObject().put("id", n.id).put("text", n.text).put("updatedAt", n.updatedAt)
            n.outbox?.let {
                o.put(
                    "outbox", JSONObject().put("nodeId", it.nodeId).put("nodeName", it.nodeName).put("chatId", it.chatId)
                        .put("label", it.label).put("clientId", it.clientId).put("sent", it.sent).put("sentAt", it.sentAt)
                )
            }
            arr.put(o)
        }
        val tmp = File(file.path + ".tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
        _notes.value = list.sortedByDescending { it.updatedAt }
    }

    fun get(id: String): Note? = _notes.value.firstOrNull { it.id == id }

    @Synchronized
    fun save(id: String?, text: String): String {
        val nid = id ?: UUID.randomUUID().toString()
        val old = get(nid)
        persist(_notes.value.filter { it.id != nid } + Note(nid, text, System.currentTimeMillis(), old?.outbox))
        return nid
    }

    @Synchronized
    fun saveOutbox(text: String, outbox: Outbox): String {
        val nid = UUID.randomUUID().toString()
        persist(_notes.value + Note(nid, text, System.currentTimeMillis(), outbox))
        return nid
    }

    @Synchronized
    fun markSent(id: String) {
        val n = get(id) ?: return
        val o = n.outbox ?: return
        persist(_notes.value.map { if (it.id == id) n.copy(outbox = o.copy(sent = true, sentAt = System.currentTimeMillis())) else it })
    }

    @Synchronized
    fun delete(id: String) = persist(_notes.value.filter { it.id != id })

    companion object {
        @Volatile private var inst: NotesStore? = null

        fun get(ctx: Context): NotesStore = inst ?: synchronized(this) {
            inst ?: NotesStore(File(ctx.applicationContext.filesDir, "notes.json")).also { inst = it }
        }
    }
}
