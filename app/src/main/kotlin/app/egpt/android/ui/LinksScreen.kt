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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    fun search(q: String) { query = q; listState.requestScrollToItem(0) }
    if (links.isEmpty()) Text(stringResource(R.string.no_links), modifier = Modifier.padding(16.dp))
    if (links.isNotEmpty()) OutlinedTextField(
        value = query, onValueChange = { search(it) }, singleLine = true,
        placeholder = { Text(stringResource(R.string.search_links)) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { search("") }) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.clear_search)) }
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
    )
    val chips = onlyKey?.takeIf { k -> chats.none { it.key == k } }?.let { listOf(LinkChat(it, onlyLabel)) + chats } ?: chats
    if (links.isNotEmpty() && (chips.size > 1 || onlyKey != null)) LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(chips, key = { it.key }) { c ->
            val on = c.key == onlyKey
            FilterChip(
                selected = on,
                onClick = { onlyKey = if (on) null else c.key; onlyLabel = c.label; listState.requestScrollToItem(0) },
                label = { Text(c.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp)) }
            )
        }
    }
    if (links.isNotEmpty() && shown.isEmpty()) Text(stringResource(R.string.no_link_match), modifier = Modifier.padding(16.dp))
    val nodes by vm.nodes.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        items(shown, key = { it.url }) { g ->
            val unfolded = open == g.url
            Column(Modifier.fillMaxWidth().clickable { open = if (unfolded) null else g.url }) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        Text(
                            LinkDisplay.label(g), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                            maxLines = if (unfolded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis
                        )
                        if (!unfolded) g.notes.firstOrNull()?.let { n ->
                            Text(n, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (!unfolded) Text(
                            LinkDisplay.foldedLine(g), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { vm.openUrl(g.url) }) {
                        val openLabel = stringResource(R.string.open)
                        Text("\u2197", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { contentDescription = openLabel })
                    }
                }
                if (unfolded) Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
                    Text(g.url, style = MaterialTheme.typography.bodySmall)
                    for (n in g.notes) Text(stringResource(R.string.link_note, n), style = MaterialTheme.typography.bodyMedium)
                    for (l in LinkDisplay.shareLines(g)) Text(stringResource(R.string.link_shared, l), style = MaterialTheme.typography.bodySmall)
                    for (l in LinkDisplay.sentLines(g)) Text(stringResource(R.string.link_sent, l), style = MaterialTheme.typography.bodySmall)
                    for (l in LinkDisplay.gotLines(g)) Text(stringResource(R.string.link_got, l), style = MaterialTheme.typography.bodySmall)
                    if (nodes.isNotEmpty()) Button(onClick = { vm.sendLink(g.url) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(stringResource(R.string.share_send_to)) }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { vm.openUrl(g.url) }) { Text(stringResource(R.string.open)) }
                        TextButton(onClick = { vm.copyText(g.url) }) { Text(stringResource(R.string.copy)) }
                        TextButton(onClick = { vm.shareText(g.url) }) { Text(stringResource(R.string.share)) }
                    }
                    TextButton(onClick = {
                        draft = vm.linkNoteTarget(g.url)?.current.orEmpty()
                        editing = g.url
                    }) { Text(stringResource(if (g.notes.isEmpty()) R.string.link_note_add else R.string.link_note_edit)) }
                }
            }
            HorizontalDivider()
        }
    }
}
