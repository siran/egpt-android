package app.egpt.android.notes

import app.egpt.android.data.Note

/**
 * Pinned notes: one reserved note, [ID], listing the pinned note ids one per line, so the pins ride the ordinary note
 * sync to every device and node. The note itself is never shown in the list.
 */
object PinsLogic {
    const val ID = "app-pins"
    private const val HEADER = "# Pinned notes"

    /** Also true for a conflict copy of it. */
    fun isPinsNote(id: String) = id == ID || id.startsWith("$ID-")

    fun parse(body: String?): List<String> =
        body.orEmpty().lines().mapNotNull { l -> l.trim().takeIf { it.startsWith("- ") }?.substring(2)?.trim()?.takeIf { it.isNotEmpty() } }.distinct()

    fun render(ids: List<String>): String = HEADER + "\n\n" + ids.joinToString("") { "- $it\n" }

    /** Pins [id] at the end, or unpins it. */
    fun toggle(ids: List<String>, id: String): List<String> = if (id in ids) ids - id else ids + id

    /** The pinned notes first, in pin order, then the others as given; the pins note itself and ids not found drop out. */
    fun order(notes: List<Note>, pins: List<String>): List<Note> {
        val shown = notes.filter { !isPinsNote(it.id) }
        val byId = shown.associateBy { it.id }
        val pinned = pins.mapNotNull { byId[it] }
        val set = pinned.map { it.id }.toSet()
        return pinned + shown.filter { it.id !in set }
    }

    /**
     * Both sides changed the pins: the node's order, then what only this device pinned. With the [base] last agreed, a pin this device
     * removed stays removed (it is not brought back by the node's older list).
     */
    fun merge(remote: String, local: String, base: String? = null): String {
        val unpinned = if (base == null) emptySet() else parse(base).toSet() - parse(local).toSet()
        return render((parse(remote) + parse(local)).distinct().filter { it !in unpinned })
    }
}
