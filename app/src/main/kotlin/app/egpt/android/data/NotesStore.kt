package app.egpt.android.data

import android.content.Context
import kotlinx.coroutines.flow.MutableSharedFlow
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

/**
 * `rev` is the node's revision this copy is based on (0 = never synced with the current home node);
 * `dirty` means local changes still have to be pushed.
 */
data class Note(
    val id: String,
    val text: String,
    val updatedAt: Long,
    val outbox: Outbox? = null,
    val rev: Int = 0,
    val created: Long = updatedAt,
    val deleted: Boolean = false,
    val dirty: Boolean = true
) {
    val title: String get() = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.trimStart('#', ' ') ?: "(empty)"
    val isConflict: Boolean get() = "-conflict-" in id
}

/** A note as the node reports it. */
data class RemoteNote(
    val id: String,
    val created: Long,
    val updated: Long,
    val rev: Int,
    val deleted: Boolean,
    val body: String,
    val outbox: JSONObject?
)

/**
 * Local copy of the notes: the offline cache of what lives on the home node. One instance per process.
 * Deleted notes stay as tombstones until the delete has been pushed.
 */
class NotesStore private constructor(private val file: File) {
    private var raw: List<Note> = load()
    private val _notes = MutableStateFlow(visible(raw))
    val notes: StateFlow<List<Note>> = _notes

    /** Emits after every local edit, so a sync can be scheduled. */
    val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    private fun visible(list: List<Note>) = list.filter { !it.deleted }.sortedByDescending { it.updatedAt }

    private fun load(): List<Note> = try {
        val arr = JSONArray(file.readText())
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val updated = o.getLong("updatedAt")
            Note(
                o.getString("id"), o.getString("text"), updated,
                o.optJSONObject("outbox")?.let { b ->
                    Outbox(
                        b.optString("nodeId"), b.optString("nodeName"), b.optString("chatId"), b.optString("label"),
                        b.optString("clientId"), b.optBoolean("sent"), b.optLong("sentAt")
                    )
                },
                o.optInt("rev", 0), o.optLong("created", updated), o.optBoolean("deleted", false), o.optBoolean("dirty", true)
            )
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun persist(list: List<Note>, local: Boolean) {
        val arr = JSONArray()
        list.forEach { n ->
            val o = JSONObject().put("id", n.id).put("text", n.text).put("updatedAt", n.updatedAt)
                .put("rev", n.rev).put("created", n.created).put("deleted", n.deleted).put("dirty", n.dirty)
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
        raw = list
        _notes.value = visible(list)
        if (local) changes.tryEmit(Unit)
    }

    fun get(id: String): Note? = _notes.value.firstOrNull { it.id == id }

    /** Everything including tombstones, for syncing. */
    fun all(): List<Note> = raw

    fun getRaw(id: String): Note? = raw.firstOrNull { it.id == id }

    @Synchronized
    fun save(id: String?, text: String): String {
        val nid = id ?: UUID.randomUUID().toString()
        val old = getRaw(nid)
        val now = System.currentTimeMillis()
        val note = Note(nid, text, now, old?.outbox, old?.rev ?: 0, old?.created ?: now, deleted = false, dirty = true)
        persist(raw.filter { it.id != nid } + note, true)
        return nid
    }

    @Synchronized
    fun saveOutbox(text: String, outbox: Outbox): String {
        val nid = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        persist(raw + Note(nid, text, now, outbox, 0, now, false, true), true)
        return nid
    }

    @Synchronized
    fun markSent(id: String) {
        val n = getRaw(id) ?: return
        val o = n.outbox ?: return
        persist(raw.map { if (it.id == id) n.copy(outbox = o.copy(sent = true, sentAt = System.currentTimeMillis()), dirty = true) else it }, true)
    }

    /** A note never synced is dropped at once; a synced one stays as a tombstone until the delete is pushed. */
    @Synchronized
    fun delete(id: String) {
        val n = getRaw(id) ?: return
        if (n.rev == 0) persist(raw.filter { it.id != id }, true)
        else persist(raw.map { if (it.id == id) n.copy(deleted = true, dirty = true, updatedAt = System.currentTimeMillis()) else it }, true)
    }

    // ---- sync side: these do not count as local edits ----

    @Synchronized
    fun removeHard(id: String) = persist(raw.filter { it.id != id }, false)

    /** Take the node's version of a note (clean). */
    @Synchronized
    fun applyRemote(r: RemoteNote, outbox: Outbox?) {
        val old = getRaw(r.id)
        val note = Note(r.id, r.body, r.updated, outbox ?: old?.outbox, r.rev, r.created, false, false)
        persist(raw.filter { it.id != r.id } + note, false)
    }

    /** After a push: clean if nothing changed meanwhile, otherwise still dirty on top of the new revision. */
    @Synchronized
    fun markPushed(id: String, sentText: String, rev: Int) {
        val n = getRaw(id) ?: return
        persist(raw.map { if (it.id == id) n.copy(rev = rev, dirty = n.text != sentText) else it }, false)
    }

    @Synchronized
    fun markClean(id: String, rev: Int) {
        val n = getRaw(id) ?: return
        persist(raw.map { if (it.id == id) n.copy(rev = rev, dirty = false) else it }, false)
    }

    /** The home node changed: everything must be merged into the new home, so it all counts as unsynced. */
    @Synchronized
    fun resetSyncState() {
        persist(raw.filter { !it.deleted }.map { it.copy(rev = 0, dirty = true) }, false)
    }

    companion object {
        @Volatile private var inst: NotesStore? = null

        fun get(ctx: Context): NotesStore = inst ?: synchronized(this) {
            inst ?: NotesStore(File(ctx.applicationContext.filesDir, "notes.json")).also { inst = it }
        }
    }
}
