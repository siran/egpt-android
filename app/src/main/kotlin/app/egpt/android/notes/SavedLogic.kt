package app.egpt.android.notes

import org.json.JSONObject
import org.json.JSONTokener

/** Where a saved message came from, as the web's saved.js writes it. */
data class SavedRef(
    val conversation: String?,
    val wid: String?,
    val ts: Long,
    val who: String,
    val mine: Boolean,
    val title: String,
    val surface: String,
    /** An own chat (no [conversation]) and the node it is on. */
    val chat: String? = null,
    val node: String? = null,
    val trunc: Boolean = false
)

data class Saved(val ref: SavedRef, val text: String)

/** Saved messages: notes `saved-<hash>` whose body ends in an `egpt-saved:` block, or the older one-line JSON. */
object SavedLogic {
    private const val MARK = "egpt-saved: "
    private val ID = Regex("saved-[0-9a-z]{22}")
    private val KEY = Regex("^[ \\t]+([A-Za-z_]\\w*):[ \\t]*([^\\n\\r\\u2028\\u2029]*?)[ \\t]*$")
    private val NUMBER = Regex("-?[0-9]+(?:\\.[0-9]+)?")

    /** A conflict copy's id is longer, so it is not one. */
    fun isSavedId(id: String) = ID.matches(id)

    fun parseBody(body: String): Saved? {
        val lines = body.replace(Regex("\\r\\n?"), "\n").split("\n")
        val at = lines.indexOfLast { it.startsWith(MARK) || it.trimEnd() == MARK.trim() }
        if (at < 0) return null
        val ref: Map<String, Any?> = if (lines[at].startsWith(MARK)) {
            val o = json(lines[at].substring(MARK.length)) as? JSONObject ?: return null
            o.keys().asSequence().associateWith { k -> o.opt(k).takeIf { it != JSONObject.NULL } }
        } else {
            val m = LinkedHashMap<String, Any?>()
            for (l in lines.drop(at + 1)) {
                val g = KEY.find(l) ?: break
                m[g.groupValues[1]] = unscalar(g.groupValues[2])
            }
            m
        }
        val ts = (ref["ts"] as? Number)?.toDouble()?.takeIf { !it.isNaN() && !it.isInfinite() } ?: return null
        val title = ref["title"] as? String ?: return null
        fun text(k: String): String? = ref[k]?.toString()?.takeIf { it.isNotEmpty() }
        val quote = lines.drop(lines.indexOfFirst { it.startsWith(">") }.coerceAtLeast(0))
            .takeWhile { it.startsWith(">") }.joinToString("\n") { it.removePrefix(">").removePrefix(" ") }
        return Saved(
            SavedRef(
                text("conversation"), text("wid"), ts.toLong(), text("who").orEmpty(), ref["mine"] == true, title,
                text("surface") ?: "app", text("chat"), text("node"), ref["trunc"] == true
            ),
            quote
        )
    }

    /** The whole of [s] as one JSON value, else null. */
    private fun json(s: String): Any? = try {
        val t = JSONTokener(s)
        t.nextValue().takeIf { t.nextClean() == '\u0000' }
    } catch (_: Exception) {
        null
    }

    private fun unscalar(v: String): Any? = when {
        v.length >= 2 && v.startsWith("\"") && v.endsWith("\"") -> json(v) as? String ?: v
        v.length >= 2 && v.startsWith("'") && v.endsWith("'") -> v.substring(1, v.length - 1).replace("''", "'")
        v == "null" || v == "~" -> null
        v == "true" -> true
        v == "false" -> false
        NUMBER.matches(v) -> v.toDouble().let { d -> if (d % 1.0 == 0.0) v.toLongOrNull() ?: d else d }
        else -> v
    }

    /** A saved message's conversation; an own chat's id is its node's. */
    fun chatKey(r: SavedRef): String = r.conversation ?: "${r.node.orEmpty()}/${r.chat ?: r.title}"

    /** The conversations saved from, in the order of [refs]. */
    fun chatsOf(refs: List<SavedRef>): List<DiaryChat> =
        DiaryLogic.chats(refs.filter { it.title.isNotBlank() }.map { ChatSeen(chatKey(it), it.title, it.surface) })

    /** The message as the page's #/goto/ takes it: a door's line is found by wid, an own chat's by time and text. */
    fun hit(s: Saved): String {
        val r = s.ref
        val o = JSONObject()
        if (r.conversation != null && r.wid != null) o.put("wid", r.wid)
        o.put("ts", r.ts).put("who", r.who)
        if (r.mine) o.put("mine", true)
        o.put("text", s.text).put("marks", org.json.JSONArray())
        if (r.trunc) o.put("trunc", true)
        return o.toString()
    }

    /**
     * The node a tap opens [ref] on: a door's on [home]; an own chat's on the paired node it names, null when that one
     * is not paired (opening it elsewhere would show another chat of the same id).
     */
    fun <T> nodeFor(ref: SavedRef, paired: List<T>, name: (T) -> String, home: T?): T? =
        if (ref.conversation != null || ref.node == null) home
        else paired.firstOrNull { name(it) == ref.node }

    /** The node to name on a row that cannot be opened. */
    fun elsewhere(ref: SavedRef, paired: List<String>): String? =
        ref.node?.takeIf { ref.conversation == null && it !in paired }
}
