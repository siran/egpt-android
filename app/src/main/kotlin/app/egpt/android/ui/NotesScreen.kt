package app.egpt.android.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import app.egpt.android.notes.DiaryMatch
import app.egpt.android.notes.NotesFilter
import app.egpt.android.notes.PinsLogic
import java.text.DateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

enum class NotesView(@StringRes val label: Int) { Notes(R.string.tab_notes), Saved(R.string.saved), Diary(R.string.diary) }

/** The Notes tab: one switch over its three views. [offerUndo] says something with an Undo. */
@Composable
fun ColumnScope.NotesScreen(vm: AppViewModel, offerUndo: (String, String, () -> Unit) -> Unit, open: (String?) -> Unit) {
    var view by rememberSaveable { mutableStateOf(NotesView.Notes) }
    // The diary's chosen day (null: today, whatever day it is) and the month shown (null: the day's).
    var day by rememberSaveable { mutableStateOf<String?>(null) }
    var month by rememberSaveable { mutableStateOf<String?>(null) }
    val views = rememberSaveableStateHolder()
    BackHandler(enabled = view != NotesView.Notes) { view = NotesView.Notes }
    NotesFrame(view, { view = it }) {
        views.SaveableStateProvider(view.name) {
            when (view) {
                NotesView.Notes -> NotesList(vm, { day = it.toString(); month = null; view = NotesView.Diary }, open)
                NotesView.Saved -> SavedView(vm, offerUndo)
                NotesView.Diary -> DiaryView(vm, day, month, { day = it; month = null }, { month = it }, open)
            }
        }
    }
}

@Composable
internal fun ColumnScope.NotesFrame(view: NotesView, onView: (NotesView) -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Header(stringResource(R.string.tab_notes))
    SegmentedSwitch(
        NotesView.entries.map { stringResource(it.label) }, view.ordinal, { onView(NotesView.entries[it]) },
        Modifier.padding(horizontal = 16.dp).padding(top = 8.dp)
    )
    content()
}

@Composable
private fun ColumnScope.NotesList(vm: AppViewModel, openDay: (LocalDate) -> Unit, open: (String?) -> Unit) {
    val all by vm.notes.notes.collectAsState()
    val pins = PinsLogic.parse(all.firstOrNull { it.id == PinsLogic.ID }?.text)
    val notes = remember(all, pins) { PinsLogic.order(all, pins) }
    val sync by NotesSync.status.collectAsState()
    val syncFailed by NotesSync.failed.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val shown = remember(notes, query) { NotesFilter.own(notes, query) }
    val diary = remember(notes, query) { NotesFilter.diary(notes, query) }
    NotesContent(
        shown, pins, diary, query, sync.ifEmpty { stringResource(R.string.sync_never) }, syncFailed, LocalDate.now(), ZoneId.systemDefault(), listState,
        onQuery = { query = it; listState.requestScrollToItem(0) },
        openDay = openDay, open = open,
        togglePin = { id -> vm.notes.edit(PinsLogic.ID) { PinsLogic.render(PinsLogic.toggle(PinsLogic.parse(it), id)) } }
    )
}

@Composable
internal fun NotesContent(
    shown: List<Note>, pins: List<String>, diary: List<DiaryMatch>, query: String,
    sync: String, syncFailed: Boolean, today: LocalDate, zone: ZoneId, listState: LazyListState,
    onQuery: (String) -> Unit, openDay: (LocalDate) -> Unit, open: (String?) -> Unit, togglePin: (String) -> Unit
) {
    var pinMenu by remember { mutableStateOf<String?>(null) }
    val locale = LocalConfiguration.current.locales[0]
    val yesterday = stringResource(R.string.yesterday)
    val groups = ListTimes.group(shown, { it.updatedAt }, today, zone) { it.id in pins }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (syncFailed) SyncLine(sync, Modifier.padding(horizontal = 24.dp).padding(top = 8.dp))
            SearchPill(query, onQuery, stringResource(R.string.search_notes), stringResource(R.string.clear_search), Modifier.padding(horizontal = 16.dp).padding(top = 8.dp))
            // The bottom space keeps the last row clear of the + button.
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp)) {
                if (shown.isEmpty() && diary.isEmpty()) item(key = "none") {
                    Text(
                        stringResource(if (query.isBlank()) R.string.no_notes else R.string.no_note_match),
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
                if (diary.isNotEmpty()) item(key = "diary") { GroupTitle(stringResource(R.string.diary)) }
                items(diary.size, key = { "diary:${diary[it].date}" }) { at ->
                    val d = diary[at]
                    CardSlice(first = at == 0, last = at == diary.lastIndex) {
                        CardRow(ListTimes.dayTitle(d.date, today, locale), d.line, rememberVectorPainter(AppIcons.Book), onClick = { openDay(d.date) })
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
        else IconTile(rememberVectorPainter(AppIcons.Note))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(n.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).alignByBaseline())
                RowTime(time, pinned, Modifier.alignByBaseline())
            }
            val snippet = remember(n.text) { NotesFilter.snippet(n.text) }
            if (snippet.isNotEmpty()) Text(snippet, style = MaterialTheme.typography.bodySmall, color = mutedInk(), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
internal fun RowTime(time: String, pinned: Boolean, modifier: Modifier) = Row(modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    val pin = stringResource(R.string.group_pinned)
    if (pinned) Icon(AppIcons.Pin, contentDescription = null, modifier = Modifier.padding(end = 3.dp).size(14.dp).semantics { contentDescription = pin }, tint = MaterialTheme.colorScheme.primary)
    Text(time, style = MaterialTheme.typography.bodySmall, color = mutedInk())
}

@Composable
private fun ColumnScope.Detail(text: String, icon: ImageVector? = null) = Row(verticalAlignment = Alignment.CenterVertically) {
    if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 4.dp).size(14.dp), tint = mutedInk())
    Text(text, style = MaterialTheme.typography.bodySmall, color = mutedInk())
}
