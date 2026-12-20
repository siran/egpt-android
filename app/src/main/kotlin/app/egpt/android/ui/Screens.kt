package app.egpt.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import app.egpt.android.data.Pairing
import app.egpt.android.Reach
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.platform.LocalClipboardManager
import app.egpt.android.net.looksLikePairReply
import app.egpt.android.data.NotesSync
import app.egpt.android.net.fallbackUrl
import app.egpt.android.net.normalizeUrl
import app.egpt.android.net.parsePairReply
import kotlinx.coroutines.delay
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.Date

private val pad = Modifier.padding(16.dp)

@Composable
fun Header(title: String, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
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
    val sync by NotesSync.status.collectAsState()
    Text(sync, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    if (notes.isEmpty()) Text("No notes yet.", modifier = pad)
    LazyColumn(Modifier.fillMaxSize()) {
        items(notes, key = { it.id }) { n ->
            val o = n.outbox
            Column(Modifier.fillMaxWidth().clickable { open(n.id) }.padding(16.dp)) {
                Text(
                    (if (n.isConflict) "\u26A0 " else "") + (if (o == null) "" else if (o.sent) "\u2713 " else "\uD83D\uDD52 ") + n.title,
                    style = MaterialTheme.typography.titleMedium, maxLines = 1
                )
                if (n.isConflict) Text("Conflict copy: both versions were kept", style = MaterialTheme.typography.bodySmall)
                if (o != null) {
                    Text(
                        "outbox: to ${o.label} on ${o.nodeName}" + if (o.sent) " (sent ${fmtTime(o.sentAt)})" else "",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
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


    Header("Note", onBack = { persist(); close() }) {
        TextButton(onClick = { persist() }) { Text("Save") }
        TextButton(onClick = { confirmDelete = true }) { Text("Delete") }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().weight(1f), placeholder = { Text("Write a note") })
        if (pairing != null) {
            Row {
                OutlinedButton(onClick = { menu = true }, enabled = text.isNotBlank() && !busy) { Text("Send to being") }
                if (menu) BeingPickerDialog(vm, { menu = false }) { r ->
                    menu = false
                    persist()
                    vm.sendNote(text, r)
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
fun NodeScreen(vm: AppViewModel, openStatus: () -> Unit, openPhone: () -> Unit = {}) {
    val nodes by vm.nodes.collectAsState()
    val current by vm.pairing.collectAsState()
    val busy by vm.busy.collectAsState()
    val reach by vm.reach.collectAsState()
    LaunchedEffect(nodes) {
        while (true) {
            vm.probeNodes()
            delay(30000)
        }
    }
    var adding by remember { mutableStateOf(false) }
    var unpairId by remember { mutableStateOf<String?>(null) }
    Header("Nodes")
    Column(pad.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        nodes.sortedByDescending { it.home }.forEach { n -> NodeCard(vm, n, reach[n.id]) { unpairId = n.id } }
        if (nodes.isEmpty() || adding) {
            PairForm(vm, busy)
        } else {
            OutlinedButton(onClick = { adding = true }) { Text("Add another node") }
        }
        if (nodes.isNotEmpty()) {
            Button(onClick = openStatus) { Text("Status: ${current?.nodeName.orEmpty().ifBlank { "node" }}") }
            OutlinedButton(onClick = { vm.checkUpdate() }, enabled = !busy) { Text("Check for update (home node)") }
            val cand by vm.candidate.collectAsState()
            cand?.let { c ->
                OutlinedButton(onClick = { vm.tryCandidate() }) { Text("Try new version ${c.versionName} (candidate)") }
            }
            Text("Installed: ${vm.installedName} (${vm.installedCode})", style = MaterialTheme.typography.bodySmall)
            NotificationSettings(vm)
            if (nodes.any { !it.guest }) {
                Text("Phone", style = MaterialTheme.typography.titleSmall)
                OutlinedButton(onClick = openPhone) { Text("Phone: mirror, battery, location") }
            }
        }
    }
    val target = nodes.firstOrNull { it.id == unpairId }
    if (target != null) AlertDialog(
        onDismissRequest = { unpairId = null },
        title = { Text("Unpair ${target.nodeName.ifBlank { "this node" }}?") },
        text = { Text("The token is removed from this device. Revoke it on the node with /devices revoke.") },
        confirmButton = { TextButton(onClick = { unpairId = null; vm.unpair(target.id) }) { Text("Unpair") } },
        dismissButton = { TextButton(onClick = { unpairId = null }) { Text("Cancel") } }
    )
}

/** One node in two lines: state, name and role; address and when it last answered. The rest is in its menu. */
@Composable
private fun NodeCard(vm: AppViewModel, n: Pairing, r: Reach?, onUnpair: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val seen = r?.lastSeen ?: 0L
    val marks = listOfNotNull(
        "home".takeIf { n.home },
        if (n.guest && n.you.isNotBlank()) "guest ${n.you}" else n.role.takeIf { it.isNotBlank() },
        "muted".takeIf { !n.notify }
    )
    val state = when (r?.up) {
        true -> "reachable"
        false -> "not reachable" + if (seen > 0) ", last seen " + SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(seen)) else ""
        null -> "checking"
    }
    val colors = if (n.home) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors()
    Card(Modifier.fillMaxWidth(), colors = colors) {
        Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        (if (r?.up == true) "\u25CF " else "\u25CB ") + n.nodeName.ifBlank { "eGPT node" },
                        style = MaterialTheme.typography.titleMedium, maxLines = 1
                    )
                    if (marks.isNotEmpty()) Text(
                        "  " + marks.joinToString(" \u00b7 "), style = MaterialTheme.typography.labelMedium, maxLines = 1
                    )
                }
                Text(
                    n.url.substringAfter("://").trimEnd('/') + " \u00b7 " + state,
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (!n.home) TextButton(onClick = { vm.setHome(n.id) }) { Text("Make home") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Options") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(if (n.notify) "Mute notifications" else "Turn notifications on") },
                        onClick = { menu = false; vm.setNodeNotify(n.id, !n.notify) }
                    )
                    DropdownMenuItem(text = { Text("Unpair") }, onClick = { menu = false; onUnpair() })
                }
            }
        }
    }
}

@Composable
private fun PairForm(vm: AppViewModel, busy: Boolean) {
    val lastError by vm.lastError.collectAsState()
    val usedUrl by vm.usedUrl.collectAsState()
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Pair with an eGPT node. Send /pair in an operator chat, then paste its reply here or type the host and code.")
        OutlinedTextField(url, { if (!fillFrom(it)) url = it }, label = { Text("Node URL or host") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(code, { if (!fillFrom(it)) code = it.filter(Char::isDigit).take(8) }, label = { Text("8-digit code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.pair(url, code) }, enabled = !busy && url.isNotBlank() && code.length == 8) { Text("Pair") }
            OutlinedButton(onClick = { clipboard.getText()?.text?.let { fillFrom(it) } }) { Text("Paste reply") }
        }
        if (url.isNotBlank()) {
            val first = normalizeUrl(url)
            val second = fallbackUrl(url)
            val used = usedUrl?.takeIf { it == first || it == second }
            Text(
                "Will use: " + (used ?: first) + if (used == null && second != null) " (or $second if it does not answer)" else "",
                style = MaterialTheme.typography.bodySmall
            )
        }
        lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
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
        if (s.youName.isNotBlank()) item { Text("You: ${s.youName}" + if (s.youRole.isNotBlank()) " (${s.youRole})" else "") }
        if (s.head.isNotBlank()) item { Text("Head: ${s.head}") }
        if (s.head.isNotBlank()) item { Text("Uptime: ${fmtUptime(s.uptimeS)}") }
        if (s.health.isNotEmpty()) item { Text("Health", style = MaterialTheme.typography.titleSmall) }
        items(s.health.entries.toList()) { Text("${it.key}: ${it.value}") }
        item { Text("Beings", style = MaterialTheme.typography.titleSmall) }
        items(s.beings) { Text("${it.emoji} ${it.name} (${it.handle})") }
        if (s.head.isNotBlank()) item { Text("Background work", style = MaterialTheme.typography.titleSmall) }
        if (s.head.isNotBlank() && s.background.isEmpty()) item { Text("None") }
        items(s.background) { Text("${it.being}: ${it.title} (${it.minutes.toInt()} min)") }
    }
}

private fun fmtUptime(s: Long): String = when {
    s >= 86400 -> "${s / 86400}d ${s % 86400 / 3600}h"
    s >= 3600 -> "${s / 3600}h ${s % 3600 / 60}m"
    else -> "${s / 60}m"
}
