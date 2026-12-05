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
import app.egpt.android.data.NotesSync
import app.egpt.android.net.fallbackUrl
import app.egpt.android.net.normalizeUrl
import app.egpt.android.net.parsePairReply
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import app.egpt.android.net.Message
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.LinearProgressIndicator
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
    Column(pad.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        nodes.forEach { n ->
            Card(Modifier.fillMaxWidth()) {
                Column(pad, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(n.nodeName.ifBlank { "eGPT node" }, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (n.home) Text("home", style = MaterialTheme.typography.labelMedium)
                    }
                    if (n.role.isNotBlank()) Text("Role: ${n.role}")
                    if (n.guest && n.you.isNotBlank()) Text("You are ${n.you}")
                    Text(n.url, style = MaterialTheme.typography.bodySmall)
                    val r = reach[n.id]
                    val seen = if ((r?.lastSeen ?: 0L) > 0) "last seen " + SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(r!!.lastSeen)) else "never seen"
                    Text(
                        when (r?.up) {
                            true -> "\u25CF reachable \u00b7 $seen"
                            false -> "\u25CB not reachable \u00b7 $seen"
                            null -> "\u25CB checking \u00b7 $seen"
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Notifications", modifier = Modifier.weight(1f).padding(end = 12.dp))
                        Switch(checked = n.notify, onCheckedChange = { vm.setNodeNotify(n.id, it) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!n.home) OutlinedButton(onClick = { vm.setHome(n.id) }) { Text("Set as home") }
                        OutlinedButton(onClick = { unpairId = n.id }) { Text("Unpair") }
                    }
                }
            }
        }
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
            LinkedNodes(vm)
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

private sealed interface ChatItem {
    data class Day(val label: String, val key: String) : ChatItem
    data class Msg(val m: Message) : ChatItem
}

private fun chatItems(messages: List<Message>): List<ChatItem> {
    val dayFmt = DateFormat.getDateInstance(DateFormat.MEDIUM)
    val today = dayFmt.format(Date())
    var last = ""
    val out = mutableListOf<ChatItem>()
    messages.forEach { m ->
        if (m.ts > 0) {
            val d = dayFmt.format(Date(m.ts))
            if (d != last) { out += ChatItem.Day(if (d == today) "Today" else d, d); last = d }
        }
        out += ChatItem.Msg(m)
    }
    return out
}

private fun itemKey(i: ChatItem): String = when (i) {
    is ChatItem.Day -> "d${i.key}"
    is ChatItem.Msg -> i.m.id.ifBlank { "s${i.m.seq}" }
}

private fun hhmm(ms: Long): String = if (ms <= 0) "" else SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

@Composable
fun ChatScreen(vm: AppViewModel, back: () -> Unit) {
    val chat by vm.openChat.collectAsState()
    val messages by vm.messages.collectAsState()
    val status by vm.status.collectAsState()
    val busy by vm.busy.collectAsState()
    var draft by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    val being = chat?.being.orEmpty()
    val emoji = chat?.emoji?.ifBlank { null }
        ?: status?.beings?.firstOrNull { it.handle.equals(being, true) }?.emoji.orEmpty()
    val transfer by vm.transfer.collectAsState()
    var attachMenu by remember { mutableStateOf(false) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) { vm.attach(uri, draft.trim()); draft = "" }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { vm.attach(uri, draft.trim()); draft = "" }
    }
    val items = remember(messages) { chatItems(messages) }
    var stick by remember { mutableStateOf(true) }
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)

    LaunchedEffect(Unit) { if (status == null) vm.refreshStatus() }
    LaunchedEffect(Unit) {
        snapshotFlow { list.isScrollInProgress }.collect { if (!it) stick = !list.canScrollForward }
    }
    LaunchedEffect(items.size, imeBottom > 0) {
        if (stick && items.isNotEmpty()) list.scrollToItem(items.size - 1)
    }

    Column(Modifier.fillMaxSize()) {
        Header("$emoji ${chat?.title?.ifBlank { being } ?: being}".trim(), onBack = back)
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state = list,
            contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(items, key = { itemKey(it) }) { item ->
                when (item) {
                    is ChatItem.Day -> Text(
                        item.label, style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center
                    )
                    is ChatItem.Msg -> Bubble(vm, item.m, being, emoji)
                }
            }
        }
        transfer?.let { t ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                Text(t.label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                if (t.fraction >= 0f) LinearProgressIndicator(progress = { t.fraction }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                TextButton(onClick = { attachMenu = true }, enabled = transfer == null) { Text("Attach") }
                DropdownMenu(attachMenu, { attachMenu = false }) {
                    DropdownMenuItem(text = { Text("Photo") }, onClick = {
                        attachMenu = false
                        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    })
                    DropdownMenuItem(text = { Text("File") }, onClick = {
                        attachMenu = false
                        filePicker.launch(arrayOf("*/*"))
                    })
                }
            }
            OutlinedTextField(draft, { draft = it }, modifier = Modifier.weight(1f), placeholder = { Text("Message") }, maxLines = 4)
            TextButton(
                onClick = { vm.sendMessage(draft); draft = ""; stick = true },
                enabled = draft.isNotBlank() && !busy
            ) { Text("Send") }
        }
    }
}

@Composable
private fun Bubble(vm: AppViewModel, m: Message, being: String, emoji: String) {
    val fromBeing = m.from.equals(being, ignoreCase = true)
    val text = if (fromBeing) cleanBeingText(m.text, being) else m.text
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (fromBeing) Arrangement.Start else Arrangement.End,
        verticalAlignment = Alignment.Bottom
    ) {
        if (fromBeing) {
            Surface(shape = CircleShape, color = colors.surfaceVariant, modifier = Modifier.size(28.dp)) {
                Box(contentAlignment = Alignment.Center) { Text(emoji.ifBlank { "•" }) }
            }
            Spacer(Modifier.width(6.dp))
        }
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (fromBeing) colors.surfaceVariant else colors.primaryContainer,
            contentColor = if (fromBeing) colors.onSurfaceVariant else colors.onPrimaryContainer,
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                m.file?.let { Attachment(vm, it) }
                if (text.isNotBlank()) Markdown(text, Modifier.padding(top = if (m.file != null) 6.dp else 0.dp))
                Text(
                    hhmm(m.ts) + if (m.edited) " (edited)" else "",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.End)
                )
            }
        }
    }
}
