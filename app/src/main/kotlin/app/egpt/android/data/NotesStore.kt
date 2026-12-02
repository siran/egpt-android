package app.egpt.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class Note(val id: String, val text: String, val updatedAt: Long) {
    val title: String get() = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "(empty)"
}

/** Notes kept in one JSON file in app-private storage; works fully offline. */
class NotesStore(private val file: File) {
    private val _notes = MutableStateFlow(load())
    val notes: StateFlow<List<Note>> = _notes

    private fun load(): List<Note> = try {
        val arr = JSONArray(file.readText())
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Note(o.getString("id"), o.getString("text"), o.getLong("updatedAt"))
        }.sortedByDescending { it.updatedAt }
    } catch (e: Exception) {
        emptyList()
    }

    private fun persist(list: List<Note>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("text", it.text).put("updatedAt", it.updatedAt))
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
        persist(_notes.value.filter { it.id != nid } + Note(nid, text, System.currentTimeMillis()))
        return nid
    }

    @Synchronized
    fun delete(id: String) = persist(_notes.value.filter { it.id != id })
}
