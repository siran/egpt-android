package app.egpt.android.net

import app.egpt.android.Reach
import app.egpt.android.data.Pairing
import app.egpt.android.phone.JsonText

/** The beings of every linked node: what the web UI's strip is told, what is kept of it, and who may ask. */
object NodeBeings {
    /** Only a page served by a node where this device is an operator learns of, or opens, the other nodes. */
    fun allowed(page: Pairing?): Boolean = page != null && page.role.equals("operator", ignoreCase = true)

    /** A probe with no status (no answer, 401) keeps what was known. */
    fun afterProbe(known: List<Being>, status: NodeStatus?): List<Being> = status?.beings ?: known

    /** egptNative.nodeBeings(): the page's node first, then the app's order; "" for a page that may not know. */
    fun json(pageNode: String, nodes: List<Pairing>, reach: Map<String, Reach>, beings: Map<String, List<Being>>): String {
        if (!allowed(nodes.firstOrNull { it.id == pageNode })) return ""
        return JsonText.write(nodes.sortedBy { it.id != pageNode }.map { n ->
            mapOf(
                "node" to n.id,
                "name" to name(n),
                "here" to (n.id == pageNode),
                "up" to reach[n.id]?.up,
                "seen" to (reach[n.id]?.lastSeen ?: 0L),
                "beings" to beings[n.id].orEmpty().map { mapOf("handle" to it.handle, "name" to it.name, "emoji" to it.emoji) }
            )
        })
    }

    /** Equal keys: nothing a page would show differently. When last seen counts only for a node not known to be up. */
    fun changeKey(nodes: List<Pairing>, reach: Map<String, Reach>, beings: Map<String, List<Being>>): List<Any?> = nodes.map { n ->
        val r = reach[n.id]
        listOf(n.id, name(n), allowed(n), r?.up, if (r?.up == true) 0L else r?.lastSeen ?: 0L, beings[n.id].orEmpty())
    }

    /** The node egptNative.openBeing() goes to; null: do nothing. */
    fun target(pageNode: String, nodes: List<Pairing>, node: String, handle: String): Pairing? {
        if (handle.isBlank() || !allowed(nodes.firstOrNull { it.id == pageNode })) return null
        return nodes.firstOrNull { it.id == node }
    }

    /** A linked node a page of [pageNode] may read or open: this device is an operator on both. */
    fun linked(pageNode: String, nodes: List<Pairing>, node: String): Pairing? {
        if (!allowed(nodes.firstOrNull { it.id == pageNode })) return null
        return nodes.firstOrNull { it.id == node }?.takeIf { allowed(it) }
    }

    /** The node whose page shows the one Chats list: home if this device is an operator there, else the first where it is, else home. */
    fun listNode(nodes: List<Pairing>): Pairing? {
        val home = nodes.firstOrNull { it.home } ?: nodes.firstOrNull()
        return home?.takeIf { allowed(it) } ?: nodes.firstOrNull { allowed(it) } ?: home
    }

    private fun name(n: Pairing) = n.nodeName.ifBlank { "node" }

    /** One being a line, tab between its parts (no org.json: it is stubbed in JVM tests). */
    fun encode(beings: List<Being>): String =
        beings.filter { it.handle.isNotBlank() }.joinToString("\n") { "${clean(it.handle)}\t${clean(it.emoji)}\t${clean(it.name)}" }

    fun decode(s: String?): List<Being> = s.orEmpty().split('\n').mapNotNull { line ->
        val p = line.split('\t')
        if (p.size == 3 && p[0].isNotBlank()) Being(p[0], p[1], p[2]) else null
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')
}
