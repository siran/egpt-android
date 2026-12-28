package app.egpt.android.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.R
import app.egpt.android.data.Note
import app.egpt.android.data.NotesSync
import app.egpt.android.notes.NotesFilter
import app.egpt.android.notes.PinsLogic
import java.text.DateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

@Composable
fun NotesScreen(vm: AppViewModel, openDiary: () -> Unit, open: (String?) -> Unit) {
    val all by vm.notes.notes.collectAsState()
    val pins = PinsLogic.parse(all.firstOrNull { it.id == PinsLogic.ID }?.text)
    val notes = remember(all, pins) { PinsLogic.order(all, pins) }
    val sync by NotesSync.status.collectAsState()
    val syncFailed by NotesSync.failed.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var only by rememberSaveable { mutableStateOf<NotesFilter.Kind?>(null) }
    val listState = rememberLazyListState()
    val chips = remember(notes, only) { NotesFilter.chips(notes, only) }
    val shown = remember(notes, only, query) { NotesFilter.shown(notes, only, query) }
    NotesContent(
        shown, pins, chips, only, query, sync.ifEmpty { stringResource(R.string.sync_never) }, syncFailed, LocalDate.now(), ZoneId.systemDefault(), listState,
        // Back to the top, or the list would hold its place and leave the Diary card above it.
        onQuery = { query = it; listState.requestScrollToItem(0) },
        onKind = { only = if (only == it) null else it; listState.requestScrollToItem(0) },
        openDiary = openDiary, open = open,
        togglePin = { id -> vm.notes.edit(PinsLogic.ID) { PinsLogic.render(PinsLogic.toggle(PinsLogic.parse(it), id)) } }
    )
}

@Composable
internal fun NotesContent(
    shown: List<Note>, pins: List<String>, chips: List<NotesFilter.Kind>, only: NotesFilter.Kind?, query: String,
    sync: String, syncFailed: Boolean, today: LocalDate, zone: ZoneId, listState: LazyListState,
    onQuery: (String) -> Unit, onKind: (NotesFilter.Kind) -> Unit, openDiary: () -> Unit, open: (String?) -> Unit, togglePin: (String) -> Unit
) {
    var pinMenu by remember { mutableStateOf<String?>(null) }
    val locale = LocalConfiguration.current.locales[0]
    val yesterday = stringResource(R.string.yesterday)
    val groups = ListTimes.group(shown, { it.updatedAt }, today, zone) { it.id in pins }
    Header(stringResource(R.string.tab_notes))
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (syncFailed) SyncLine(sync, Modifier.padding(horizontal = 24.dp).padding(top = 8.dp))
            SearchPill(query, onQuery, stringResource(R.string.search_notes), stringResource(R.string.clear_search), Modifier.padding(horizontal = 16.dp).padding(top = 8.dp))
            if (chips.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(chips, key = { it.name }) { k ->
                    val label = when (k) {
                        NotesFilter.Kind.Own -> R.string.tab_notes
                        NotesFilter.Kind.Diary -> R.string.diary
                        NotesFilter.Kind.Links -> R.string.tab_links
                    }
                    FilterPill(stringResource(label), only == k, { onKind(k) })
                }
            }
            // The bottom space keeps the last row clear of the + button.
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp)) {
                if (query.isBlank()) item(key = "diary") {
                    Box(Modifier.padding(top = 4.dp)) {
                        SettingsCard {
                            CardRow(
                                stringResource(R.string.diary), DateFormat.getDateInstance(DateFormat.FULL, locale).format(Date.from(today.atStartOfDay(zone).toInstant())),
                                rememberVectorPainter(AppIcons.Book), onClick = openDiary
                            )
                        }
                    }
                }
                if (shown.isEmpty()) item(key = "none") {
                    Text(
                        stringResource(if (query.isBlank() && only == null) R.string.no_notes else R.string.no_note_match),
                        color = mutedInk(), modifier = Modifier.padding(8.dp)
                    )
                }
                for ((group, rows) in groups) {
                    item(key = "group:$group") { GroupTitle(groupTitle(group, today, locale)) }
                    items(rows.size, key = { rows[it].id }) { at ->
                        val n = rows[at]
                        val pinned = n.id in pins
                        CardSlice(first = at == 0, last = at == rows.lastIndex) {
                            Box {
                                NoteRow(n, pinned, ListTimes.short(n.updatedAt, today, zone, locale, yesterday.takeIf { pinned }), { open(n.id) }, { pinMenu = n.id })
                                DropdownMenu(expanded = pinMenu == n.id, onDismissRequest = { pinMenu = null }) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(if (pinned) R.string.unpin else R.string.pin)) },
                                        onClick = { pinMenu = null; togglePin(n.id) }
                                    )
                                }
                            }
                        }
                    }
                }
                if (!syncFailed) item(key = "sync") { SyncLine(sync, Modifier.padding(horizontal = 8.dp).padding(top = 16.dp)) }
            }
        }
        AddButton(stringResource(R.string.new_note), { open(null) }, Modifier.align(Alignment.BottomEnd).padding(16.dp))
    }
}

@Composable
private fun SyncLine(text: String, modifier: Modifier) = Text(text, style = MaterialTheme.typography.bodySmall, color = mutedInk(), modifier = modifier)

@Composable
internal fun groupTitle(g: ListTimes.Group, today: LocalDate, locale: Locale): String = when (g) {
    ListTimes.Group.Pinned -> stringResource(R.string.group_pinned)
    ListTimes.Group.Today -> stringResource(R.string.group_today)
    ListTimes.Group.Yesterday -> stringResource(R.string.yesterday)
    ListTimes.Group.Week -> stringResource(R.string.group_week)
    is ListTimes.Group.Month -> ListTimes.monthTitle(g, today, locale)
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun NoteRow(n: Note, pinned: Boolean, time: String, onClick: () -> Unit, onLongClick: () -> Unit) {
    val s = MaterialTheme.colorScheme
    val o = n.outbox
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (n.isConflict) IconTile(rememberVectorPainter(Icons.Filled.Warning), color = s.errorContainer, tint = s.onErrorContainer)
        else IconTile(
            rememberVectorPainter(
                when (NotesFilter.kindOf(n.id)) {
                    NotesFilter.Kind.Own -> AppIcons.Note
                    NotesFilter.Kind.Diary -> AppIcons.Book
                    NotesFilter.Kind.Links -> AppIcons.Link
                }
            )
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(n.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).alignByBaseline())
                RowTime(time, pinned, Modifier.alignByBaseline())
            }
            if (n.isConflict) Detail(stringResource(R.string.conflict_copy))
            if (o != null) Detail(
                if (o.sent) stringResource(R.string.outbox_sent, o.label, o.nodeName, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(o.sentAt)))
                else stringResource(R.string.outbox_to, o.label, o.nodeName),
                if (o.sent) Icons.Filled.Check else AppIcons.Clock
            )
        }
    }
}

/** A row's time at the right, behind the pin mark of a pinned one. */
@Composable
private fun RowTime(time: String, pinned: Boolean, modifier: Modifier) = Row(modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    val pin = stringResource(R.string.group_pinned)
    if (pinned) Icon(AppIcons.Pin, contentDescription = null, modifier = Modifier.padding(end = 3.dp).size(14.dp).semantics { contentDescription = pin }, tint = MaterialTheme.colorScheme.primary)
    Text(time, style = MaterialTheme.typography.bodySmall, color = mutedInk())
}

@Composable
private fun ColumnScope.Detail(text: String, icon: ImageVector? = null) = Row(verticalAlignment = Alignment.CenterVertically) {
    if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 4.dp).size(14.dp), tint = mutedInk())
    Text(text, style = MaterialTheme.typography.bodySmall, color = mutedInk())
}
