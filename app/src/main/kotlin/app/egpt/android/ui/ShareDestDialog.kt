package app.egpt.android.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.R
import app.egpt.android.ShareDraft
import app.egpt.android.Shared
import app.egpt.android.share.GroupDest
import app.egpt.android.share.ShareDest
import app.egpt.android.share.ShareDests
import app.egpt.android.share.ShareTo
import app.egpt.android.target.Recipient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Where a share goes. Step 1: recent destinations, Links, Notes, any group of the paired nodes, a being's own chat.
 * Step 2, for a group with several beings: which one is addressed, or none. Then, for any chat, [NoteStep].
 */
@Composable
fun ShareDestDialog(
    vm: AppViewModel, s: Shared, links: Boolean, notes: Boolean,
    onLinks: () -> Unit, onNote: () -> Unit, onDismiss: () -> Unit
) {
    val groups by vm.shareGroups.collectAsState()
    val owns by vm.shareOwns.collectAsState()
    val recent by vm.shareRecents.collectAsState()
    val nodes by vm.nodes.collectAsState()
    val busy by vm.busy.collectAsState()
    val draft = vm.shareDraft
    LaunchedEffect(Unit) { vm.loadShareTargets() }

    fun pick(d: ShareDest) {
        when (d) {
            ShareDest.Links -> { vm.rememberShareDest(d.key); onLinks() }
            // Text opens as a new note; files go to the last step, to be saved in one.
            ShareDest.Notes -> { vm.rememberShareDest(d.key); if (s.uris.isEmpty()) onNote() else draft.to = ShareTo(d) }
            is ShareDest.Own -> draft.to = ShareTo(d)
            is ShareDest.Group -> if (ShareDests.needsBeing(d.g)) draft.group = d.g
                else draft.to = ShareTo(d, ShareDests.defaultBeing(d.g)?.handle)
        }
    }

    val to = draft.to
    if (to != null) {
        NoteStep(s, draft, to, onConfirm = {
            when (val d = to.dest) {
                is ShareDest.Own -> vm.sendShared(d.r, s)
                is ShareDest.Group -> vm.sendToGroup(d.g, to.handle, s)
                ShareDest.Notes -> vm.saveShareNote(s)
                ShareDest.Links -> Unit
            }
        })
        return
    }
    DestStep(
        draft, groups, owns, recent, links, notes, files = s.uris.isNotEmpty(), busy = busy, nodeCount = nodes.size,
        nodeName = { id -> id?.let { vm.node(it)?.nodeName }.orEmpty() }, onPick = ::pick, onDismiss = onDismiss
    )
}

/** Step 1, the destinations, and step 2, the being. [files]: the share has files, so the Notes are a place to save them. */
@Composable
internal fun DestStep(
    draft: ShareDraft, groups: List<GroupDest>, owns: List<Recipient>, recent: List<String>, links: Boolean, notes: Boolean,
    files: Boolean, busy: Boolean, nodeCount: Int, nodeName: (String?) -> String, onPick: (ShareDest) -> Unit, onDismiss: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }

    @Composable fun DestRow(d: ShareDest) {
        val (title, sub) = when (d) {
            ShareDest.Links -> stringResource(R.string.share_links) to ""
            ShareDest.Notes -> stringResource(if (files) R.string.share_save_note else R.string.share_notes) to ""
            is ShareDest.Own -> d.r.label to nodeOf(nodeCount, nodeName(d.r.nodeId))
            is ShareDest.Group -> d.g.title to listOf(
                d.g.surface, if (nodeCount > 1) d.g.nodeName else "", d.g.beings.joinToString(" · ") { "${it.emoji} ${it.handle}".trim() }
            ).filter { it.isNotBlank() }.joinToString(" · ")
        }
        TextButton(onClick = { onPick(d) }) {
            Column(Modifier.fillMaxWidth()) {
                Text(title)
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.labelSmall)
            }
        }
    }

    val g = draft.group
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (g != null) stringResource(R.string.share_which_being, g.title)
                else stringResource(if (files && notes) R.string.share_send_or_save else R.string.share_to)
            )
        },
        text = {
            if (g != null) {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(g.beings, key = { it.handle }) { b ->
                        TextButton(onClick = { draft.to = ShareTo(ShareDest.Group(g), b.handle) }) {
                            val mark = if (b == ShareDests.defaultBeing(g)) " " + stringResource(R.string.share_default_mark) else ""
                            Text("${b.emoji} ${b.handle}".trim() + mark)
                        }
                    }
                    item { TextButton(onClick = { draft.to = ShareTo(ShareDest.Group(g)) }) { Text(stringResource(R.string.share_nobody)) } }
                }
            } else {
                Column {
                    OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text(stringResource(R.string.share_search)) }, modifier = Modifier.fillMaxWidth())
                    val shownGroups = ShareDests.groups(groups, query)
                    val shownOwns = ShareDests.owns(owns, query)
                    val recents = if (query.isBlank()) ShareDests.recents(recent, groups, owns, links, notes) else emptyList()
                    LazyColumn(Modifier.heightIn(max = 400.dp)) {
                        if (recents.isNotEmpty()) {
                            item { Text(stringResource(R.string.share_recent), style = MaterialTheme.typography.labelMedium) }
                            items(recents, key = { "r" + it.key }) { DestRow(it) }
                        }
                        if (query.isBlank()) {
                            if (links) item { DestRow(ShareDest.Links) }
                            if (notes) item { DestRow(ShareDest.Notes) }
                        }
                        if (shownOwns.isNotEmpty()) {
                            item { Text(stringResource(R.string.beings), style = MaterialTheme.typography.labelMedium) }
                            items(shownOwns, key = { "o" + ShareDests.ownKey(it) }) { DestRow(ShareDest.Own(it)) }
                        }
                        if (shownGroups.isNotEmpty()) {
                            item { Text(stringResource(R.string.share_groups), style = MaterialTheme.typography.labelMedium) }
                            items(shownGroups, key = { "g" + ShareDests.groupKey(it) }) { DestRow(ShareDest.Group(it)) }
                        }
                        if (shownGroups.isEmpty() && shownOwns.isEmpty()) {
                            item { Text(stringResource(if (busy) R.string.loading else R.string.share_none)) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        dismissButton = { if (g != null) TextButton(onClick = { draft.group = null }) { Text(stringResource(R.string.back)) } }
    )
}

/**
 * The last step: what is shared, a note to go with it, then Send, or Save for the Notes. The field is not focused, so the
 * keyboard does not hide the preview.
 */
@Composable
internal fun NoteStep(
    s: Shared, draft: ShareDraft, to: ShareTo, onConfirm: () -> Unit,
    preview: @Composable (Uri, Dp) -> Unit = { uri, size -> SharedFile(uri, size) }
) {
    val save = to.dest == ShareDest.Notes
    val name = when (val d = to.dest) {
        is ShareDest.Own -> d.r.label
        is ShareDest.Group -> listOfNotNull(to.handle, d.g.title).joinToString(" · ")
        ShareDest.Links, ShareDest.Notes -> ""
    }
    AlertDialog(
        onDismissRequest = { draft.to = null },
        title = { Text(if (save) stringResource(R.string.share_save_note) else stringResource(R.string.share_send_to_x, name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (s.uris.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(s.uris) { preview(it, if (s.uris.size == 1) 180.dp else 96.dp) }
                }
                s.text?.takeIf { it.isNotBlank() }?.let { Text(it, maxLines = 4, overflow = TextOverflow.Ellipsis) }
                OutlinedTextField(
                    value = draft.note, onValueChange = { draft.note = it },
                    placeholder = { Text(stringResource(R.string.share_note_hint)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
                draft.failed?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium) }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, enabled = !draft.saving) { Text(stringResource(if (save) R.string.save else R.string.send)) } },
        dismissButton = { TextButton(onClick = { draft.to = null }) { Text(stringResource(R.string.back)) } }
    )
}

/** A shared picture as a thumbnail; any other file by its name. */
@Composable
private fun SharedFile(uri: Uri, size: Dp) {
    val ctx = LocalContext.current
    val file by produceState<Pair<String, Bitmap?>?>(null, uri) {
        value = withContext(Dispatchers.IO) { fileName(ctx, uri) to thumbnail(ctx, uri) }
    }
    val (name, bmp) = file ?: return
    if (bmp != null) Image(bmp.asImageBitmap(), name, Modifier.size(size), contentScale = ContentScale.Fit)
    else Text(name, Modifier.widthIn(max = 220.dp), maxLines = 3, overflow = TextOverflow.Ellipsis)
}

private fun fileName(ctx: Context, uri: Uri): String = try {
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
} catch (_: Exception) { null } ?: uri.lastPathSegment.orEmpty()

private const val THUMB_PX = 600

/** Null when [uri] is no picture or cannot be read. From Android 9 the picture's own rotation is applied. */
private fun thumbnail(ctx: Context, uri: Uri): Bitmap? = try {
    val cr = ctx.contentResolver
    if (cr.getType(uri)?.startsWith("image/") != true) null
    else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(cr, uri)) { decoder, info, _ ->
            decoder.setTargetSampleSize(maxOf(1, maxOf(info.size.width, info.size.height) / THUMB_PX))
        }
    } else {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        val sample = BitmapFactory.Options().apply { inSampleSize = maxOf(1, maxOf(o.outWidth, o.outHeight) / THUMB_PX) }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, sample) }
    }
} catch (_: Exception) {
    null
}

private fun nodeOf(count: Int, name: String) = if (count > 1) name else ""
