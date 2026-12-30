package app.egpt.android.ui

import android.content.res.Resources
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import app.egpt.android.notes.Block
import app.egpt.android.notes.MonthLogic
import java.time.DayOfWeek
import java.time.YearMonth
import java.time.format.TextStyle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import app.egpt.android.AppViewModel
import app.egpt.android.R
import app.egpt.android.notes.DiaryChat
import app.egpt.android.notes.DiaryItem
import app.egpt.android.notes.DiaryLogic
import app.egpt.android.notes.DiaryResult
import app.egpt.android.notes.MarkdownParse
import app.egpt.android.notes.SavedLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale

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

/** A month to choose a day from, then that day: its note, and the timeline the node builds from its files, links and notes. */
@Composable
internal fun ColumnScope.DiaryView(
    vm: AppViewModel, day: String?, shownMonth: String?, onDay: (String?) -> Unit, onMonth: (String?) -> Unit, open: (String?) -> Unit
) {
    val today = LocalDate.now()
    val date = day?.let { LocalDate.parse(it) } ?: today
    val month = shownMonth?.let { YearMonth.parse(it) } ?: YearMonth.from(date)
    val id = DiaryLogic.noteId(date)
    val notes by vm.notes.notes.collectAsState()
    val nodes by vm.nodes.collectAsState()
    val imageApi = remember(nodes) { vm.imageApi() }
    // The one chat (or DiaryLogic.NOTES) the timeline is narrowed to; kept from day to day, as the search is.
    var onlyKey by rememberSaveable { mutableStateOf<String?>(null) }
    var onlyLabel by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // Set by the tap alone, so coming back to an open search does not raise the keyboard.
    var askFocus by remember { mutableStateOf(false) }
    fun closeSearch() { searching = false; query = "" }
    BackHandler(enabled = searching) { closeSearch() }
    val listState = rememberLazyListState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    // Asked when the month is shown and when the screen comes back.
    val wrote = remember(notes, month) { DiaryLogic.writtenDays(notes, month) }
    var happened by remember(month) { mutableStateOf(vm.diaryMonthCached(month)) }
    LaunchedEffect(month) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { happened = vm.diaryMonth(month) } }

    var result by remember(date) { mutableStateOf<DiaryResult?>(null) }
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
    fun openThing(i: DiaryItem) {
        if (imageApi != null && DiaryLabel.isImage(i) && i.url != null) galleryAt = GalleryLogic.indexOfItem(shown, i)
        else if (i.kind == "note" && i.note != null) open(i.note)
        else vm.openDiaryItem(i)
    }
    fun tap(i: DiaryItem, mark: Boolean) = when (DiaryLogic.tap(i, mark)) {
        // One that cannot be opened there (unreadable, or its node is not paired) shows its note.
        DiaryLogic.Tap.SAVED -> {
            val saved = notes.firstOrNull { it.id == i.note }?.text?.let(SavedLogic::parseBody)
            if (saved == null || !vm.openSaved(saved)) open(i.note) else Unit
        }
        DiaryLogic.Tap.CHAT -> vm.openDiaryChat(i)
        DiaryLogic.Tap.THING -> openThing(i)
    }
    val phone = Resources.getSystem().configuration.locales[0]
    DiaryContent(
        date = date, today = today, zone = ZoneId.systemDefault(), month = month,
        firstDay = MonthLogic.firstDay(LocalConfiguration.current.locales[0], phone?.country.orEmpty()), wrote = wrote, happened = happened,
        note = notes.firstOrNull { it.id == id }?.text, api = imageApi, searching = searching, query = query,
        result = r, rows = found, narrowedEmpty = narrowed.isEmpty(), chats = if (offered) chats else emptyList(),
        notesChip = offered && DiaryLogic.offersNotes(rows, onlyKey), onlyKey = onlyKey, listState = listState, askFocus = askFocus,
        thumb = { timelineThumb(it, imageApi) },
        actions = DiaryActions(
            day = { onDay(it.toString()) },
            month = { onMonth(it.toString()) },
            today = { onDay(null) },
            edit = { open(id) },
            check = { line -> vm.notes.edit(id) { MarkdownParse.toggleCheck(it.orEmpty(), line) } },
            openSearch = { askFocus = true; searching = true; listState.requestScrollToItem(0) },
            closeSearch = { closeSearch() },
            query = { query = it },
            chip = { key, label -> onlyKey = if (key == onlyKey) null else key; if (label != null) onlyLabel = label },
            focused = { askFocus = false },
            row = { tap(it, mark = false) },
            mark = { tap(it, mark = true) }
        )
    )
}

internal class DiaryActions(
    val day: (LocalDate) -> Unit, val month: (YearMonth) -> Unit, val today: () -> Unit, val edit: () -> Unit, val check: (Int) -> Unit,
    val openSearch: () -> Unit, val closeSearch: () -> Unit, val query: (String) -> Unit, val chip: (String, String?) -> Unit,
    val focused: () -> Unit, val row: (DiaryItem) -> Unit, val mark: (DiaryItem) -> Unit
)

/** Calendar, note and timeline, one list; a search has it all for the timeline. */
@Composable
internal fun DiaryContent(
    date: LocalDate, today: LocalDate, zone: ZoneId, month: YearMonth, firstDay: DayOfWeek, wrote: Set<LocalDate>, happened: Set<LocalDate>,
    note: String?, api: NodeApi?, searching: Boolean, query: String,
    result: DiaryResult?, rows: List<Pair<DiaryItem, String>>, narrowedEmpty: Boolean, chats: List<DiaryChat>, notesChip: Boolean, onlyKey: String?,
    listState: LazyListState, askFocus: Boolean, thumb: @Composable (DiaryItem) -> Bitmap?,
    actions: DiaryActions
) {
    val locale = LocalConfiguration.current.locales[0]
    val lines = result?.items
    val said = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
        if (!searching) {
            item(key = "calendar") { CalendarCard(month, today, date, firstDay, wrote, happened, actions.day, actions.month) }
            item(key = "day") {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    GroupTitle(ListTimes.dayTitle(date, today, locale), Modifier.weight(1f), top = 6.dp)
                    if (date != today || month != YearMonth.from(today)) TextButton(onClick = actions.today) { Text(stringResource(R.string.group_today)) }
                }
            }
            item(key = "note") { DayNote(date, note, api, actions.edit, actions.check) }
        }
        item(key = "timeline") {
            if (searching) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { if (askFocus) { actions.focused(); focus.requestFocus() } }
                SearchPill(
                    query, actions.query, stringResource(R.string.diary_search), stringResource(R.string.close),
                    Modifier, Modifier.focusRequester(focus), onClose = actions.closeSearch
                )
            } else Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                GroupTitle(stringResource(R.string.diary_timeline), Modifier.weight(1f), top = 6.dp)
                IconButton(onClick = actions.openSearch) {
                    Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.diary_search), tint = mutedInk())
                }
            }
        }
        when {
            result == null -> item(key = "loading") { Text(stringResource(R.string.loading), color = mutedInk(), modifier = said) }
            lines == null -> item(key = "offline") { Text(stringResource(R.string.diary_offline_none), style = MaterialTheme.typography.bodySmall, color = mutedInk(), modifier = said) }
            else -> {
                item(key = "state") {
                    Column {
                        if (!result.fresh) Text(stringResource(R.string.diary_offline_stale), style = MaterialTheme.typography.bodySmall, color = mutedInk(), modifier = Modifier.padding(horizontal = 8.dp))
                        if (lines.isEmpty()) Text(stringResource(R.string.diary_nothing), color = mutedInk(), modifier = said)
                        if (chats.isNotEmpty() || notesChip) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (notesChip) item(key = DiaryLogic.NOTES) {
                                FilterPill(stringResource(R.string.tab_notes), onlyKey == DiaryLogic.NOTES, { actions.chip(DiaryLogic.NOTES, null) }, AppIcons.Note)
                            }
                            items(chats, key = { it.key }) { c -> FilterPill(c.label, c.key == onlyKey, { actions.chip(c.key, c.label) }) }
                        }
                        if (lines.isNotEmpty() && narrowedEmpty) Text(stringResource(if (onlyKey == DiaryLogic.NOTES) R.string.diary_nothing_notes else R.string.diary_nothing_chat), color = mutedInk(), modifier = said)
                        if (!narrowedEmpty && rows.isEmpty()) Text(stringResource(R.string.diary_nothing_match), color = mutedInk(), modifier = said)
                    }
                }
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

/** A month: a dot in the accent for a day written on, a muted one for a day something happened. */
@Composable
private fun CalendarCard(
    month: YearMonth, today: LocalDate, chosen: LocalDate, firstDay: DayOfWeek, wrote: Set<LocalDate>, happened: Set<LocalDate>,
    onDay: (LocalDate) -> Unit, onMonth: (YearMonth) -> Unit
) {
    val locale = LocalConfiguration.current.locales[0]
    SettingsCard {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onMonth(month.minusMonths(1)) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.cal_prev_month))
                }
                Text(
                    ListTimes.calendarTitle(month, locale), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).semantics { heading() }
                )
                IconButton(onClick = { onMonth(month.plusMonths(1)) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.cal_next_month))
                }
            }
            Row(Modifier.clearAndSetSemantics {}) {
                MonthLogic.weekdays(firstDay).forEach {
                    Text(
                        it.getDisplayName(TextStyle.NARROW_STANDALONE, locale).uppercase(locale), style = MaterialTheme.typography.labelSmall,
                        color = mutedInk(), textAlign = TextAlign.Center, modifier = Modifier.weight(1f)
                    )
                }
            }
            MonthLogic.weeks(month, firstDay).forEach { week ->
                Row {
                    week.forEach { d ->
                        if (d == null) Spacer(Modifier.weight(1f))
                        else DayCell(d, today, d == chosen, d in wrote, d in happened, { onDay(d) }, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(d: LocalDate, today: LocalDate, chosen: Boolean, wrote: Boolean, happened: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val s = MaterialTheme.colorScheme
    val (fill, ink) = accentFill()
    val shape = RoundedCornerShape(12.dp)
    val said = listOfNotNull(
        ListTimes.dayTitle(d, today, LocalConfiguration.current.locales[0]),
        stringResource(R.string.cal_today).takeIf { d == today },
        stringResource(R.string.cal_wrote).takeIf { wrote },
        stringResource(R.string.cal_happened).takeIf { happened }
    ).joinToString(", ")
    var box = modifier.padding(horizontal = 1.dp).heightIn(min = 44.dp).clip(shape)
    if (chosen) box = box.background(fill) else if (d == today) box = box.border(1.5.dp, s.primary, shape)
    Box(box.selectable(chosen, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(vertical = 3.dp).clearAndSetSemantics { contentDescription = said }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "${d.dayOfMonth}", style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                color = if (chosen) ink else if (d > today) mutedInk().copy(alpha = 0.55f) else s.onSurface
            )
            Row(Modifier.height(6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                if (wrote) Dot(if (chosen) ink else s.primary, 5)
                if (happened) Dot(if (chosen) ink.copy(alpha = 0.6f) else mutedInk().copy(alpha = 0.6f), 5)
            }
        }
    }
}

/** The day's note as it reads, and the way into the editor. */
@Composable
private fun DayNote(date: LocalDate, note: String?, api: NodeApi?, edit: () -> Unit, check: (Int) -> Unit) {
    val written = note != null && DiaryLogic.written(date, note)
    var galleryAt by remember(date) { mutableStateOf<Int?>(null) }
    SettingsCard {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = if (written) 12.dp else 4.dp, bottom = 4.dp)) {
            if (written) {
                val blocks = MarkdownParse.blocks(DiaryLogic.body(date, note.orEmpty()))
                if (api != null) galleryAt?.let { ImageGallery(GalleryLogic.fromBlocks(blocks), it, api) { galleryAt = null } }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MarkdownBlocks(blocks, check) { b -> NoteImage(b.alt, b.url, api) { galleryAt = blocks.filterIsInstance<Block.Image>().indexOfFirst { it === b } } }
                }
            }
            Text(
                stringResource(if (written) R.string.note_edit else R.string.write_note), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = edit).heightIn(min = 48.dp).wrapContentHeight()
            )
        }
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

// The row goes to the message; so does its icon, but a picture and a link's icon open the thing itself.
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
