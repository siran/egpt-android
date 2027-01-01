package app.egpt.android.ui

import app.egpt.android.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.platform.LocalConfiguration
import app.egpt.android.links.LinkGroup
import java.time.LocalDate
import java.time.ZoneId
import androidx.compose.ui.window.DialogProperties
import app.egpt.android.AppViewModel
import app.egpt.android.links.LinkChat
import app.egpt.android.links.LinkDisplay
import app.egpt.android.links.LinksLog
import app.egpt.android.links.groupLinks

/** Every link shared into eGPT, one row per link (newest first), read from the daily links notes (so other devices' links show too). */
@Composable
fun LinksScreen(vm: AppViewModel) {
    val notes by vm.notes.notes.collectAsState()
    val links = remember(notes) {
        groupLinks(LinksLog.allEntries(notes.filter { LinksLog.isLinksNote(it.id) }.map { it.id to it.text }))
    }
    var query by rememberSaveable { mutableStateOf("") }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    // The link whose note is being typed and the text so far; both survive a rotation, and a tap outside the dialog does not close it.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    val editUrl = editing
    if (editUrl != null) {
        val adding = remember(editUrl) { vm.linkNoteTarget(editUrl)?.current == null }
        AlertDialog(
            onDismissRequest = { editing = null },
            properties = DialogProperties(dismissOnClickOutside = false),
            title = { Text(stringResource(if (adding) R.string.link_note_add else R.string.link_note_edit)) },
            text = {
                OutlinedTextField(
                    value = draft, onValueChange = { draft = it }, minLines = 3, maxLines = 8,
                    placeholder = { Text(stringResource(R.string.link_note_hint)) }, modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = { TextButton(onClick = { vm.setLinkNote(editUrl, draft); editing = null }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }
    var onlyKey by rememberSaveable { mutableStateOf<String?>(null) }
    var onlyLabel by rememberSaveable { mutableStateOf("") }
    val chats = remember(links) { LinkDisplay.chatsOf(links) }
    val shown = remember(links, query, onlyKey) {
        links.filter { g -> onlyKey.let { it == null || it in LinkDisplay.chatKeys(g) } && LinkDisplay.matches(g, query) }
    }
    val listState = rememberLazyListState()
    val chips = onlyKey?.takeIf { k -> chats.none { it.key == k } }?.let { listOf(LinkChat(it, onlyLabel)) + chats } ?: chats
    val nodes by vm.nodes.collectAsState()
    LinksContent(
        any = links.isNotEmpty(), shown = shown, chips = if (chips.size > 1 || onlyKey != null) chips else emptyList(), onlyKey = onlyKey,
        query = query, unfoldedUrl = open, paired = nodes.isNotEmpty(), today = LocalDate.now(), zone = ZoneId.systemDefault(), listState = listState,
        onQuery = { query = it; listState.requestScrollToItem(0) },
        onChip = { c -> onlyKey = if (c.key == onlyKey) null else c.key; onlyLabel = c.label; listState.requestScrollToItem(0) },
        actions = LinkActions(
            toggle = { open = if (open == it) null else it }, open = vm::openUrl, send = vm::sendLink, copy = vm::copyText, share = { url, note -> vm.shareText(LinkDisplay.shared(url, note)) },
            note = { draft = vm.linkNoteTarget(it)?.current.orEmpty(); editing = it }
        )
    )
}

internal class LinkActions(
    val toggle: (String) -> Unit, val open: (String) -> Unit, val send: (String, String) -> Unit, val copy: (String) -> Unit,
    val share: (String, String) -> Unit, val note: (String) -> Unit
)

@Composable
internal fun LinksContent(
    any: Boolean, shown: List<LinkGroup>, chips: List<LinkChat>, onlyKey: String?, query: String, unfoldedUrl: String?, paired: Boolean,
    today: LocalDate, zone: ZoneId, listState: LazyListState, onQuery: (String) -> Unit, onChip: (LinkChat) -> Unit, actions: LinkActions
) {
    val locale = LocalConfiguration.current.locales[0]
    val groups = ListTimes.group(shown, { it.ts }, today, zone)
    Header(stringResource(R.string.tab_links))
    if (!any) {
        Text(stringResource(R.string.no_links), color = mutedInk(), modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp))
        return
    }
    SearchPill(query, onQuery, stringResource(R.string.search_links), stringResource(R.string.clear_search), Modifier.padding(horizontal = 16.dp).padding(top = 8.dp))
    if (chips.isNotEmpty()) ChipRow(chips.map { Chip(it.key, it.label) }, onlyKey, { onChip(LinkChat(it.key, it.label)) }, PaddingValues(horizontal = 16.dp))
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        if (shown.isEmpty()) item(key = "none") { Text(stringResource(R.string.no_link_match), color = mutedInk(), modifier = Modifier.padding(8.dp)) }
        for ((group, rows) in groups) {
            item(key = "group:$group") { GroupTitle(groupTitle(group, today, locale)) }
            items(rows.size, key = { rows[it].url }) { at ->
                val g = rows[at]
                CardSlice(first = at == 0, last = at == rows.lastIndex) {
                    LinkRow(g, unfoldedUrl == g.url, ListTimes.short(g.ts, today, zone, locale, null), paired, actions)
                }
            }
        }
    }
}

@Composable
private fun LinkRow(g: LinkGroup, unfolded: Boolean, time: String, paired: Boolean, actions: LinkActions) {
    Column(Modifier.fillMaxWidth().clickable { actions.toggle(g.url) }) {
        // The open button's touch area gives the right column its own room below, so only the other two take the bottom padding.
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 10.dp)) {
            IconTile {
                val ink = MaterialTheme.colorScheme.onSecondaryContainer
                if (LinkDisplay.isYouTube(g.url)) Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
                else Text(LinkDisplay.initial(g.url), style = MaterialTheme.typography.titleMedium, color = ink)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).padding(bottom = 12.dp)) {
                Text(
                    LinkDisplay.label(g), style = MaterialTheme.typography.titleSmall,
                    maxLines = if (unfolded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis
                )
                if (!unfolded) g.notes.firstOrNull()?.let { n ->
                    Text(n, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!unfolded) Text(
                    LinkDisplay.foldedLine(g), style = MaterialTheme.typography.bodySmall, color = mutedInk(), maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Column(Modifier.padding(start = 4.dp), horizontalAlignment = Alignment.End) {
                Text(time, style = MaterialTheme.typography.bodySmall, color = mutedInk(), modifier = Modifier.padding(end = 12.dp, top = 2.dp))
                IconButton(onClick = { actions.open(g.url) }) {
                    Icon(AppIcons.OpenInNew, contentDescription = stringResource(R.string.open), modifier = Modifier.size(18.dp), tint = mutedInk())
                }
            }
        }
        if (unfolded) Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
            Text(g.url, style = MaterialTheme.typography.bodySmall, color = mutedInk())
            for (n in g.notes) Text(stringResource(R.string.link_note, n), style = MaterialTheme.typography.bodyMedium)
            for (l in LinkDisplay.shareLines(g)) Text(stringResource(R.string.link_shared, l), style = MaterialTheme.typography.bodySmall)
            for (l in LinkDisplay.sentLines(g)) Text(stringResource(R.string.link_sent, l), style = MaterialTheme.typography.bodySmall)
            for (l in LinkDisplay.gotLines(g)) Text(stringResource(R.string.link_got, l), style = MaterialTheme.typography.bodySmall)
            if (paired) NotePick(g.notes, { actions.send(g.url, it) }) { pick ->
                Button(onClick = pick, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(stringResource(R.string.share_send_to)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { actions.open(g.url) }) { Text(stringResource(R.string.open)) }
                TextButton(onClick = { actions.copy(g.url) }) { Text(stringResource(R.string.copy)) }
                NotePick(g.notes, { actions.share(g.url, it) }) { pick -> TextButton(onClick = pick) { Text(stringResource(R.string.share)) } }
            }
            TextButton(onClick = { actions.note(g.url) }) { Text(stringResource(if (g.notes.isEmpty()) R.string.link_note_add else R.string.link_note_edit)) }
        }
    }
}

/** A button that sends the link: it asks which of its notes goes with it, or none; a link without notes goes at once. */
@Composable
internal fun NotePick(notes: List<String>, go: (String) -> Unit, button: @Composable (pick: () -> Unit) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    Box {
        button { if (notes.isEmpty()) go("") else choosing = true }
        DropdownMenu(choosing, { choosing = false }) { NotePickItems(notes) { choosing = false; go(it) } }
    }
}

@Composable
internal fun NotePickItems(notes: List<String>, pick: (String) -> Unit) {
    for (n in notes.distinct()) DropdownMenuItem(
        text = { Text(stringResource(R.string.link_note, n), maxLines = 2, overflow = TextOverflow.Ellipsis) }, onClick = { pick(n) }
    )
    DropdownMenuItem(text = { Text(stringResource(R.string.link_only)) }, onClick = { pick("") })
}
