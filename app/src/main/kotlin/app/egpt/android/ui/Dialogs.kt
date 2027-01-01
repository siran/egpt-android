package app.egpt.android.ui

import app.egpt.android.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.egpt.android.data.Pairing
import app.egpt.android.links.LinkCleaner
import app.egpt.android.links.LinkDisplay
import app.egpt.android.target.Recipient
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.egpt.android.AppViewModel
import app.egpt.android.data.NotesSync
import app.egpt.android.share.ShareDest
import app.egpt.android.share.ShareDests
import app.egpt.android.share.ShareTo
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.platform.LocalContext

/** Pick a node (when there are several), then a being, then its own chat or one of its groups. */
@Composable
fun BeingPickerDialog(vm: AppViewModel, onDismiss: () -> Unit, onPick: (Recipient) -> Unit) {
    val nodes by vm.nodes.collectAsState()
    val recipients by vm.recipients.collectAsState()
    val conversations by vm.conversations.collectAsState()
    val busy by vm.busy.collectAsState()
    var node by remember { mutableStateOf<Pairing?>(null) }
    var being by remember { mutableStateOf<Recipient?>(null) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(nodes) {
        if (nodes.size == 1 && node == null) { node = nodes[0]; vm.loadRecipients(nodes[0].id) }
    }
    val n = node
    val b = being
    val nodeLabel = n?.nodeName.orEmpty()
    // People and guest nodes have no doors: the pick is final. Beings on an operator node offer their groups.
    fun pickBeing(r: Recipient, node: Pairing) {
        if (r.kind == "person" || node.guest) onPick(r)
        else { being = r; query = ""; vm.loadConversations(node.id, r.id) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    n == null -> stringResource(R.string.choose_node)
                    b == null -> if (nodes.size > 1) stringResource(R.string.choose_being_on, nodeLabel) else stringResource(R.string.choose_being)
                    else -> stringResource(R.string.being_where, b.label)
                }
            )
        },
        text = {
            Column {
                if (n == null) {
                    nodes.forEach { x ->
                        TextButton(onClick = { node = x; vm.loadRecipients(x.id) }) {
                            Text(x.nodeName.ifBlank { x.url } + if (x.home) stringResource(R.string.home_suffix) else "")
                        }
                    }
                } else if (b == null) {
                    if (recipients.isEmpty()) Text(stringResource(if (busy) R.string.loading else R.string.no_beings))
                    val groups = recipients.groupBy { it.kind == "person" }
                    groups[false]?.let { beings ->
                        if (groups[true] != null) Text(stringResource(R.string.beings), style = MaterialTheme.typography.labelMedium)
                        beings.forEach { r ->
                            TextButton(onClick = { pickBeing(r, n) }) { Text(r.label) }
                        }
                    }
                    groups[true]?.let { people ->
                        Text(stringResource(R.string.people), style = MaterialTheme.typography.labelMedium)
                        people.forEach { r ->
                            TextButton(onClick = { pickBeing(r, n) }) { Text(r.label) }
                        }
                    }
                } else {
                    OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text(stringResource(R.string.search_groups)) }, modifier = Modifier.fillMaxWidth())
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        item { TextButton(onClick = { onPick(b) }) { Text(stringResource(R.string.own_chat)) } }
                        val shown = conversations.filter {
                            query.isBlank() || it.title.contains(query, true) || it.surface.contains(query, true)
                        }
                        if (busy && conversations.isEmpty()) item { Text(stringResource(R.string.loading)) }
                        items(shown, key = { it.conversation }) { c ->
                            TextButton(onClick = { onPick(b.copy(conversation = c.conversation, label = "${b.label}.${c.title}")) }) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(c.title)
                                    if (c.surface.isNotBlank()) Text(c.surface, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        dismissButton = {
            if (b != null) TextButton(onClick = { being = null }) { Text(stringResource(R.string.back)) }
            else if (n != null && nodes.size > 1) TextButton(onClick = { node = null }) { Text(stringResource(R.string.back)) }
        }
    )
}

/** Offered when another app shares text, links or files into eGPT. Links are already clean here. */
@Composable
fun ShareDialog(vm: AppViewModel, onNewNote: (String) -> Unit) {
    val shared by vm.shared.collectAsState()
    val pairing by vm.nodes.collectAsState()
    val s = shared ?: return
    val draft = vm.shareDraft
    val ctx = LocalContext.current
    // Kept over a rotation; written when the dialog goes away, is replaced by another share, or the app stops, not only on the buttons.
    var note by rememberSaveable(s) { mutableStateOf("") }
    val noteable = s.logged > 0 && s.at != null
    fun close() { if (noteable) vm.saveLinkNote(s, note); vm.share(null) }
    DisposableEffect(s) { onDispose { if (noteable) vm.saveLinkNote(s, note) } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (noteable) vm.saveLinkNote(s, note) }
    val text = s.text.orEmpty()
    val isLink = s.uris.isEmpty() && LinkCleaner.urls(text).isNotEmpty()
    val synced = remember(pairing) { NotesSync.syncNodes(ctx).isNotEmpty() }
    val notable = ShareDests.notable(s.uris.isNotEmpty(), s.text, synced)
    if (!draft.picking && draft.to?.dest == ShareDest.Notes) {
        NoteStep(s, draft, ShareTo(ShareDest.Notes), onConfirm = { vm.saveShareNote(s) })
        return
    }
    if (draft.picking) {
        ShareDestDialog(
            vm, s, links = !draft.direct && (isLink || s.logged > 0), notes = notable,
            onLinks = { draft.picking = false; close() },
            onNote = { draft.picking = false; onNewNote(vm.newNoteFromShare(text)) },
            onDismiss = { if (draft.direct) close() else { draft.picking = false; draft.group = null; draft.to = null } }
        )
        return
    }
    AlertDialog(
        onDismissRequest = { close() },
        title = { Text(if (s.uris.isNotEmpty()) pluralStringResource(R.plurals.shared_files, s.uris.size, s.uris.size) else stringResource(if (isLink) R.string.clean_link else R.string.shared_text)) },
        text = {
            Column {
                if (s.logged > 0) {
                    Text(
                        pluralStringResource(R.plurals.saved_links, s.logged, s.logged),
                        style = MaterialTheme.typography.labelMedium
                    )
                } else if (isLink) {
                    Text(stringResource(R.string.not_saved_links), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                }
                if (isLink) {
                    Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 8)
                    if (noteable) OutlinedTextField(
                        value = note, onValueChange = { note = it },
                        placeholder = { Text(stringResource(R.string.link_note_hint)) },
                        maxLines = 4, modifier = Modifier.fillMaxWidth()
                    )
                    s.source?.let { Text(stringResource(R.string.from_app, it), style = MaterialTheme.typography.labelSmall) }
                }
                if (pairing.isNotEmpty()) Button(
                    onClick = {
                        if (noteable) vm.saveLinkNote(s, note)
                        if (draft.note.isBlank()) draft.note = note
                        draft.picking = true
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                ) { Text(stringResource(R.string.share_send_to)) }
                if (s.uris.isNotEmpty() && notable) OutlinedButton(
                    onClick = { vm.rememberShareDest(ShareDest.Notes.key); draft.to = ShareTo(ShareDest.Notes) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.share_save_note)) }
                if (isLink) {
                    TextButton(onClick = { vm.copyText(text); close() }) { Text(stringResource(R.string.copy)) }
                    NotePick(listOf(note.trim()).filter { it.isNotEmpty() }, { vm.shareText(LinkDisplay.shared(text, it)); close() }) { pick ->
                        TextButton(onClick = pick) { Text(stringResource(R.string.share_again)) }
                    }
                }
                if (pairing.isEmpty()) {
                    Text(stringResource(R.string.pair_in_settings))
                    if (s.uris.isEmpty() && text.isNotBlank()) {
                        TextButton(onClick = { if (noteable) vm.saveLinkNote(s, note); onNewNote(vm.newNoteFromShare(text)) }) { Text(stringResource(if (isLink) R.string.save else R.string.new_note)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { close() }) { Text(stringResource(R.string.close)) } }
    )
}

@Composable
fun UpdateDialog(vm: AppViewModel) {
    val u by vm.update.collectAsState()
    val info = u ?: return
    val candidate = info.channel == "candidate"
    AlertDialog(
        onDismissRequest = { vm.dismissUpdate() },
        title = { Text(stringResource(if (candidate) R.string.try_new_version else R.string.update_available)) },
        text = {
            val from by vm.updateFrom.collectAsState()
            Text(
                stringResource(R.string.update_text, info.versionName, humanSize(info.size), from, vm.installedName) +
                    if (candidate) "\n\n" + stringResource(R.string.update_candidate_text) else ""
            )
        },
        confirmButton = { TextButton(onClick = { vm.installUpdate(info) }) { Text(stringResource(if (candidate) R.string.install_candidate else R.string.download_install)) } },
        dismissButton = { TextButton(onClick = { vm.dismissUpdate() }) { Text(stringResource(R.string.later)) } }
    )
}

private fun humanSize(n: Long): String = when {
    n >= 1048576 -> "%.1f MB".format(n / 1048576.0)
    n >= 1024 -> "%.0f KB".format(n / 1024.0)
    else -> "$n B"
}
