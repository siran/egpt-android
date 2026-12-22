package app.egpt.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.R
import app.egpt.android.data.NotesSync
import app.egpt.android.notes.DiaryItem
import app.egpt.android.notes.DiaryLogic
import app.egpt.android.notes.DiaryResult
import app.egpt.android.notes.MarkdownParse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

private const val SAVE_DELAY_MS = 800L

private fun kindIcon(kind: String) = when (kind) {
    "voice" -> "\uD83C\uDFA4"
    "link" -> "\uD83D\uDD17"
    "note" -> "\uD83D\uDCDD"
    else -> "\uD83D\uDDBC"
}

/** One day: its note, written here, and under it the timeline the node builds from the day's files, links and notes. */
@Composable
fun DiaryScreen(vm: AppViewModel, openNote: (String) -> Unit, back: () -> Unit) {
    val ctx = LocalContext.current
    var dayText by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val date = remember(dayText) { LocalDate.parse(dayText) }
    val id = remember(date) { DiaryLogic.noteId(date) }
    val notes by vm.notes.notes.collectAsState()
    val nodes by vm.nodes.collectAsState()
    val imageApi = remember(nodes) { vm.imageApi() }
    val stored = notes.firstOrNull { it.id == id }?.text
    // `base` is the text the store had when this screen last took it or wrote it; `text` runs ahead of it while the user types.
    var base by remember(id) { mutableStateOf(stored ?: "") }
    val st = remember(id) { EditorState(stored ?: "") }
    var preview by rememberSaveable { mutableStateOf(false) }

    fun persist() {
        if (st.text != base && st.text.isNotBlank()) { vm.notes.save(id, st.text); base = st.text }
    }

    val image = rememberImageInsert(vm, st) {
        persist()
        if (vm.notes.get(id) == null) vm.notes.edit(id) { it ?: DiaryLogic.newBody(date) }
        id
    }

    // What arrives from the store (another device by sync, the widget) replaces the text unless the user is in the middle of typing.
    LaunchedEffect(stored) {
        if (stored != null && stored != base && st.text == base) { st.replaceText(stored); base = stored }
    }
    // The day's note is made when its diary is first opened, today's alone; a past day waits for its first words.
    LaunchedEffect(id) {
        if (date == LocalDate.now() && vm.notes.get(id) == null) {
            withContext(Dispatchers.IO) { try { NotesSync.syncAll(ctx) } catch (_: Exception) {} }
            if (vm.notes.get(id) == null) vm.notes.edit(id) { it ?: DiaryLogic.newBody(date) }
        }
    }
    LaunchedEffect(st.text) { delay(SAVE_DELAY_MS); persist() }

    var reload by remember { mutableIntStateOf(0) }
    var result by remember(date) { mutableStateOf<DiaryResult?>(null) }
    LaunchedEffect(date, reload) {
        result = DiaryResult(vm.diaryCached(date), false).takeIf { reload == 0 && it.items != null }
        result = vm.diaryTimeline(date)
    }

    Header(
        DateFormat.getDateInstance(DateFormat.FULL).format(Date.from(date.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant())),
        onBack = { persist(); back() }
    ) {
        val prev = stringResource(R.string.diary_prev_day)
        val next = stringResource(R.string.diary_next_day)
        IconButton(onClick = { persist(); dayText = DiaryLogic.shift(date, -1).toString() }) {
            Text("\u2039", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { contentDescription = prev })
        }
        IconButton(onClick = { persist(); dayText = DiaryLogic.shift(date, 1).toString() }) {
            Text("\u203A", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { contentDescription = next })
        }
        IconButton(onClick = { preview = !preview }) {
            if (preview) Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.note_edit))
            else Icon(EyeIcon, contentDescription = stringResource(R.string.note_preview))
        }
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (preview) MarkdownPreview(st.text, { line -> st.replaceText(MarkdownParse.toggleCheck(st.text, line)); persist() }, Modifier.fillMaxWidth().weight(1f), api = imageApi)
            else {
                OutlinedTextField(st.value, { st.onChange(it) }, readOnly = image.busy, modifier = Modifier.fillMaxWidth().weight(1f), placeholder = { Text(stringResource(R.string.write_note)) })
                if (image.busy) Text(stringResource(R.string.editor_image_uploading), style = MaterialTheme.typography.bodySmall)
                EditorToolbar(st, image.launch, image.busy)
            }
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.diary_timeline), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { reload++ }) { Text(stringResource(R.string.refresh)) }
        }
        val r = result
        val rows = r?.items
        when {
            r == null -> Text(stringResource(R.string.loading), modifier = Modifier.padding(16.dp))
            rows == null -> Text(stringResource(R.string.diary_offline_none), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            else -> {
                if (!r.fresh) Text(stringResource(R.string.diary_offline_stale), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
                if (rows.isEmpty()) Text(stringResource(R.string.diary_nothing), modifier = Modifier.padding(16.dp))
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    items(DiaryLogic.newestFirst(rows)) { i -> TimelineRow(i) { if (i.kind == "note" && i.note != null) { persist(); openNote(i.note) } else vm.openDiaryItem(i) } }
                }
            }
        }
    }
}

@Composable
private fun TimelineRow(i: DiaryItem, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(kindIcon(i.kind), style = MaterialTheme.typography.titleMedium)
            Column(Modifier.weight(1f)) {
                Text(i.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val sub = listOfNotNull(SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(i.ts)), i.chatTitle).joinToString(" \u00b7 ")
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        HorizontalDivider()
    }
}
