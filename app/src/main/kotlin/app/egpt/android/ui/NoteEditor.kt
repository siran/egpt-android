package app.egpt.android.ui

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Icon
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import app.egpt.android.AppViewModel
import app.egpt.android.R
import app.egpt.android.data.NotesSync
import app.egpt.android.media.PhotoOriginal
import app.egpt.android.net.NodeApi
import app.egpt.android.notes.Ed
import app.egpt.android.notes.EditHistory
import app.egpt.android.notes.EditorLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** The editor's text, selection and undo history; the editing rules themselves are in [EditorLogic] and [EditHistory]. */
class EditorState(initial: String = "", private val lists: Boolean = true) {
    var value by mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
        private set
    private val history = EditHistory()
    private var rev by mutableIntStateOf(0)

    val text: String get() = value.text
    val canUndo: Boolean get() = rev >= 0 && history.canUndo
    val canRedo: Boolean get() = rev >= 0 && history.canRedo

    private fun ed(v: TextFieldValue) = Ed(v.text, v.selection.start, v.selection.end)
    private fun toValue(e: Ed) = TextFieldValue(e.text, TextRange(e.start.coerceIn(0, e.text.length), e.end.coerceIn(0, e.text.length)))

    /** What the text field reports. */
    fun onChange(new: TextFieldValue) {
        val old = ed(value)
        val n = ed(new)
        val cont = if (lists) EditorLogic.continueList(old, n) else n
        if (cont != n) {
            history.record(old, cont, System.currentTimeMillis(), atomic = true)
            value = toValue(cont)
        } else {
            history.record(old, n, System.currentTimeMillis())
            value = new
        }
        rev++
    }

    /** A toolbar action. */
    fun apply(f: (Ed) -> Ed) {
        val old = ed(value)
        val n = f(old)
        if (n == old) return
        history.record(old, n, System.currentTimeMillis(), atomic = true)
        value = toValue(n)
        rev++
    }

    /** A new text as one undoable step (the preview ticked a box, a sync brought the node's link). */
    fun replaceText(s: String) {
        if (s == text) return
        apply { EditorLogic.carry(it, s) }
    }

    /** A new text with no history, as when the note is loaded or cleared. */
    fun reset(s: String) {
        history.clear()
        value = TextFieldValue(s, TextRange(s.length))
        rev++
    }

    fun undo() {
        history.undo(ed(value))?.let { value = toValue(it); rev++ }
    }

    fun redo() {
        history.redo(ed(value))?.let { value = toValue(it); rev++ }
    }
}

@Composable
private fun ToolButton(icon: ImageVector, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) { Icon(icon, contentDescription = description, modifier = Modifier.size(20.dp)) }
}

@Composable
private fun ToolButton(label: String, description: String, enabled: Boolean = true, bold: Boolean = false, italic: Boolean = false, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) {
        Text(
            label, fontWeight = if (bold) FontWeight.Bold else null, fontStyle = if (italic) FontStyle.Italic else null,
            modifier = Modifier.semantics { contentDescription = description }
        )
    }
}

/** Undo, redo and the markdown buttons; [onImage] null leaves the image button out, [markdown] false all but undo and redo. */
@Composable
fun EditorToolbar(st: EditorState, onImage: (() -> Unit)?, imageBusy: Boolean = false, modifier: Modifier = Modifier, markdown: Boolean = true) {
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        ToolButton("\u21B6", stringResource(R.string.editor_undo), st.canUndo) { st.undo() }
        ToolButton("\u21B7", stringResource(R.string.editor_redo), st.canRedo) { st.redo() }
        if (!markdown) return@Row
        ToolButton("B", stringResource(R.string.editor_bold), bold = true) { st.apply { EditorLogic.wrap(it, "**") } }
        ToolButton("I", stringResource(R.string.editor_italic), italic = true) { st.apply { EditorLogic.wrap(it, "*") } }
        ToolButton("H", stringResource(R.string.editor_heading), bold = true) { st.apply { EditorLogic.heading(it) } }
        ToolButton("\u2022", stringResource(R.string.editor_bullet)) { st.apply { EditorLogic.list(it, EditorLogic.Kind.Bullet) } }
        ToolButton("1.", stringResource(R.string.editor_numbered)) { st.apply { EditorLogic.list(it, EditorLogic.Kind.Numbered) } }
        ToolButton("\u2610", stringResource(R.string.editor_checkbox)) { st.apply { EditorLogic.list(it, EditorLogic.Kind.Check) } }
        ToolButton(AppIcons.Link, stringResource(R.string.editor_link)) { st.apply { EditorLogic.link(it) } }
        ToolButton("<>", stringResource(R.string.editor_code)) { st.apply { EditorLogic.wrap(it, "`") } }
        if (onImage != null) ToolButton(AppIcons.Image, stringResource(R.string.editor_image), enabled = !imageBusy) { onImage() }
    }
}

/** The image picker for a note; [launch] opens it and [busy] is true while the picture goes up. */
class ImageInsert(val launch: () -> Unit, val busy: Boolean)

/**
 * Picking an image saves the note ([ensureSaved] gives its id), syncs it so the home node has it, attaches the picture as a note
 * file and syncs again. The node adds the image link to the end of the note itself, so nothing is inserted here: the node's
 * text replaces the editor's when the sync brings it.
 */
@Composable
fun rememberImageInsert(vm: AppViewModel, st: EditorState, ensureSaved: () -> String?): ImageInsert {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val id = if (uri != null) ensureSaved() else null
        if (uri != null && id != null) {
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { uploadNoteImage(ctx, id, uri) }
                    vm.notes.get(id)?.text?.let { st.replaceText(it) }
                } catch (e: Exception) {
                    vm.info.value = Lang.str(ctx, R.string.editor_image_failed, e.message ?: e.javaClass.simpleName)
                } finally {
                    busy = false
                }
            }
        }
    }
    return ImageInsert({ pick.launch("image/*") }, busy)
}

private suspend fun uploadNoteImage(ctx: Context, noteId: String, uri: Uri) {
    val node = NotesSync.syncNodes(ctx).firstOrNull() ?: throw IOException(Lang.str(ctx, R.string.pair_to_send_notes))
    if (!NotesSync.syncAll(ctx)) throw IOException(Lang.str(ctx, R.string.editor_image_offline))
    val mime = ctx.contentResolver.getType(uri) ?: "image/jpeg"
    var name = ""
    var size = -1L
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            c.getString(0)?.let { name = it }
            if (!c.isNull(1)) size = c.getLong(1)
        }
    }
    val column = size
    if (name.isBlank()) name = "image-${System.currentTimeMillis()}.${mime.substringAfter('/', "jpg")}"
    // The original (with its location) may differ in length from the redacted copy: its size is counted from that very stream.
    var src = PhotoOriginal.resolve(ctx, uri)
    if (src != uri) {
        size = try {
            ctx.contentResolver.openInputStream(src)?.use { s ->
                var n = 0L
                val b = ByteArray(65536)
                while (true) { val r = s.read(b); if (r < 0) break; n += r }
                n
            } ?: -1L
        } catch (e: Exception) { -1L }
        if (size < 0) { src = uri; size = column }
    }
    val sent = src
    NodeApi(node.url, node.token).noteFile(noteId, name, mime, size) {
        ctx.contentResolver.openInputStream(sent) ?: throw IOException("cannot read the picture")
    }
    NotesSync.syncAll(ctx)
}
