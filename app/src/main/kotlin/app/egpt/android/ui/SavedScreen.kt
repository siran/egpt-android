package app.egpt.android.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.R
import app.egpt.android.links.LinkDisplay
import app.egpt.android.notes.NotesFilter
import app.egpt.android.notes.Saved
import app.egpt.android.notes.SavedLogic
import java.time.LocalDate
import java.time.ZoneId

/** A saved message: its note's [id] and [body], when it was saved, and the node it needs when the phone has not got it. */
internal data class SavedRow(val id: String, val body: String, val savedAt: Long, val saved: Saved, val elsewhere: String? = null)

/** The voice note's own words in a saved note, which are English. */
private const val VOICE = "\uD83C\uDFA4 Voice note"

@Composable
internal fun ColumnScope.SavedView(vm: AppViewModel, offerUndo: (String, String, () -> Unit) -> Unit) {
    val notes by vm.notes.notes.collectAsState()
    val nodes by vm.nodes.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var onlyKey by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    // The store's order is the web list's: the latest saved first.
    val all = remember(notes, nodes) {
        val paired = nodes.map { it.nodeName }
        notes.filter { SavedLogic.isSavedId(it.id) }.mapNotNull { n ->
            SavedLogic.parseBody(n.text)?.let { SavedRow(n.id, n.text, n.updatedAt, it, SavedLogic.elsewhere(it.ref, paired)) }
        }
    }
    val unsaved = stringResource(R.string.unsaved)
    val undo = stringResource(R.string.editor_undo)
    SavedContent(
        all, query, onlyKey, LocalDate.now(), ZoneId.systemDefault(), listState,
        onQuery = { query = it; listState.requestScrollToItem(0) },
        onChip = { onlyKey = if (it == onlyKey) null else it; listState.requestScrollToItem(0) },
        open = { vm.openSaved(it.saved) },
        copy = { vm.copyText(it.saved.text) },
        unsave = { row ->
            vm.notes.delete(row.id)
            offerUndo(unsaved, undo) { if (vm.notes.get(row.id) == null) vm.notes.save(row.id, row.body) }
        }
    )
}

@Composable
internal fun SavedContent(
    all: List<SavedRow>, query: String, onlyKey: String?, today: LocalDate, zone: ZoneId, listState: LazyListState,
    onQuery: (String) -> Unit, onChip: (String) -> Unit, open: (SavedRow) -> Unit, copy: (SavedRow) -> Unit, unsave: (SavedRow) -> Unit
) {
    val locale = LocalConfiguration.current.locales[0]
    val you = stringResource(R.string.saved_you)
    val chats = remember(all) { SavedLogic.chatsOf(all.map { it.saved.ref }) }
    // With one conversation, or the chosen one gone, there is nothing to narrow.
    val chosen = onlyKey?.takeIf { k -> chats.size > 1 && chats.any { it.key == k } }
    val shown = all.filter { row ->
        val r = row.saved.ref
        (chosen == null || SavedLogic.chatKey(r) == chosen) && LinkDisplay.hasWords("${r.title}\n${if (r.mine) you else r.who}\n${row.saved.text}", query)
    }
    var menu by remember { mutableStateOf<String?>(null) }
    val yesterday = stringResource(R.string.yesterday)
    // The message's own time; the hour alone only under its own day.
    fun time(row: SavedRow): String {
        val ts = row.saved.ref.ts
        val sameDay = ListTimes.day(ts, zone) == ListTimes.day(row.savedAt, zone)
        return ListTimes.short(ts, today, zone, locale, yesterday.takeUnless { sameDay })
    }
    SearchPill(query, onQuery, stringResource(R.string.search_saved), stringResource(R.string.clear_search), Modifier.padding(horizontal = 16.dp).padding(top = 8.dp))
    if (chats.size > 1) ChipRow(chats.map { Chip(it.key, it.label) }, chosen, { onChip(it.key) }, PaddingValues(horizontal = 16.dp))
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
        if (shown.isEmpty()) item(key = "none") {
            Text(stringResource(if (all.isEmpty()) R.string.no_saved else R.string.no_saved_match), color = mutedInk(), modifier = Modifier.padding(8.dp))
        }
        for ((group, rows) in ListTimes.group(shown, { it.savedAt }, today, zone)) {
            item(key = "group:$group") { GroupTitle(groupTitle(group, today, locale)) }
            items(rows.size, key = { rows[it].id }) { at ->
                val row = rows[at]
                CardSlice(first = at == 0, last = at == rows.lastIndex) {
                    Box {
                        SavedLine(row, time(row), you, { open(row) }, { menu = row.id }, { copy(row) })
                        DropdownMenu(expanded = menu == row.id, onDismissRequest = { menu = null }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.unsave)) }, onClick = { menu = null; unsave(row) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun SavedLine(row: SavedRow, time: String, you: String, onClick: () -> Unit, onLongClick: () -> Unit, onCopy: () -> Unit) {
    val r = row.saved.ref
    val network = LinkDisplay.network(r.surface)
    val voice = stringResource(R.string.voice_note)
    val words = remember(row.saved.text, voice) {
        if (row.saved.text == VOICE) VOICE.replace("Voice note", voice)
        else row.saved.text.lines().map { NotesFilter.plain(it) }.filter { it.isNotEmpty() }.joinToString(" ")
    }
    val who = if (r.mine) you else r.who
    Row(
        Modifier.fillMaxWidth()
            // A message of a node that is not paired stays put: another node's chat of the same id is another chat.
            .combinedClickable(onClick = if (row.elsewhere == null) onClick else ({}), onLongClickLabel = stringResource(R.string.unsave), onLongClick = onLongClick)
            .heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconTile(Modifier.semantics { contentDescription = network }) {
            Icon(rememberVectorPainter(AppIcons.network(r.surface)), contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(r.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).alignByBaseline())
                RowTime(time, false, Modifier.alignByBaseline())
            }
            Text(
                (if (who.isBlank()) "" else "$who \u00b7 ") + "\u201c$words\u201d", style = MaterialTheme.typography.bodySmall,
                color = mutedInk(), maxLines = 3, overflow = TextOverflow.Ellipsis
            )
            row.elsewhere?.let { Text(stringResource(R.string.saved_on_node, it), style = MaterialTheme.typography.labelMedium) }
        }
        IconButton(onClick = onCopy) {
            Icon(rememberVectorPainter(AppIcons.Copy), contentDescription = stringResource(R.string.copy), modifier = Modifier.size(20.dp), tint = mutedInk())
        }
    }
}
