package app.egpt.android.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.material3.Surface
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.egpt.android.data.NoteImages
import app.egpt.android.net.NodeApi
import app.egpt.android.notes.DiaryLabel
import app.egpt.android.notes.GalleryLogic
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import app.egpt.android.AppViewModel
import app.egpt.android.R
import app.egpt.android.data.NotesSync
import app.egpt.android.notes.DiaryChat
import app.egpt.android.notes.DiaryItem
import app.egpt.android.notes.DiaryLogic
import app.egpt.android.notes.DiaryResult
import app.egpt.android.notes.MarkdownParse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale

private const val SAVE_DELAY_MS = 800L

private const val POLL_MS = 60_000L

private fun kindIcon(i: DiaryItem): ImageVector = when (i.kind) {
    "link" -> AppIcons.Link
    "note" -> AppIcons.Note
    else -> when (DiaryLabel.typeOf(i)) {
        DiaryLabel.Type.VOICE -> AppIcons.Mic
        DiaryLabel.Type.PHOTO -> AppIcons.Image
        DiaryLabel.Type.VIDEO -> AppIcons.Video
        DiaryLabel.Type.DOCUMENT -> AppIcons.Note
    }
}

@Composable
private fun labelOf(i: DiaryItem): String = when (val p = DiaryLabel.pick(i)) {
    is DiaryLabel.Pick.Text -> p.text
    is DiaryLabel.Pick.Typed -> {
        val type = stringResource(
            when (p.type) {
                DiaryLabel.Type.PHOTO -> R.string.diary_type_photo
                DiaryLabel.Type.VOICE -> R.string.diary_type_voice
                DiaryLabel.Type.VIDEO -> R.string.diary_type_video
                DiaryLabel.Type.DOCUMENT -> R.string.diary_type_document
            }
        )
        if (p.from != null) stringResource(R.string.diary_type_from, type, p.from) else type
    }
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
    // The one chat (or DiaryLogic.NOTES) the timeline is narrowed to; kept from day to day, as the search is.
    var onlyKey by rememberSaveable { mutableStateOf<String?>(null) }
    var onlyLabel by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // Set by the tap alone, so coming back to an open search does not raise the keyboard.
    var askFocus by remember { mutableStateOf(false) }
    fun closeSearch() { searching = false; query = "" }
    BackHandler(enabled = searching) { closeSearch() }
    val listState = rememberSaveable(dayText, saver = LazyListState.Saver) { LazyListState() }

    fun persist() {
        if (st.text != base && st.text.isNotBlank()) {
            // Joined to what the store took in since (a quick note, a voice note, a sync) instead of written over it.
            val now = vm.notes.saveMerged(id, base, st.text)
            if (now != st.text) st.replaceText(now)
            base = now
        }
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

    var result by remember(date) { mutableStateOf<DiaryResult?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Loads on open and on day change; again whenever the screen comes back, and every minute while it shows today.
    LaunchedEffect(date) {
        result = DiaryResult(vm.diaryCached(date), false).takeIf { it.items != null }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                result = vm.diaryTimeline(date)
                if (date != LocalDate.now()) break
                delay(POLL_MS)
            }
        }
    }

    val r = result
    val rows = r?.items.orEmpty()
    val narrowed = DiaryLogic.narrowed(rows, onlyKey)
    val found = narrowed.map { it to labelOf(it) }
        .filter { (i, label) -> DiaryLogic.matches(i, label, i.note?.let { n -> notes.firstOrNull { it.id == n }?.text }, query) }
    val shown = found.map { it.first }
    val labels = found.map { it.second }
    val chats = DiaryLogic.chatsOf(rows).let { l -> onlyKey?.takeIf { k -> k != DiaryLogic.NOTES && l.none { it.key == k } }?.let { listOf(DiaryChat(it, onlyLabel)) + l } ?: l }
    val offered = DiaryLogic.offersChips(rows, onlyKey)
    var galleryAt by remember(id) { mutableStateOf<Int?>(null) }
    if (imageApi != null) galleryAt?.let { at ->
        ImageGallery(GalleryLogic.fromTimeline(shown) { labels[shown.indexOf(it)] }, at, imageApi) { galleryAt = null }
    }
    // The row's picture or icon opens the thing itself; a row with no message to go to does the same.
    fun openThing(i: DiaryItem) {
        if (imageApi != null && DiaryLabel.isImage(i) && i.url != null) galleryAt = GalleryLogic.indexOfItem(shown, i)
        else if (i.kind == "note" && i.note != null) { persist(); openNote(i.note) }
        else vm.openDiaryItem(i)
    }
    DiaryContent(
        date = date, today = LocalDate.now(), zone = ZoneId.systemDefault(), preview = preview, searching = searching, query = query,
        result = r, rows = found, narrowedEmpty = narrowed.isEmpty(), chats = if (offered) chats else emptyList(),
        notesChip = offered && DiaryLogic.offersNotes(rows, onlyKey), onlyKey = onlyKey, listState = listState, askFocus = askFocus,
        note = { modifier ->
            if (preview) DiaryCard(modifier) {
                MarkdownPreview(st.text, { line -> st.replaceText(MarkdownParse.toggleCheck(st.text, line)); persist() }, Modifier.fillMaxWidth().padding(16.dp), api = imageApi)
            }
            else DiaryNoteBox(st, image.busy, image.launch, modifier)
        },
        thumb = { timelineThumb(it, imageApi) },
        actions = DiaryActions(
            back = { persist(); back() },
            shift = { step -> persist(); dayText = DiaryLogic.shift(date, step).toString() },
            togglePreview = { preview = !preview },
            openSearch = { askFocus = true; searching = true },
            closeSearch = { closeSearch() },
            query = { query = it },
            chip = { key, label -> onlyKey = if (key == onlyKey) null else key; if (label != null) onlyLabel = label },
            focused = { askFocus = false },
            row = { i -> if (i.chatId != null) { persist(); vm.openDiaryChat(i) } else openThing(i) },
            mark = { openThing(it) }
        )
    )
}

internal class DiaryActions(
    val back: () -> Unit, val shift: (Long) -> Unit, val togglePreview: () -> Unit, val openSearch: () -> Unit, val closeSearch: () -> Unit,
    val query: (String) -> Unit, val chip: (String, String?) -> Unit, val focused: () -> Unit, val row: (DiaryItem) -> Unit, val mark: (DiaryItem) -> Unit
)

@Composable
internal fun DiaryContent(
    date: LocalDate, today: LocalDate, zone: ZoneId, preview: Boolean, searching: Boolean, query: String,
    result: DiaryResult?, rows: List<Pair<DiaryItem, String>>, narrowedEmpty: Boolean, chats: List<DiaryChat>, notesChip: Boolean, onlyKey: String?,
    listState: LazyListState, askFocus: Boolean, note: @Composable (Modifier) -> Unit, thumb: @Composable (DiaryItem) -> Bitmap?,
    actions: DiaryActions
) {
    Header(ListTimes.dayTitle(date, today, LocalConfiguration.current.locales[0]), onBack = actions.back) {
        IconButton(onClick = { actions.shift(-1) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.diary_prev_day))
        }
        IconButton(onClick = { actions.shift(1) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.diary_next_day))
        }
        IconButton(onClick = actions.togglePreview) {
            if (preview) Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.note_edit))
            else Icon(EyeIcon, contentDescription = stringResource(R.string.note_preview))
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
    // The note takes what its text needs, half the screen at most; the timeline has the rest, and all of it in a search.
    val noteMax = maxHeight / 2
    Column(Modifier.fillMaxSize()) {
        if (!searching) Column(Modifier.fillMaxWidth().heightIn(max = noteMax).padding(horizontal = 16.dp).padding(top = 12.dp)) {
            note(Modifier.fillMaxWidth().weight(1f, fill = false))
        }
        if (searching) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { if (askFocus) { actions.focused(); focus.requestFocus() } }
            SearchPill(
                query, actions.query, stringResource(R.string.diary_search), stringResource(R.string.close),
                Modifier.padding(horizontal = 16.dp).padding(top = 8.dp), Modifier.focusRequester(focus), onClose = actions.closeSearch
            )
        } else Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            GroupTitle(stringResource(R.string.diary_timeline), Modifier.weight(1f), top = 6.dp)
            IconButton(onClick = actions.openSearch) {
                Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.diary_search), tint = mutedInk())
            }
        }
        val lines = result?.items
        val said = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
        when {
            result == null -> Text(stringResource(R.string.loading), color = mutedInk(), modifier = said)
            lines == null -> Text(stringResource(R.string.diary_offline_none), style = MaterialTheme.typography.bodySmall, color = mutedInk(), modifier = said)
            else -> {
                if (!result.fresh) Text(stringResource(R.string.diary_offline_stale), style = MaterialTheme.typography.bodySmall, color = mutedInk(), modifier = Modifier.padding(horizontal = 24.dp))
                if (lines.isEmpty()) Text(stringResource(R.string.diary_nothing), color = mutedInk(), modifier = said)
                if (chats.isNotEmpty() || notesChip) LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (notesChip) item(key = DiaryLogic.NOTES) {
                        FilterPill(stringResource(R.string.tab_notes), onlyKey == DiaryLogic.NOTES, { actions.chip(DiaryLogic.NOTES, null) }, AppIcons.Note)
                    }
                    items(chats, key = { it.key }) { c -> FilterPill(c.label, c.key == onlyKey, { actions.chip(c.key, c.label) }) }
                }
                if (lines.isNotEmpty() && narrowedEmpty) Text(stringResource(if (onlyKey == DiaryLogic.NOTES) R.string.diary_nothing_notes else R.string.diary_nothing_chat), color = mutedInk(), modifier = said)
                if (!narrowedEmpty && rows.isEmpty()) Text(stringResource(R.string.diary_nothing_match), color = mutedInk(), modifier = said)
                LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
                    items(rows.size) { at ->
                        val (i, label) = rows[at]
                        CardSlice(first = at == 0, last = at == rows.lastIndex) {
                            TimelineRow(i, label, zone, thumb(i), { actions.mark(i) }, { actions.row(i) })
                        }
                    }
                }
            }
        }
    }
    }
}

/** The note's card: the lists' shape, with a thin quiet border. */
@Composable
internal fun DiaryCard(modifier: Modifier, content: @Composable () -> Unit) = Surface(
    modifier, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), content = content
)

/** The day's note, written here: a card with a thin quiet border, its toolbar under it. */
@Composable
internal fun DiaryNoteBox(st: EditorState, uploading: Boolean, onImage: (() -> Unit)?, modifier: Modifier) {
    Column(modifier) {
        val s = MaterialTheme.colorScheme
        OutlinedTextField(
            st.value, { st.onChange(it) }, readOnly = uploading, modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
            placeholder = { Text(stringResource(R.string.write_note), color = mutedInk()) }, shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = s.surfaceContainer, unfocusedContainerColor = s.surfaceContainer,
                focusedBorderColor = s.outline, unfocusedBorderColor = s.outlineVariant
            )
        )
        if (uploading) Text(stringResource(R.string.editor_image_uploading), style = MaterialTheme.typography.bodySmall)
        EditorToolbar(st, onImage, uploading)
    }
}

/** The small picture of an image line, once the node has given it. */
@Composable
private fun timelineThumb(i: DiaryItem, api: NodeApi?): Bitmap? {
    val ctx = LocalContext.current
    val target = i.thumbUrl ?: i.url
    if (!DiaryLabel.isImage(i) || i.url == null || api == null || target == null) return null
    var thumb by remember(api.baseUrl, target) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(api.baseUrl, target) {
        val w = if (i.thumbUrl != null) 240 else ctx.resources.displayMetrics.widthPixels
        thumb = NoteImages.cached(api.baseUrl, target) ?: withContext(Dispatchers.IO) { NoteImages.load(ctx, api, target, w) }
    }
    return thumb
}

// The row goes to the message; its picture or icon opens the thing itself.
@Composable
private fun TimelineRow(i: DiaryItem, label: String, zone: ZoneId, thumb: Bitmap?, onMark: () -> Unit, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(start = 10.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onMark), contentAlignment = Alignment.Center) {
            if (thumb != null) Image(thumb.asImageBitmap(), null, Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
            else IconTile(rememberVectorPainter(kindIcon(i)))
        }
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val time = Instant.ofEpochMilli(i.ts).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
            Text(
                listOfNotNull(time, i.chatTitle).joinToString(" \u00b7 "), style = MaterialTheme.typography.bodySmall,
                color = mutedInk(), maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}
