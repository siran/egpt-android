package app.egpt.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import androidx.compose.ui.platform.LocalClipboardManager
import app.egpt.android.net.looksLikePairReply
import app.egpt.android.net.normalizeUrl
import app.egpt.android.net.parsePairReply
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

private val pad = Modifier.padding(16.dp)

@Composable
private fun Header(title: String, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) TextButton(onClick = onBack) { Text("Back") }
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1)
        actions()
    }
    HorizontalDivider()
}

private fun fmtTime(ms: Long): String =
    if (ms <= 0) "" else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))

@Composable
fun NotesScreen(vm: AppViewModel, open: (String?) -> Unit) {
    val notes by vm.notes.notes.collectAsState()
    Header("Notes") { Button(onClick = { open(null) }) { Text("New") } }
    if (notes.isEmpty()) Text("No notes yet.", modifier = pad)
    LazyColumn(Modifier.fillMaxSize()) {
        items(notes, key = { it.id }) { n ->
            Column(Modifier.fillMaxWidth().clickable { open(n.id) }.padding(16.dp)) {
                Text(n.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(fmtTime(n.updatedAt), style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
        }
    }
}

@Composable
fun NoteEditScreen(vm: AppViewModel, id: String?, close: () -> Unit) {
    var noteId by remember { mutableStateOf(id) }
    var text by remember { mutableStateOf(id?.let { vm.notes.get(it)?.text } ?: "") }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val pairing by vm.pairing.collectAsState()
    val recipients by vm.recipients.collectAsState()
    val busy by vm.busy.collectAsState()

    fun persist() { if (text.isNotBlank()) noteId = vm.notes.save(noteId, text) }

    LaunchedEffect(pairing) { if (pairing != null) vm.loadRecipients() }

    Header("Note", onBack = { persist(); close() }) {
        TextButton(onClick = { persist() }) { Text("Save") }
        TextButton(onClick = { confirmDelete = true }) { Text("Delete") }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().weight(1f), placeholder = { Text("Write a note") })
        if (pairing != null) {
            Row {
                OutlinedButton(onClick = { menu = true }, enabled = text.isNotBlank() && !busy) { Text("Send to being") }
                DropdownMenu(menu, { menu = false }) {
                    if (recipients.isEmpty()) DropdownMenuItem(text = { Text("No beings available") }, onClick = { menu = false })
                    recipients.forEach { r ->
                        DropdownMenuItem(text = { Text(r.label) }, onClick = {
                            menu = false
                            persist()
                            vm.sendNote(text, r)
                        })
                    }
                }
            }
        } else {
            Text("Pair a node to send notes to its beings.", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this note?") },
        confirmButton = {
            TextButton(onClick = { noteId?.let { vm.notes.delete(it) }; confirmDelete = false; close() }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
    )
}

@Composable
fun NodeScreen(vm: AppViewModel, openStatus: () -> Unit) {
    val pairing by vm.pairing.collectAsState()
    val busy by vm.busy.collectAsState()
    val lastError by vm.lastError.collectAsState()
    Header("Node")
    val p = pairing
    if (p == null) {
        var url by remember { mutableStateOf("") }
        var code by remember { mutableStateOf("") }
        val clipboard = LocalClipboardManager.current
        fun fillFrom(text: String): Boolean {
            if (!looksLikePairReply(text)) return false
            val r = parsePairReply(text)
            r.code?.let { code = it }
            r.url?.let { url = it }
            return true
        }
        LaunchedEffect(Unit) {
            delay(300)
            if (url.isBlank() && code.isBlank()) clipboard.getText()?.text?.let { fillFrom(it) }
        }
        Column(pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Pair with an eGPT node. Send /pair in an operator chat, then paste its reply here or type the host and code.")
            OutlinedTextField(url, { if (!fillFrom(it)) url = it }, label = { Text("Node URL or host") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(code, { if (!fillFrom(it)) code = it.filter(Char::isDigit).take(8) }, label = { Text("8-digit code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.pair(url, code) }, enabled = !busy && url.isNotBlank() && code.length == 8) { Text("Pair") }
                OutlinedButton(onClick = { clipboard.getText()?.text?.let { fillFrom(it) } }) { Text("Paste reply") }
            }
            if (url.isNotBlank()) Text("Will use: ${normalizeUrl(url)}", style = MaterialTheme.typography.bodySmall)
            lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    } else {
        var confirm by remember { mutableStateOf(false) }
        Column(pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Card(Modifier.fillMaxWidth()) {
                Column(pad) {
                    Text(p.nodeName.ifBlank { "eGPT node" }, style = MaterialTheme.typography.titleMedium)
                    Text("Version ${p.nodeVersion}")
                    Text(p.url)
                    Text("This device: ${p.device}", style = MaterialTheme.typography.bodySmall)
                }
            }
            Button(onClick = openStatus) { Text("Node status") }
            OutlinedButton(onClick = { confirm = true }) { Text("Unpair") }
        }
        if (confirm) AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Unpair this node?") },
            text = { Text("The token is removed from this device. Revoke it on the node with /devices revoke.") },
            confirmButton = { TextButton(onClick = { confirm = false; vm.unpair() }) { Text("Unpair") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun StatusScreen(vm: AppViewModel, back: () -> Unit) {
    val status by vm.status.collectAsState()
    val busy by vm.busy.collectAsState()
    LaunchedEffect(Unit) { vm.refreshStatus() }
    Header("Node status", onBack = back) { TextButton(onClick = { vm.refreshStatus() }, enabled = !busy) { Text("Refresh") } }
    val s = status
    if (s == null) { Text(if (busy) "Loading..." else "No status.", modifier = pad); return }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Text("${s.node}  v${s.version}", style = MaterialTheme.typography.titleMedium) }
        item { Text("Head: ${s.head}") }
        item { Text("Uptime: ${fmtUptime(s.uptimeS)}") }
        item { Text("Health", style = MaterialTheme.typography.titleSmall) }
        items(s.health.entries.toList()) { Text("${it.key}: ${it.value}") }
        item { Text("Beings", style = MaterialTheme.typography.titleSmall) }
        items(s.beings) { Text("${it.emoji} ${it.name} (${it.handle})") }
        item { Text("Background work", style = MaterialTheme.typography.titleSmall) }
        if (s.background.isEmpty()) item { Text("None") }
        items(s.background) { Text("${it.being}: ${it.title} (${it.minutes.toInt()} min)") }
    }
}

private fun fmtUptime(s: Long): String = when {
    s >= 86400 -> "${s / 86400}d ${s % 86400 / 3600}h"
    s >= 3600 -> "${s / 3600}h ${s % 3600 / 60}m"
    else -> "${s / 60}m"
}

@Composable
fun ChatsScreen(vm: AppViewModel) {
    val pairing by vm.pairing.collectAsState()
    val chats by vm.chats.collectAsState()
    val status by vm.status.collectAsState()
    var picker by remember { mutableStateOf(false) }
    Header("Chats") {
        if (pairing != null) Button(onClick = { picker = true }) { Text("New") }
    }
    if (pairing == null) { Text("Pair a node on the Node tab to chat with its beings.", modifier = pad); return }
    LaunchedEffect(pairing) { vm.refreshChats(); vm.refreshStatus() }
    if (chats.isEmpty()) Text("No conversations yet.", modifier = pad)
    LazyColumn(Modifier.fillMaxSize()) {
        items(chats, key = { it.id }) { c ->
            Column(Modifier.fillMaxWidth().clickable { vm.enterChat(c) }.padding(16.dp)) {
                Text(c.title.ifBlank { c.being }, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text("${c.being}  ${fmtTime(c.lastTs)}", style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
        }
    }
    if (picker) AlertDialog(
        onDismissRequest = { picker = false },
        title = { Text("Chat with") },
        text = {
            Column {
                val beings = status?.beings.orEmpty()
                if (beings.isEmpty()) Text("No beings available.")
                beings.forEach { b ->
                    TextButton(onClick = { picker = false; vm.startChat(b.handle) }) { Text("${b.emoji} ${b.name.ifBlank { b.handle }}") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { picker = false }) { Text("Cancel") } }
    )
}

@Composable
fun ChatScreen(vm: AppViewModel, back: () -> Unit) {
    val chat by vm.openChat.collectAsState()
    val messages by vm.messages.collectAsState()
    val busy by vm.busy.collectAsState()
    var draft by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) list.animateScrollToItem(messages.size - 1) }
    Column(Modifier.fillMaxSize()) {
        val being = chat?.being.orEmpty()
        Header(chat?.title?.ifBlank { being } ?: being, onBack = back)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(messages, key = { it.id.ifBlank { "s${it.seq}" } }) { m ->
                val mine = !m.from.equals(being, ignoreCase = true)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    Card(Modifier.fillMaxWidth(0.85f)) {
                        Column(Modifier.padding(10.dp)) {
                            Text(m.text)
                            Text(
                                listOfNotNull(m.from.ifBlank { null }, fmtTime(m.ts).ifBlank { null }, if (m.edited) "edited" else null).joinToString("  "),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it }, modifier = Modifier.weight(1f), placeholder = { Text("Message") }, maxLines = 4)
            TextButton(onClick = { vm.sendMessage(draft); draft = "" }, enabled = draft.isNotBlank() && !busy) { Text("Send") }
        }

    }
}
