package app.egpt.android.data

import app.egpt.android.ui.Lang
import app.egpt.android.R
import android.content.Context
import app.egpt.android.links.LinksLog
import app.egpt.android.notes.NoteMerge
import app.egpt.android.notes.PinsLogic
import app.egpt.android.notes.SyncMerge
import app.egpt.android.net.ApiException
import app.egpt.android.net.NodeApi
import app.egpt.android.notify.Diag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The phone is the replicator between the operator nodes: it pulls from each, merges into the local copy,
 * and pushes what a node lacks with that node's own revision. Per node it remembers the `now` cursor and,
 * for each note, the revision and content it last saw there.
 *
 * When a node reports a revision conflict it keeps the pushed text as a copy of its own. The note is then not pushed to the
 * other nodes until the original has been re-read, so one conflict yields one copy, not one per node. The re-read never replaces
 * what the phone holds: the two texts are joined from the text last agreed with that node ([NoteBases]), or, when they cannot be,
 * the phone's text stays and the node's becomes the one conflict copy.
 *
 * A node may say which other nodes share its notes folder (`replicas`); those are skipped for the rest of the run.
 */
object NotesSync {
    private val lock = Mutex()
    val status = MutableStateFlow("")
    /** Whether the last run left a node behind: the list then says so up top. */
    val failed = MutableStateFlow(false)
    @Volatile var lastOkAt = 0L

    private const val DEL = "DEL"
    private const val THIRTY_DAYS = 30L * 24 * 3600 * 1000

    /** What a node last agreed to for a note: its revision, a hash of the content, and the key of the stored text ([NoteBases]; "" when unknown). */
    private data class Entry(val rev: Int, val hash: String, val base: String = "")

    /** The node's own copy of what was pushed (answer to a stale PUT), and the text pushed. */
    private class Copy(val note: RemoteNote, val pushed: String)

    private class State(val node: Pairing, var since: Long, val entries: MutableMap<String, Entry>)

    private class Result(val ok: Boolean, val conflicts: Set<String> = emptySet(), val error: String? = null, val replicas: Set<String> = emptySet())

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("notesync2", Context.MODE_PRIVATE)
    private fun hm(ms: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

    private fun load(ctx: Context, node: Pairing): State {
        val p = prefs(ctx)
        val map = mutableMapOf<String, Entry>()
        try {
            val o = JSONObject(p.getString("e.${node.id}", "{}"))
            o.keys().forEach { k ->
                val parts = o.getString(k).split('|', limit = 3)
                map[k] = Entry(parts[0].toInt(), parts.getOrElse(1) { "" }, parts.getOrElse(2) { "" })
            }
        } catch (_: Exception) {
        }
        return State(node, p.getLong("since.${node.id}", 0), map)
    }

    private fun save(ctx: Context, st: State) {
        val o = JSONObject()
        st.entries.forEach { (k, v) -> o.put(k, "${v.rev}|${v.hash}|${v.base}") }
        prefs(ctx).edit().putString("e.${st.node.id}", o.toString()).putLong("since.${st.node.id}", st.since).apply()
    }

    private fun hashOf(text: String, sent: Boolean): String {
        val d = MessageDigest.getInstance("SHA-1").digest((text.trimEnd() + "\u0000" + if (sent) "1" else "0").toByteArray())
        return d.take(8).joinToString("") { "%02x".format(it) }
    }

    private fun localHash(n: Note) = if (n.deleted) DEL else hashOf(n.text, n.outbox?.sent == true)

    private fun remoteHash(r: RemoteNote) = if (r.deleted) DEL else hashOf(r.body, (r.outbox?.optLong("sent_ts") ?: 0L) > 0)

    /** Nodes the notes are replicated across: the home node first, then every other operator node. */
    fun syncNodes(ctx: Context): List<Pairing> =
        PairingStore(ctx).all().filter { !it.guest && (it.home || it.role.equals("operator", ignoreCase = true)) }.sortedByDescending { it.home }

    suspend fun syncAll(ctx: Context): Boolean = lock.withLock {
        val store = NotesStore.get(ctx)
        val nodes = syncNodes(ctx)
        if (nodes.isEmpty()) {
            store.all().filter { it.deleted }.forEach { store.removeHard(it.id) }
            status.value = Lang.str(ctx, R.string.sync_local)
            failed.value = false
            return@withLock false
        }
        status.value = Lang.str(ctx, R.string.syncing)
        val results = LinkedHashMap<String, Result>()
        val unreachable = mutableSetOf<String>()
        val covered = mutableSetOf<String>()   // nodes a synced node shares its folder with: told through it, not synced themselves
        val names = nodes.map { it.id to it.nodeName }
        var loops = 0
        var again: Boolean
        do {
            again = false
            val skip = mutableSetOf<String>()
            for (n in nodes) {
                if (n.id in unreachable || n.id in covered) continue
                val r = syncNode(ctx, store, n, skip)
                results[n.id] = r
                if (!r.ok) unreachable += n.id
                else covered += SyncMerge.replicasToSkip(names, r.replicas, results.keys.toSet())
                if (r.conflicts.isNotEmpty()) { skip += r.conflicts; again = true }
            }
            loops++
        } while (again && loops < 3)

        tidy(ctx, store, nodes, covered)

        val home = nodes.first()
        val hr = results[home.id]
        val name = home.nodeName.ifBlank { Lang.str(ctx, R.string.home_node) }
        val others = nodes.drop(1).joinToString(", ") {
            val ok = results[it.id]?.ok == true || it.id in covered
            (it.nodeName.ifBlank { Lang.str(ctx, R.string.node_default) }) + " " + Lang.str(ctx, if (ok) R.string.ok_ else R.string.not_reachable_short)
        }
        if (hr?.ok == true) lastOkAt = System.currentTimeMillis()
        status.value = when {
            hr?.ok == true -> Lang.str(ctx, R.string.sync_ok, name, hm(lastOkAt)) + if (others.isNotEmpty()) " ($others)" else ""
            hr?.error != null -> Lang.str(ctx, R.string.sync_fail, name, hr.error) + if (others.isNotEmpty()) " ($others)" else ""
            else -> Lang.str(ctx, R.string.sync_unreachable, name) + if (others.isNotEmpty()) " ($others)" else ""
        }
        failed.value = nodes.any { results[it.id]?.ok != true && it.id !in covered }
        hr?.ok == true
    }

    private suspend fun syncNode(ctx: Context, store: NotesStore, node: Pairing, skip: Set<String>): Result {
        val st = load(ctx, node)
        val api = NodeApi(node.url, node.token)
        val name = node.nodeName.ifBlank { Lang.str(ctx, R.string.node_default) }
        val replicas = mutableSetOf<String>()
        return try {
            val page = api.notesPage(st.since)
            replicas += SyncMerge.names(page.replicas)
            pull(ctx, store, st, page.notes, emptySet())
            val conflicts = mutableSetOf<String>()
            val copies = mutableMapOf<String, Copy>()
            for (n in store.all().toList()) {
                if (n.id in skip) continue
                val lh = localHash(n)
                val e = st.entries[n.id]
                if (e != null && e.hash == lh) continue
                // One note that fails never stops the others: it stays unacknowledged, so the next sync pushes it again.
                try {
                    if (n.deleted) {
                        if (e == null) { st.entries[n.id] = Entry(0, DEL); continue }
                        val res = try { api.deleteNote(n.id, e.rev) } catch (ex: ApiException) {
                            if (ex.code != 404) throw ex
                            null   // the node no longer has it: nothing to delete there
                        }
                        if (res == null) st.entries[n.id] = Entry(e.rev, DEL)
                        else if (res.conflict) conflicts += n.id else st.entries[n.id] = Entry(res.note.rev, DEL)
                    } else {
                        val res = api.putNote(n.id, n.text, e?.rev ?: 0, outboxJson(n))
                        if (res.conflict) {
                            conflicts += n.id
                            if (SyncMerge.isOwnCopy(n.id, res.note.id, res.note.body, n.text)) copies[n.id] = Copy(res.note, n.text)
                        } else st.entries[n.id] = Entry(res.note.rev, lh, NoteBases.put(ctx, n.text))
                    }
                } catch (ex: ApiException) {
                    if (ex.code == 401 || ex.code == 403) throw ex
                    Diag.log(ctx, "notes sync: $name refused ${n.id.take(8)}: ${ex.message}")
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: IOException) {
                    throw ex
                } catch (ex: Exception) {
                    Diag.log(ctx, "notes sync: $name failed on ${n.id.take(8)}: ${ex.javaClass.simpleName} ${ex.message}")
                }
            }
            if (conflicts.isNotEmpty()) {
                val full = api.notesPage(0)
                replicas += SyncMerge.names(full.replicas)
                val kept = pull(ctx, store, st, full.notes, conflicts)
                dropCopies(ctx, store, st, api, name, copies, kept)
                st.since = full.now
            } else {
                st.since = page.now
            }
            Result(true, conflicts, replicas = replicas)
        } catch (e: ApiException) {
            Diag.log(ctx, "notes sync with $name: ${e.message}")
            Result(false, error = when (e.code) {
                401, 403 -> "rejected this device (${e.code})"
                404 -> "does not support notes sync yet"
                else -> e.message
            })
        } catch (e: IOException) {
            Diag.log(ctx, "notes sync with $name: not reachable")
            Result(false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.log(ctx, "notes sync with $name: ${e.javaClass.simpleName} ${e.message}")
            Result(false, error = e.message ?: e.javaClass.simpleName)
        } finally {
            // What the node acknowledged is remembered even when the run ends early (an error, a cancel); `since` moves only on a full run.
            save(ctx, st)
        }
    }

    /**
     * Merge a node's notes into the local copy. Ids in `force` are re-evaluated even if the node's revision looks known. The phone's
     * text is never replaced by a node's older one: see [SyncMerge.decide]. Returns, per id, the phone's text that is certain to be in
     * the note after this (kept or joined), which [dropCopies] needs.
     */
    private fun pull(ctx: Context, store: NotesStore, st: State, remote: List<RemoteNote>, force: Set<String>): Map<String, String> {
        val kept = mutableMapOf<String, String>()
        val nodes = PairingStore(ctx).all()
        for (r in remote) {
            val e = st.entries[r.id]
            val rh = remoteHash(r)
            if (r.id !in force && e != null && e.rev == r.rev && e.hash == rh) continue
            val l = store.getRaw(r.id)
            fun fresh() = Entry(r.rev, rh, if (r.deleted) "" else NoteBases.put(ctx, r.body))
            // Each take-over re-checks, inside the store's lock, that the local note is still what was read: an edit made
            // meanwhile is kept (and pushed by this sync) instead of being overwritten by the node's older copy.
            fun take(act: () -> Unit) { if (store.ifUnchanged(r.id, l) { act(); st.entries[r.id] = fresh() } == null) Diag.log(ctx, "notes sync: ${r.id.take(8)} edited meanwhile, kept") }
            if (l == null) {
                take { if (!r.deleted) store.applyRemote(r, outboxFrom(ctx, r, nodes)) }
                continue
            }
            val lh = localHash(l)
            val localUnchanged = e != null && lh == e.hash
            val kind = when {
                l.isConflict || l.deleted || r.deleted -> SyncMerge.Kind.Plain
                LinksLog.isLinksNote(r.id) -> SyncMerge.Kind.Links
                PinsLogic.isPinsNote(r.id) -> SyncMerge.Kind.Pins
                else -> SyncMerge.Kind.Plain
            }
            val base = if (e != null && !localUnchanged && e.base.isNotEmpty()) NoteBases.get(ctx, e.base) else null
            val plan = SyncMerge.decide(
                kind, SyncMerge.Side(l.text, l.deleted), SyncMerge.Side(r.body, r.deleted), base,
                agreed = e != null, localUnchanged = localUnchanged, remoteUnchanged = e != null && rh == e.hash, same = lh == rh
            )
            val joinedAt = maxOf(r.updated, l.updatedAt)
            when (plan) {
                is SyncMerge.Plan.Agreed -> st.entries[r.id] = fresh()
                is SyncMerge.Plan.Take -> take {
                    if (r.deleted) store.tombstone(l.id) else store.applyRemote(r, mergeOutbox(l.outbox, outboxFrom(ctx, r, nodes)))
                }
                is SyncMerge.Plan.Keep -> take {
                    plan.copy?.let { keepCopy(store, r.id, it, r.updated) }
                    if (!l.deleted) kept[r.id] = l.text
                }
                is SyncMerge.Plan.Join -> take {
                    store.applyRemote(r.copy(body = plan.text, updated = joinedAt), l.outbox)
                    kept[r.id] = l.text
                }
                // a links note both sides changed: the node's body plus the phone's missing links and edited notes, then pushed on the fresh rev
                is SyncMerge.Plan.JoinLinks -> take {
                    store.applyRemote(r.copy(body = LinksLog.merge(r.body, l.text, base), updated = joinedAt), l.outbox)
                    kept[r.id] = l.text
                }
                // the pins note: the node's pins plus the ones only this device made
                is SyncMerge.Plan.JoinPins -> take {
                    store.applyRemote(r.copy(body = PinsLogic.merge(r.body, l.text, base), updated = joinedAt), l.outbox)
                    kept[r.id] = l.text
                }
            }
        }
        return kept
    }

    /** The node's text, which the phone's replaces, is kept as one local conflict copy (the same text is never copied twice). */
    private fun keepCopy(store: NotesStore, id: String, text: String, stamp: Long) {
        if (text.isBlank()) return
        if (SyncMerge.hasCopy(store.all().filter { NoteMerge.isCopyOf(it.id, id) }.map { it.text }, text)) return
        val cid = NoteMerge.copyId(id, stamp)
        if (store.getRaw(cid) == null) store.save(cid, text)
    }

    /** Deletes, on the node, the copy it made of a pushed text, when that text is certainly in the note now. */
    private suspend fun dropCopies(ctx: Context, store: NotesStore, st: State, api: NodeApi, name: String, copies: Map<String, Copy>, kept: Map<String, String>) {
        for ((id, c) in copies) {
            val now = store.getRaw(id)?.takeIf { !it.deleted }?.text
            if (!SyncMerge.copyDeletable(c.pushed, kept[id], now)) continue
            try {
                val res = try { api.deleteNote(c.note.id, c.note.rev) } catch (ex: ApiException) {
                    if (ex.code != 404) throw ex
                    null
                }
                if (res != null && res.conflict) continue
                store.getRaw(c.note.id)?.takeIf { it.text.trimEnd() == c.pushed.trimEnd() }?.let { store.removeHard(it.id) }
                st.entries[c.note.id] = Entry(res?.note?.rev ?: c.note.rev, DEL)
            } catch (ex: ApiException) {
                if (ex.code == 401 || ex.code == 403) throw ex
                Diag.log(ctx, "notes sync: $name kept the conflict copy of ${id.take(8)}: ${ex.message}")
            }
        }
    }

    /** Forgets what is no longer needed: tombstones every node has been told about, and stored base texts nothing refers to. */
    private fun tidy(ctx: Context, store: NotesStore, nodes: List<Pairing>, covered: Set<String>) {
        val states = nodes.map { load(ctx, it) }
        val now = System.currentTimeMillis()
        for (n in store.all().filter { it.deleted }) {
            // a node left out as a replica is told through the one that named it
            val told = states.all { it.entries[n.id]?.hash == DEL || it.node.id in covered }
            if (told || now - n.updatedAt > THIRTY_DAYS) store.removeHard(n.id)
        }
        NoteBases.gc(ctx, states.flatMap { s -> s.entries.values.map { it.base } }.filter { it.isNotEmpty() }.toSet())
    }

    private fun outboxFrom(ctx: Context, r: RemoteNote, nodes: List<Pairing>): Outbox? {
        val o = r.outbox ?: return null
        val nodeName = o.optString("node")
        val chat = o.optString("chat")
        val sentTs = o.optLong("sent_ts")
        val node = nodes.firstOrNull { it.nodeName == nodeName }
        val label = node?.let { n -> ChatCache.load(ctx, n.id).firstOrNull { it.id == chat }?.title?.ifBlank { null } } ?: chat
        return Outbox(node?.id.orEmpty(), nodeName, chat, label, "ob-${r.id}", sentTs > 0, sentTs)
    }

    /** Keep the local outbox record, but take over "sent" if another device reported it. */
    private fun mergeOutbox(local: Outbox?, remote: Outbox?): Outbox? = when {
        local == null -> remote
        remote != null && remote.sent && !local.sent -> local.copy(sent = true, sentAt = remote.sentAt)
        else -> local
    }

    /** The node takes exactly {node, chat, sent_ts}; the label and client id stay local. */
    private fun outboxJson(n: Note): JSONObject? = n.outbox?.let {
        JSONObject().put("node", it.nodeName).put("chat", it.chatId).put("sent_ts", if (it.sent) it.sentAt else 0)
    }
}
