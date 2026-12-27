package app.egpt.android.ui

import app.egpt.android.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Check
import app.egpt.android.notes.DiaryLogic
import app.egpt.android.notes.MarkdownParse
import app.egpt.android.notes.PinsLogic
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.data.Pairing
import app.egpt.android.NodeBrief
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
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back)) }
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1)
        actions()
    }
    HorizontalDivider()
}

private fun fmtTime(ms: Long): String =
    if (ms <= 0) "" else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))

@Composable
@OptIn(ExperimentalFoundationApi::class)
fun NotesScreen(vm: AppViewModel, openDiary: () -> Unit, open: (String?) -> Unit) {
    val all by vm.notes.notes.collectAsState()
    val pins = PinsLogic.parse(all.firstOrNull { it.id == PinsLogic.ID }?.text)
    val notes = remember(all, pins) { PinsLogic.order(all, pins) }
    var pinMenu by remember { mutableStateOf<String?>(null) }
    Header(stringResource(R.string.tab_notes)) { Button(onClick = { open(null) }) { Text(stringResource(R.string.new_)) } }
    val sync by NotesSync.status.collectAsState()
    Text(sync.ifEmpty { stringResource(R.string.sync_never) }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    if (notes.isEmpty()) Text(stringResource(R.string.no_notes), modifier = pad)
    val listState = rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        item(key = "diary") {
            Column(Modifier.fillMaxWidth().clickable(onClick = openDiary).padding(16.dp)) {
                Text("\uD83D\uDCD3 " + stringResource(R.string.diary), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(DateFormat.getDateInstance(DateFormat.FULL).format(Date()), style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
        }
        items(notes, key = { it.id }) { n ->
            val o = n.outbox
            val pinned = n.id in pins
            Box {
            Column(Modifier.fillMaxWidth().combinedClickable(onClick = { open(n.id) }, onLongClick = { pinMenu = n.id }).padding(16.dp)) {
                Text(
                    (if (pinned) "\uD83D\uDCCC " else "") + (if (n.isConflict) "\u26A0 " else "") + (if (o == null) "" else if (o.sent) "\u2713 " else "\uD83D\uDD52 ") + n.title,
                    style = MaterialTheme.typography.titleMedium, maxLines = 1
                )
                if (n.isConflict) Text(stringResource(R.string.conflict_copy), style = MaterialTheme.typography.bodySmall)
                if (o != null) {
                    Text(
                        if (o.sent) stringResource(R.string.outbox_sent, o.label, o.nodeName, fmtTime(o.sentAt)) else stringResource(R.string.outbox_to, o.label, o.nodeName),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(fmtTime(n.updatedAt), style = MaterialTheme.typography.bodySmall)
            }
            DropdownMenu(expanded = pinMenu == n.id, onDismissRequest = { pinMenu = null }) {
                DropdownMenuItem(
                    text = { Text(stringResource(if (pinned) R.string.unpin else R.string.pin)) },
                    onClick = { pinMenu = null; vm.notes.edit(PinsLogic.ID) { PinsLogic.render(PinsLogic.toggle(PinsLogic.parse(it), n.id)) } }
                )
            }
            }
            HorizontalDivider()
        }
    }
}

@Composable
fun NoteEditScreen(vm: AppViewModel, id: String?, quick: Boolean = false, close: () -> Unit) {
    var noteId by remember { mutableStateOf(id) }
    val st = remember { EditorState(id?.let { vm.notes.get(it)?.text } ?: "") }
    var preview by rememberSaveable(id) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val pairing by vm.pairing.collectAsState()
    val recipients by vm.recipients.collectAsState()
    val busy by vm.busy.collectAsState()
    val nodes by vm.nodes.collectAsState()
    val imageApi = remember(nodes) { vm.imageApi() }

    var deleted by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    // `base`: the text the store held when this editor took it or last wrote it. A save joins the editor's changes to whatever the
    // store took in since (a sync, the widget), and keeps the store's text as a conflict copy when they touch the same lines.
    val all by vm.notes.notes.collectAsState()
    var base by remember { mutableStateOf(st.text) }
    val stored = noteId?.let { nid -> all.firstOrNull { it.id == nid }?.text }

    fun persist() {
        if (st.text.isBlank()) return
        if (quick && noteId == null) {
            // The widget's note is an entry of today's diary, not a note of its own.
            val now = java.time.LocalDateTime.now()
            val entry = st.text
            st.reset("")
            vm.notes.edit(DiaryLogic.noteId(now.toLocalDate())) { DiaryLogic.appendSection(it, now.toLocalDate(), now.toLocalTime(), entry) }
            return
        }
        if (st.text == base && noteId != null) return
        val nid = noteId
        if (nid == null) {
            noteId = vm.notes.save(null, st.text)
            base = st.text
        } else {
            val now = vm.notes.saveMerged(nid, base, st.text)
            if (now != st.text) st.replaceText(now)
            base = now
        }
    }

    val image = rememberImageInsert(vm, st) {
        persist()
        noteId
    }

    // What the store takes in while the editor holds no unsaved change replaces the text.
    LaunchedEffect(stored) {
        if (stored != null && stored != base && st.text == base) { st.replaceText(stored); base = stored }
    }
    // Saved as the user types (not the widget's note, which is one diary entry made when the screen stops), when the screen stops,
    // when it leaves (the system back gesture included): text typed is not held only in the editor.
    if (!quick) LaunchedEffect(st.text) { delay(800); if (!deleted) persist() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (!deleted) persist() }
    DisposableEffect(Unit) { onDispose { if (!deleted) persist() } }
    BackHandler { if (!deleted) persist(); close() }
    if (quick) LaunchedEffect(Unit) { focus.requestFocus() }

    Header(stringResource(R.string.note), onBack = { persist(); close() }) {
        IconButton(onClick = { preview = !preview }) {
            if (preview) Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.note_edit))
            else Icon(EyeIcon, contentDescription = stringResource(R.string.note_preview))
        }
        IconButton(onClick = { persist() }) { Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.save)) }
        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.delete)) }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (preview) MarkdownPreview(st.text, { line -> st.replaceText(MarkdownParse.toggleCheck(st.text, line)); persist() }, Modifier.fillMaxWidth().weight(1f), api = imageApi)
        else {
            OutlinedTextField(
                st.value, { st.onChange(it) }, readOnly = image.busy,
                modifier = Modifier.fillMaxWidth().weight(1f).focusRequester(focus), placeholder = { Text(stringResource(R.string.write_note)) }
            )
            if (image.busy) Text(stringResource(R.string.editor_image_uploading), style = MaterialTheme.typography.bodySmall)
            EditorToolbar(st, if (quick) null else image.launch, image.busy)
        }
        if (pairing != null) {
            Row {
                OutlinedButton(onClick = { menu = true }, enabled = st.text.isNotBlank() && !busy) { Text(stringResource(R.string.send_to_being)) }
                if (menu) BeingPickerDialog(vm, { menu = false }) { r ->
                    menu = false
                    persist()
                    vm.sendNote(st.text, r)
                }
            }
        } else {
            Text(stringResource(R.string.pair_to_send_notes), style = MaterialTheme.typography.bodySmall)
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.delete_note_q)) },
        confirmButton = {
            TextButton(onClick = { deleted = true; noteId?.let { vm.notes.delete(it) }; confirmDelete = false; close() }) { Text(stringResource(R.string.delete)) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } }
    )
}

/** One node in two lines: state, name and role; whether it answers, its version and health, its address. The rest is in its menu. */
@Composable
internal fun NodeCard(vm: AppViewModel, n: Pairing, r: Reach?, brief: NodeBrief?, onOpen: () -> Unit, onUnpair: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val seen = r?.lastSeen ?: 0L
    val marks = listOfNotNull(
        stringResource(R.string.mark_home).takeIf { n.home },
        if (n.guest && n.you.isNotBlank()) stringResource(R.string.mark_guest, n.you) else n.role.takeIf { it.isNotBlank() },
        stringResource(R.string.mark_muted).takeIf { !n.notify }
    )
    val state = when (r?.up) {
        true -> stringResource(R.string.reachable)
        false -> if (seen > 0) stringResource(R.string.not_reachable_seen, SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(seen))) else stringResource(R.string.not_reachable)
        null -> stringResource(R.string.checking)
    }
    val colors = if (n.home) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors()
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen), colors = colors) {
        Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        (if (r?.up == true) "\u25CF " else "\u25CB ") + n.nodeName.ifBlank { stringResource(R.string.egpt_node) },
                        style = MaterialTheme.typography.titleMedium, maxLines = 1
                    )
                    if (marks.isNotEmpty()) Text(
                        "  " + marks.joinToString(" \u00b7 "), style = MaterialTheme.typography.labelMedium, maxLines = 1
                    )
                }
                Text(
                    NodeLine.detail(state, NodeLine.version(brief?.version ?: n.nodeVersion), brief?.let { NodeLine.health(it.health, stringResource(R.string.health_ok), stringResource(R.string.health_not_ok)) }, n.url.substringAfter("://").trimEnd('/')),
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (!n.home) TextButton(onClick = { vm.setHome(n.id) }) { Text(stringResource(R.string.make_home)) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.options)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(if (n.notify) R.string.mute_notifications else R.string.notifications_on)) },
                        onClick = { menu = false; vm.setNodeNotify(n.id, !n.notify) }
                    )
                    DropdownMenuItem(text = { Text(stringResource(R.string.unpair)) }, onClick = { menu = false; onUnpair() })
                }
            }
        }
    }
}

@Composable
internal fun PairForm(vm: AppViewModel, busy: Boolean) {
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
        Text(stringResource(R.string.pair_intro))
        OutlinedTextField(url, { if (!fillFrom(it)) url = it }, label = { Text(stringResource(R.string.node_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(code, { if (!fillFrom(it)) code = it.filter(Char::isDigit).take(8) }, label = { Text(stringResource(R.string.code_8)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.pair(url, code) }, enabled = !busy && url.isNotBlank() && code.length == 8) { Text(stringResource(R.string.pair)) }
            OutlinedButton(onClick = { clipboard.getText()?.text?.let { fillFrom(it) } }) { Text(stringResource(R.string.paste_reply)) }
        }
        if (url.isNotBlank()) {
            val first = normalizeUrl(url)
            val second = fallbackUrl(url)
            val used = usedUrl?.takeIf { it == first || it == second }
            Text(
                if (used == null && second != null) stringResource(R.string.will_use_or, first, second) else stringResource(R.string.will_use, used ?: first),
                style = MaterialTheme.typography.bodySmall
            )
        }
        lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}

/** The node list as menu items: a tap selects that node. */
@Composable
fun NodeMenuItems(vm: AppViewModel, pick: (String) -> Unit = { vm.selectNode(it) }, done: () -> Unit) {
    val nodes by vm.nodes.collectAsState()
    nodes.forEach { n ->
        DropdownMenuItem(
            text = { Text(n.nodeName.ifBlank { n.url } + if (n.home) stringResource(R.string.home_suffix) else "") },
            onClick = { done(); pick(n.id) }
        )
    }
}

@Composable
fun StatusScreen(vm: AppViewModel, back: () -> Unit) {
    val status by vm.status.collectAsState()
    val busy by vm.busy.collectAsState()
    LaunchedEffect(Unit) { vm.refreshStatus() }
    Header(stringResource(R.string.node_status), onBack = back) { TextButton(onClick = { vm.refreshStatus() }, enabled = !busy) { Text(stringResource(R.string.refresh)) } }
    val s = status
    if (s == null) { Text(stringResource(if (busy) R.string.loading else R.string.no_status), modifier = pad); return }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Text("${s.node}  v${s.version}", style = MaterialTheme.typography.titleMedium) }
        if (s.youName.isNotBlank()) item { Text(stringResource(R.string.status_you, s.youName) + if (s.youRole.isNotBlank()) " (${s.youRole})" else "") }
        if (s.head.isNotBlank()) item { Text(stringResource(R.string.status_head, s.head)) }
        if (s.head.isNotBlank()) item { Text(stringResource(R.string.status_uptime, fmtUptime(s.uptimeS))) }
        if (s.health.isNotEmpty()) item { Text(stringResource(R.string.status_health), style = MaterialTheme.typography.titleSmall) }
        items(NodeLine.healthRows(s.health)) {
            if (NodeLine.isOk(it.value)) Text("${it.key}: ${it.value}")
            else Text("\u26A0 ${it.key}: ${it.value}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall)
        }
        item { Text(stringResource(R.string.status_beings), style = MaterialTheme.typography.titleSmall) }
        items(s.beings) { Text("${it.emoji} ${it.name} (${it.handle})") }
        if (s.head.isNotBlank()) item { Text(stringResource(R.string.status_background), style = MaterialTheme.typography.titleSmall) }
        if (s.head.isNotBlank() && s.background.isEmpty()) item { Text(stringResource(R.string.none)) }
        items(s.background) { Text("${it.being}: ${it.title} (${it.minutes.toInt()} min)") }
    }
}

private fun fmtUptime(s: Long): String = when {
    s >= 86400 -> "${s / 86400}d ${s % 86400 / 3600}h"
    s >= 3600 -> "${s / 3600}h ${s % 3600 / 60}m"
    else -> "${s / 60}m"
}
