package app.egpt.android.net

import app.egpt.android.phone.JsonText
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** egptNative.nodeRead(): what a page may GET from a linked node, and how the answer reaches it. */
object NodeReads {
    const val AT_ONCE = 6
    private val PATHS = setOf("chats", "conversations", "pending", "node/work")

    /** [path] is what follows /app/. */
    fun allowedPath(path: String): Boolean {
        if (path.any { it.isISOControl() || it == '#' || it == '\\' } || ".." in path || "//" in path) return false
        return path in PATHS || (path.startsWith("search?") && path.length > "search?".length)
    }

    /** Run in the asking document: only a document that carries the mark hears the answer, so a new page gets nothing. */
    fun mark(id: String): String {
        val q = JsonText.write(id)
        return "(function(){var m=window.__egptReads=window.__egptReads||{};m[$q]=(m[$q]||0)+1})()"
    }

    fun answer(id: String, status: Int, body: String): String {
        val q = JsonText.write(id)
        val detail = JsonText.write(mapOf("id" to id, "status" to status, "body" to body))
        return "(function(){var m=window.__egptReads;if(!m||!m[$q])return;m[$q]--;" +
            "window.dispatchEvent(new CustomEvent('egpt-node-read',{detail:$detail}))})()"
    }
}

/** One page's reads: at most [limit] under way, the rest wait their turn. */
class ReadSlots(limit: Int = NodeReads.AT_ONCE) {
    private val slots = Semaphore(limit)
    suspend fun <T> run(read: suspend () -> T): T = slots.withPermit { read() }
}
