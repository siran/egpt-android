package app.egpt.android.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

private const val SAVE_DELAY_MS = 800L

private const val POLL_MS = 60_000L

private fun kindIcon(i: DiaryItem) = when (i.kind) {
    "link" -> "\uD83D\uDD17"
    "note" -> "\uD83D\uDCDD"
    else -> when (DiaryLabel.typeOf(i)) {
        DiaryLabel.Type.VOICE -> "\uD83C\uDFA4"
        DiaryLabel.Type.PHOTO -> "\uD83D\uDDBC"
        DiaryLabel.Type.VIDEO -> "\uD83C\uDFAC"
        DiaryLabel.Type.DOCUMENT -> "\uD83D\uDCC4"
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
    BoxWithConstraints(Modifier.fillMaxSize()) {
    // The note takes what its text needs, half the screen at most; the timeline has the rest, and all of it in a search.
    val noteMax = maxHeight / 2
    Column(Modifier.fillMaxSize()) {
        if (!searching) Column(Modifier.fillMaxWidth().heightIn(max = noteMax).padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (preview) MarkdownPreview(st.text, { line -> st.replaceText(MarkdownParse.toggleCheck(st.text, line)); persist() }, Modifier.fillMaxWidth().weight(1f, fill = false), api = imageApi)
            else {
                OutlinedTextField(st.value, { st.onChange(it) }, readOnly = image.busy, modifier = Modifier.fillMaxWidth().weight(1f, fill = false), placeholder = { Text(stringResource(R.string.write_note)) })
                if (image.busy) Text(stringResource(R.string.editor_image_uploading), style = MaterialTheme.typography.bodySmall)
                EditorToolbar(st, image.launch, image.busy)
            }
        }
        HorizontalDivider()
        if (searching) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { if (askFocus) { askFocus = false; focus.requestFocus() } }
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text(stringResource(R.string.diary_search)) },
                trailingIcon = { IconButton(onClick = { closeSearch() }) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.close)) } },
                modifier = Modifier.fillMaxWidth().focusRequester(focus).padding(horizontal = 16.dp, vertical = 4.dp)
            )
        } else Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.diary_timeline), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            IconButton(onClick = { askFocus = true; searching = true }) { Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.diary_search)) }
        }
        val r = result
        val rows = r?.items
        when {
            r == null -> Text(stringResource(R.string.loading), modifier = Modifier.padding(16.dp))
            rows == null -> Text(stringResource(R.string.diary_offline_none), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            else -> {
                if (!r.fresh) Text(stringResource(R.string.diary_offline_stale), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
                if (rows.isEmpty()) Text(stringResource(R.string.diary_nothing), modifier = Modifier.padding(16.dp))
                val chats = DiaryLogic.chatsOf(rows).let { l -> onlyKey?.takeIf { k -> k != DiaryLogic.NOTES && l.none { it.key == k } }?.let { listOf(DiaryChat(it, onlyLabel)) + l } ?: l }
                if (DiaryLogic.offersChips(rows, onlyKey)) LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (DiaryLogic.offersNotes(rows, onlyKey)) item(key = DiaryLogic.NOTES) {
                        val on = onlyKey == DiaryLogic.NOTES
                        FilterChip(selected = on, onClick = { onlyKey = if (on) null else DiaryLogic.NOTES }, label = { Text("\uD83D\uDCDD " + stringResource(R.string.tab_notes)) })
                    }
                    items(chats, key = { it.key }) { c ->
                        val on = c.key == onlyKey
                        FilterChip(selected = on, onClick = { onlyKey = if (on) null else c.key; onlyLabel = c.label }, label = { Text(c.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp)) })
                    }
                }
                val narrowed = DiaryLogic.narrowed(rows, onlyKey)
                if (rows.isNotEmpty() && narrowed.isEmpty()) Text(stringResource(if (onlyKey == DiaryLogic.NOTES) R.string.diary_nothing_notes else R.string.diary_nothing_chat), modifier = Modifier.padding(16.dp))
                val all = narrowed.map { it to labelOf(it) }
                val found = all.filter { (i, label) -> DiaryLogic.matches(i, label, i.note?.let { n -> notes.firstOrNull { it.id == n }?.text }, query) }
                if (narrowed.isNotEmpty() && found.isEmpty()) Text(stringResource(R.string.diary_nothing_match), modifier = Modifier.padding(16.dp))
                val shown = found.map { it.first }
                val labels = found.map { it.second }
                var galleryAt by remember(id) { mutableStateOf<Int?>(null) }
                if (imageApi != null) galleryAt?.let { at ->
                    ImageGallery(GalleryLogic.fromTimeline(shown) { labels[shown.indexOf(it)] }, at, imageApi) { galleryAt = null }
                }
                LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState) {
                    items(shown) { i ->
                        val jump: (() -> Unit)? = if (i.chatId == null) null else ({ persist(); vm.openDiaryChat(i) })
                        TimelineRow(i, imageApi, { galleryAt = GalleryLogic.indexOfItem(shown, i) }, jump) {
                            if (i.kind == "note" && i.note != null) { persist(); openNote(i.note) } else vm.openDiaryItem(i)
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun TimelineRow(i: DiaryItem, api: NodeApi?, openImage: () -> Unit, jump: (() -> Unit)?, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val isImage = DiaryLabel.isImage(i) && i.url != null && api != null
    val thumbTarget = i.thumbUrl ?: i.url
    var thumb by remember(api?.baseUrl, thumbTarget) { mutableStateOf<Bitmap?>(null) }
    if (isImage && thumbTarget != null) {
        LaunchedEffect(api?.baseUrl, thumbTarget) {
            val w = if (i.thumbUrl != null) 240 else ctx.resources.displayMetrics.widthPixels
            thumb = NoteImages.cached(api!!.baseUrl, thumbTarget) ?: withContext(Dispatchers.IO) { NoteImages.load(ctx, api, thumbTarget, w) }
        }
    }
    val tap = if (isImage) openImage else onClick
    // The row goes to the message; its picture or icon opens the thing itself.
    Column(Modifier.fillMaxWidth().clickable(onClick = jump ?: tap)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clickable(onClick = tap)) {
                if (isImage) {
                    val shape = RoundedCornerShape(8.dp)
                    val b = thumb
                    if (b != null) Image(b.asImageBitmap(), null, Modifier.size(56.dp).clip(shape), contentScale = ContentScale.Crop)
                    else Box(Modifier.size(56.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                        Text(kindIcon(i), style = MaterialTheme.typography.titleMedium)
                    }
                } else Text(kindIcon(i), style = MaterialTheme.typography.titleMedium)
            }
            Column(Modifier.weight(1f)) {
                Text(labelOf(i), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val sub = listOfNotNull(SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(i.ts)), i.chatTitle).joinToString(" \u00b7 ")
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        HorizontalDivider()
    }
}
