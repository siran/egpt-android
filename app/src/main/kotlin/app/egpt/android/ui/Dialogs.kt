package app.egpt.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.egpt.android.data.Pairing
import app.egpt.android.links.LinkCleaner
import app.egpt.android.target.Recipient
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.egpt.android.AppViewModel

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
                    n == null -> "Choose a node"
                    b == null -> "Choose a being" + if (nodes.size > 1) " on $nodeLabel" else ""
                    else -> "${b.label}: where?"
                }
            )
        },
        text = {
            Column {
                if (n == null) {
                    nodes.forEach { x ->
                        TextButton(onClick = { node = x; vm.loadRecipients(x.id) }) {
                            Text(x.nodeName.ifBlank { x.url } + if (x.home) " (home)" else "")
                        }
                    }
                } else if (b == null) {
                    if (recipients.isEmpty()) Text(if (busy) "Loading..." else "No beings available.")
                    val groups = recipients.groupBy { it.kind == "person" }
                    groups[false]?.let { beings ->
                        if (groups[true] != null) Text("Beings", style = MaterialTheme.typography.labelMedium)
                        beings.forEach { r ->
                            TextButton(onClick = { pickBeing(r, n) }) { Text(r.label) }
                        }
                    }
                    groups[true]?.let { people ->
                        Text("People", style = MaterialTheme.typography.labelMedium)
                        people.forEach { r ->
                            TextButton(onClick = { pickBeing(r, n) }) { Text(r.label) }
                        }
                    }
                } else {
                    OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Search groups") }, modifier = Modifier.fillMaxWidth())
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        item { TextButton(onClick = { onPick(b) }) { Text("Own chat") } }
                        val shown = conversations.filter {
                            query.isBlank() || it.title.contains(query, true) || it.surface.contains(query, true)
                        }
                        if (busy && conversations.isEmpty()) item { Text("Loading...") }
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
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        dismissButton = {
            if (b != null) TextButton(onClick = { being = null }) { Text("Back") }
            else if (n != null && nodes.size > 1) TextButton(onClick = { node = null }) { Text("Back") }
        }
    )
}

/** Offered when another app shares text, links or files into eGPT. Links are already clean here. */
@Composable
fun ShareDialog(vm: AppViewModel, onNewNote: (String) -> Unit) {
    val shared by vm.shared.collectAsState()
    val pairing by vm.nodes.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val s = shared ?: return
    val text = s.text.orEmpty()
    val isLink = s.uris.isEmpty() && LinkCleaner.urls(text).isNotEmpty()
    if (picking) {
        BeingPickerDialog(vm, { picking = false; vm.share(null) }) { r -> picking = false; vm.sendShared(r, s) }
        return
    }
    AlertDialog(
        onDismissRequest = { vm.share(null) },
        title = { Text(if (s.uris.isNotEmpty()) "Shared ${s.uris.size} file(s)" else if (isLink) "Clean link" else "Shared text") },
        text = {
            Column {
                if (s.logged > 0) {
                    Text(
                        if (s.logged == 1) "Saved to Links." else "Saved ${s.logged} links to Links.",
                        style = MaterialTheme.typography.labelMedium
                    )
                } else if (isLink) {
                    Text("Not saved to Links.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                }
                if (isLink) {
                    Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 8)
                    s.source?.let { Text("from $it", style = MaterialTheme.typography.labelSmall) }
                    TextButton(onClick = { vm.copyText(text); vm.share(null) }) { Text("Copy") }
                    TextButton(onClick = { vm.shareText(text); vm.share(null) }) { Text("Share again") }
                }
                if (pairing.isEmpty()) Text("Pair a node on the Node tab to send this to a being.")
                else TextButton(onClick = { picking = true }) { Text("Send to being") }
                if (s.uris.isEmpty() && text.isNotBlank()) {
                    TextButton(onClick = { onNewNote(vm.newNoteFromShare(text)) }) { Text(if (isLink) "Save" else "New note") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.share(null) }) { Text("Close") } }
    )
}

@Composable
fun UpdateDialog(vm: AppViewModel) {
    val u by vm.update.collectAsState()
    val info = u ?: return
    val candidate = info.channel == "candidate"
    AlertDialog(
        onDismissRequest = { vm.dismissUpdate() },
        title = { Text(if (candidate) "Try new version" else "Update available") },
        text = {
            val from by vm.updateFrom.collectAsState()
            Text(
                "Version ${info.versionName} (${humanSize(info.size)}) from $from. You have ${vm.installedName}." +
                    if (candidate) "\n\nThis is a candidate build that has not been confirmed yet. It installs over this app and keeps " +
                        "your notes and nodes. If it fails to open twice, the app starts in safe mode, and the stable build can be installed over it." else ""
            )
        },
        confirmButton = { TextButton(onClick = { vm.installUpdate(info) }) { Text(if (candidate) "Install candidate" else "Download and install") } },
        dismissButton = { TextButton(onClick = { vm.dismissUpdate() }) { Text("Later") } }
    )
}

private fun humanSize(n: Long): String = when {
    n >= 1048576 -> "%.1f MB".format(n / 1048576.0)
    n >= 1024 -> "%.0f KB".format(n / 1024.0)
    else -> "$n B"
}
