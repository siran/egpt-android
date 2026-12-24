package app.egpt.android.data

import android.content.Context
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import app.egpt.android.notes.NoteMerge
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

/** A deleted note stays as a tombstone until every syncing node has been told. */
data class Note(
    val id: String,
    val text: String,
    val updatedAt: Long,
    val outbox: Outbox? = null,
    val created: Long = updatedAt,
    val deleted: Boolean = false
) {
    val title: String get() = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.trimStart('#', ' ') ?: "(empty)"
    val isConflict: Boolean get() = "-conflict-" in id
}

/** A note as a node reports it. */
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
 * Local copy of the notes: the offline cache of what lives on the nodes. One instance per process.
 * What each node already has is tracked by [NotesSync], not here.
 */
class NotesStore private constructor(private val file: File) {
    @Volatile private var raw: List<Note> = load()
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
                o.optLong("created", updated), o.optBoolean("deleted", false)
            )
        }
    } catch (e: Exception) {
        // An unreadable file is set aside, not overwritten by the next save with nearly nothing.
        if (file.exists()) try { file.renameTo(File(file.path + ".corrupt")) } catch (_: Exception) {}
        emptyList()
    }

    private fun persist(list: List<Note>, local: Boolean) {
        val arr = JSONArray()
        list.forEach { n ->
            val o = JSONObject().put("id", n.id).put("text", n.text).put("updatedAt", n.updatedAt)
                .put("created", n.created).put("deleted", n.deleted)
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
        if (!tmp.renameTo(file)) {
            file.writeText(arr.toString())
            tmp.delete()
        }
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
        persist(raw.filter { it.id != nid } + Note(nid, text, now, old?.outbox, old?.created ?: now, false), true)
        return nid
    }

    /**
     * Writes [mine], an editor's text that began as [base], without overwriting what the store took in meanwhile (a sync, the widget, a voice
     * note): the two edits are joined; when they touch the same lines [mine], which somebody is typing, stays and the store's
     * text is kept as a conflict copy of the note. Returns the text the note holds now, which the editor should show.
     */
    @Synchronized
    fun saveMerged(id: String, base: String, mine: String): String {
        val cur = get(id)?.text
        if (cur == null || cur == base) { save(id, mine); return mine }
        val merged = NoteMerge.merge(base, mine, cur)
        if (merged != null) { if (merged != cur) save(id, merged); return merged }
        if (cur.isNotBlank() && !mine.contains(cur.trim())) save(NoteMerge.copyId(id, System.currentTimeMillis()), cur)
        save(id, mine)
        return mine
    }

    /** Runs [block] only if the note is still exactly [expected] (what a caller read earlier), so a sync never overwrites an edit made meanwhile. */
    @Synchronized
    fun <T> ifUnchanged(id: String, expected: Note?, block: () -> T): T? {
        val cur = getRaw(id)
        val same = if (cur == null || expected == null) cur == null && expected == null
            else cur.text == expected.text && cur.updatedAt == expected.updatedAt && cur.deleted == expected.deleted && cur.outbox == expected.outbox
        return if (same) block() else null
    }

    /** Rewrites one note from its current text (null if absent or deleted) under the store's lock, so a sync cannot slip in between. */
    @Synchronized
    fun edit(id: String, change: (String?) -> String): String = save(id, change(get(id)?.text))

    /** The client id is derived from the note id, so every device that replays the note dedupes alike. */
    @Synchronized
    fun saveOutbox(text: String, outbox: Outbox, id: String = UUID.randomUUID().toString()): String {
        val nid = id
        val now = System.currentTimeMillis()
        persist(raw + Note(nid, text, now, outbox.copy(clientId = "ob-$nid"), now, false), true)
        return nid
    }

    @Synchronized
    fun markSent(id: String) {
        val n = getRaw(id) ?: return
        val o = n.outbox ?: return
        persist(raw.map { if (it.id == id) n.copy(outbox = o.copy(sent = true, sentAt = System.currentTimeMillis())) else it }, true)
    }

    @Synchronized
    fun delete(id: String) {
        val n = getRaw(id) ?: return
        persist(raw.map { if (it.id == id) n.copy(deleted = true, updatedAt = System.currentTimeMillis()) else it }, true)
    }

    // ---- sync side: these do not count as local edits ----

    @Synchronized
    fun removeHard(id: String) = persist(raw.filter { it.id != id }, false)

    /** A node reported the note deleted. */
    @Synchronized
    fun tombstone(id: String) {
        val n = getRaw(id) ?: return
        persist(raw.map { if (it.id == id) n.copy(deleted = true) else it }, false)
    }

    /** Take a node's version of a note. */
    @Synchronized
    fun applyRemote(r: RemoteNote, outbox: Outbox?) {
        val old = getRaw(r.id)
        persist(raw.filter { it.id != r.id } + Note(r.id, r.body, r.updated, outbox ?: old?.outbox, r.created, false), false)
    }

    companion object {
        @Volatile private var inst: NotesStore? = null

        fun get(ctx: Context): NotesStore = inst ?: synchronized(this) {
            inst ?: NotesStore(File(ctx.applicationContext.filesDir, "notes.json")).also { inst = it }
        }
    }
}
