package app.egpt.android.notes

/** The decisions of a notes sync, pure so they are tested without a node or a phone. */
object SyncMerge {
    enum class Kind { Plain, Links, Pins }

    class Side(val text: String, val deleted: Boolean)

    sealed interface Plan {
        /** Both sides already hold the same thing. */
        object Agreed : Plan

        /** The node's version (or its deletion) replaces the local one: the local note had not changed since they last agreed. */
        object Take : Plan

        /** The local note stays as it is and is pushed on the node's fresh revision; [copy] is the node's text to keep as a conflict copy, if any. */
        class Keep(val copy: String?) : Plan

        /** The two edits were joined: [text] becomes the local note and is pushed. */
        class Join(val text: String) : Plan

        /** A links note both sides changed (see LinksLog.merge). */
        object JoinLinks : Plan

        /** The pins note both sides changed (see PinsLogic.merge). */
        object JoinPins : Plan
    }

    /**
     * What to do with a note that exists here as [local] and on a node as [remote]. [base] is the text last agreed with that node (null when
     * unknown); [agreed] says the node has an entry for the note, and [localUnchanged] / [remoteUnchanged] that either side still matches
     * it; [same] that both hold the same thing. Nothing typed is dropped in any case: the worst outcome is a conflict copy.
     */
    fun decide(kind: Kind, local: Side, remote: Side, base: String?, agreed: Boolean, localUnchanged: Boolean, remoteUnchanged: Boolean, same: Boolean): Plan {
        if (same) return Plan.Agreed
        if (agreed && localUnchanged) return Plan.Take
        // deleted on one side, edited on the other: the edit stays
        if (remote.deleted) return Plan.Keep(null)
        if (local.deleted) return if (agreed && remoteUnchanged) Plan.Keep(null) else Plan.Take
        // the node's text is what was agreed and only its revision moved: the phone's text wins, nothing to keep
        if (agreed && remoteUnchanged) return Plan.Keep(null)
        when (kind) {
            Kind.Links -> return Plan.JoinLinks
            Kind.Pins -> return Plan.JoinPins
            Kind.Plain -> {}
        }
        // one text holds the other whole (the node has an earlier push of what the phone is typing): the longer one stands, nothing is lost
        val m = local.text.trim()
        val t = remote.text.trim()
        if (t.isEmpty()) return Plan.Keep(null)
        if (m.isEmpty()) return Plan.Join(remote.text)
        // (only when the shorter one took nothing out of the agreed text: a deletion is an edit, for the merge below)
        val o = base?.trim().orEmpty()
        if (m.contains(t) && t.contains(o)) return Plan.Keep(null)
        if (t.contains(m) && m.contains(o)) return Plan.Join(remote.text)
        // without the agreed text there is no telling who changed what: the phone's text stays, the node's is kept beside it
        val b = base ?: return Plan.Keep(remote.text)
        val merged = NoteMerge.merge(b, local.text, remote.text)
        return if (merged != null) Plan.Join(merged) else Plan.Keep(remote.text)
    }

    /** The node's answer to a stale PUT is its copy of what was pushed: `<id>-conflict-<device>-<ts>`, holding exactly [pushed]. */
    fun isOwnCopy(id: String, copyId: String, copyBody: String, pushed: String): Boolean =
        copyId != id && NoteMerge.isCopyOf(copyId, id) &&
            pushed.isNotBlank() && copyBody.trimEnd() == pushed.trimEnd()

    /**
     * The node's copy of [pushed] may be deleted only when that text is certainly in the note now: the phone's text was kept or joined
     * ([preserved] is what it was then) and was exactly [pushed], or the note holds [pushed] verbatim.
     */
    fun copyDeletable(pushed: String, preserved: String?, localNow: String?): Boolean {
        val p = pushed.trimEnd()
        if (p.isBlank()) return false
        return preserved?.trimEnd() == p || (localNow != null && localNow.contains(p))
    }

    /** True when a copy of [text] (any case of trailing blanks) already exists among [texts]; used so one conflict makes one copy. */
    fun hasCopy(texts: Collection<String>, text: String): Boolean = texts.any { it.trimEnd() == text.trimEnd() }

    /** Names as nodes report them, comparable: trimmed, lower case, blanks dropped. */
    fun names(raw: Collection<String>): Set<String> = raw.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

    /** Ids of the nodes ([id] to name) not yet synced in this run that a synced node says it shares the notes folder with. */
    fun replicasToSkip(nodes: List<Pair<String, String>>, replicas: Set<String>, done: Set<String>): Set<String> =
        nodes.filter { (id, name) -> id !in done && name.trim().lowercase().let { it.isNotEmpty() && it in replicas } }.map { it.first }.toSet()
}
