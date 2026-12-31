package app.egpt.android.share

import app.egpt.android.net.Being
import app.egpt.android.target.Recipient
import java.text.Normalizer
import java.util.UUID

/** A conversation of one node that beings live in; [beings] has the default being first. */
data class GroupDest(
    val nodeId: String, val nodeName: String, val conversation: String, val title: String,
    val surface: String, val beings: List<Being>, val lastTs: Long
)

/** Where a share can go. [key] is what the recent list remembers. */
sealed interface ShareDest {
    val key: String
    data object Links : ShareDest { override val key = "links" }
    data object Notes : ShareDest { override val key = "notes" }
    data class Group(val g: GroupDest) : ShareDest { override val key = ShareDests.groupKey(g) }
    data class Own(val r: Recipient) : ShareDest { override val key = ShareDests.ownKey(r) }
}

/** A chosen chat, waiting for the note; [handle] is the being of a group that is addressed. */
data class ShareTo(val dest: ShareDest, val handle: String? = null)

object ShareDests {
    const val RECENT_MAX = 5
    private const val SEP = '\u001f'

    fun groupKey(g: GroupDest) = "g$SEP${g.nodeId}$SEP${g.conversation}"
    fun ownKey(r: Recipient) = "b$SEP${r.nodeId.orEmpty()}$SEP${r.id}"

    private fun fold(s: String) =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

    private fun hit(q: String, vararg fields: String) = q.isBlank() || fields.any { fold(it).contains(fold(q.trim())) }

    /** Groups matching [query] by title, network, node or a being's handle; newest first, ties by title. */
    fun groups(all: List<GroupDest>, query: String): List<GroupDest> =
        all.filter { g -> hit(query, g.title, g.surface, g.nodeName, *g.beings.map { it.handle }.toTypedArray()) }
            .sortedWith(compareByDescending<GroupDest> { it.lastTs }.thenBy { fold(it.title) })

    /** The beings' own chats and people matching [query], in the order the node gave them. */
    fun owns(all: List<Recipient>, query: String): List<Recipient> = all.filter { hit(query, it.label, it.id) }

    /** Whether a share offers the Notes: text always; files only with a node the notes are kept on ([synced]), which holds them. */
    fun notable(hasFiles: Boolean, text: String?, synced: Boolean): Boolean = if (hasFiles) synced else !text.isNullOrBlank()

    /** The remembered destinations that still exist, in memory order (newest first). */
    fun recents(keys: List<String>, groups: List<GroupDest>, owns: List<Recipient>, links: Boolean, notes: Boolean): List<ShareDest> {
        val byGroup = groups.associateBy { groupKey(it) }
        val byOwn = owns.associateBy { ownKey(it) }
        return keys.mapNotNull { k ->
            when {
                k == ShareDest.Links.key -> ShareDest.Links.takeIf { links }
                k == ShareDest.Notes.key -> ShareDest.Notes.takeIf { notes }
                else -> byGroup[k]?.let { ShareDest.Group(it) } ?: byOwn[k]?.let { ShareDest.Own(it) }
            }
        }
    }

    /** [key] first, once, at most [max] kept. */
    fun push(keys: List<String>, key: String, max: Int = RECENT_MAX): List<String> =
        (listOf(key) + keys.filter { it != key }).take(max)

    fun encode(keys: List<String>) = keys.joinToString("\n")
    fun decode(s: String?) = s.orEmpty().split('\n').filter { it.isNotBlank() }

    /** Step 2 is only asked when a group has several beings. */
    fun needsBeing(g: GroupDest) = g.beings.size > 1

    /** The being a group's share goes to when the choice is skipped: the first listed. */
    fun defaultBeing(g: GroupDest): Being? = g.beings.firstOrNull()

    /** The note, an empty line, then the shared text, with the being's handle in front of it all. No note: as [addressed]. */
    fun message(handle: String?, note: String, text: String): String {
        val n = note.trim()
        if (n.isEmpty()) return addressed(handle, text)
        return addressed(handle, listOf(n, text.trim()).filter { it.isNotEmpty() }.joinToString("\n\n"))
    }

    /** Several files are one message: the first carries the caption. */
    fun captions(count: Int, message: String): List<String> = List(count) { if (it == 0) message else "" }

    /** The same for every try of one share into one chat, so the node takes a retry only once. */
    fun clientId(seed: String, chatId: String, part: String): String =
        UUID.nameUUIDFromBytes("$seed $chatId $part".toByteArray()).toString()

    /** [text] with the being's handle in front, as one writes to a being in a group: "@handle text". No handle: unchanged. */
    fun addressed(handle: String?, text: String): String {
        val h = handle?.trim()?.trimStart('@')?.takeIf { it.isNotEmpty() } ?: return text
        val t = text.trim()
        if (t.startsWith("@$h", ignoreCase = true) && (t.length == h.length + 1 || !t[h.length + 1].isLetterOrDigit())) return t
        return if (t.isEmpty()) "@$h" else "@$h $t"
    }
}
