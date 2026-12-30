package app.egpt.android.doc

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.egpt.android.R
import app.egpt.android.ui.EditorState
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the document screen shows, the text itself apart (it is in the [EditorState]). */
data class DocUi(
    val name: String = "",
    val kind: DocKind = DocKind.Plain,
    val loading: Boolean = true,
    /** Why there is nothing to show. */
    val failure: Int? = null,
    val cut: Boolean = false,
    val editing: Boolean = false,
    /** HTML as its text, not as a page. */
    val source: Boolean = false,
    val writable: Boolean = false,
    val saving: Boolean = false,
    val askLeave: Boolean = false,
    val askUtf8: Boolean = false,
    /** A message to acknowledge. */
    val message: Int? = null,
    val done: Boolean = false
)

/** One open document; it lives through rotation, and [saveState] carries it through a process death. */
class DocViewModel(app: Application) : AndroidViewModel(app) {
    var ui by mutableStateOf(DocUi())
        private set
    var editor by mutableStateOf(EditorState(lists = false))
        private set
    private var saved by mutableStateOf("")
    val dirty: Boolean get() = !ui.loading && editor.text != saved

    private var uri: Uri = Uri.EMPTY
    private var format = TextFormat()
    private var closeAfterSave = false
    /** The document is now the copy the picker made. */
    private var copied = false
    private var copyTo: Uri? = null
    private var loading: Job? = null
    /** The saved state not yet applied, and the one last written (its draft file is replaced by the next). */
    private var pending: Bundle? = null
    private var written: Bundle? = null
    private val drafts = Drafts(File(app.filesDir, "doc-drafts"))
    private val resolver get() = getApplication<Application>().contentResolver

    fun start(intent: Intent, state: Bundle?) {
        if (loading != null) return
        pending = state
        written = state
        uri = state?.getString("uri")?.let(Uri::parse) ?: intent.data ?: Uri.EMPTY
        closeAfterSave = state?.getBoolean("close") == true
        val flags = if (state?.getBoolean("copy") == true) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else intent.flags
        load(state?.getBoolean("copy") == true, flags, state?.getBoolean("editing") ?: (intent.action == Intent.ACTION_EDIT))
    }

    /** The same document opened again: read it again unless there are changes to keep. */
    fun again(intent: Intent) {
        if (!ui.loading && !dirty && !ui.saving && intent.data == uri) load(false, intent.flags, ui.editing)
    }

    private fun load(isCopy: Boolean, flags: Int, edit: Boolean) {
        val app = getApplication<Application>()
        val target = uri
        copied = isCopy
        ui = DocUi(source = pending?.getBoolean("source") == true)
        loading = viewModelScope.launch {
            drafts.sweep(System.currentTimeMillis())
            var failure: Int? = null
            var decoded: Decoded? = null
            var cut = false
            var name = ""
            var mime: String? = null
            var writable = false
            if (!DocIo.allowed(app, target)) failure = R.string.doc_cant_open
            else withContext(Dispatchers.IO) {
                try {
                    name = DocIo.name(resolver, target).orEmpty()
                    mime = try { resolver.getType(target) } catch (_: Exception) { null }
                    writable = DocIo.writable(app, target, flags)
                    val r = DocIo.read(resolver, target, DocLogic.VIEW_BYTES)
                    cut = r.cut
                    decoded = DocLogic.decode(r.bytes, r.cut)
                    if (decoded == null) failure = R.string.doc_not_text
                } catch (_: Exception) {
                    failure = R.string.doc_cant_open
                }
            }
            val state = pending
            val draft = state?.let(drafts::get)
            if (name.isBlank()) name = state?.getString("name") ?: app.getString(R.string.doc_document)
            val kind = DocLogic.kind(mime, name)
            format = decoded?.format ?: state?.let(::formatOf) ?: TextFormat()
            val disk = decoded?.text.orEmpty()
            val st = EditorState(draft ?: disk, lists = kind == DocKind.Markdown)
            val at = if (draft != null) TextRange(state.getInt("from"), state.getInt("to")) else TextRange(0)
            st.onChange(st.value.copy(selection = TextRange(at.start.coerceIn(0, st.text.length), at.end.coerceIn(0, st.text.length))))
            saved = disk
            editor = st
            // Unsaved text is never dropped because the file can no longer be read.
            val lost = failure != null && draft != null
            ui = ui.copy(
                name = name, kind = kind, loading = false, failure = if (lost) null else failure, cut = cut,
                writable = writable && !lost, message = if (lost) R.string.doc_gone else null
            )
            ui = ui.copy(editing = edit && canEdit)
            pending = null
        }
    }

    val canEdit: Boolean get() = !ui.loading && ui.failure == null && !ui.cut && editor.text.length <= DocLogic.EDIT_CHARS

    fun edit() { if (canEdit) ui = ui.copy(editing = true) }
    fun view() { ui = ui.copy(editing = false) }
    fun source(on: Boolean) { ui = ui.copy(source = on) }
    fun dismiss() { ui = ui.copy(askLeave = false, askUtf8 = false, message = null); closeAfterSave = false }
    fun say(message: Int) { ui = ui.copy(message = message, askLeave = false) }

    fun leave() {
        if (ui.saving) return
        ui = if (dirty) ui.copy(askLeave = true) else ui.copy(done = true)
    }

    fun discard() {
        saved = editor.text
        ui = ui.copy(askLeave = false, done = true)
    }

    /** Before a save that leaves the screen. */
    fun thenClose() {
        closeAfterSave = true
        ui = ui.copy(askLeave = false)
    }

    fun save() = write(null)

    /** The picker's answer; null when it was cancelled. */
    fun saveCopy(target: Uri?) {
        if (target == null) closeAfterSave = false else write(target)
    }

    /** The encoding could not hold the text and UTF-8 was agreed to. */
    fun saveAsUtf8() {
        format = TextFormat(Enc.Utf8, false, format.eol)
        ui = ui.copy(askUtf8 = false)
        write(copyTo)
    }

    private fun write(target: Uri?) {
        viewModelScope.launch {
            loading?.join()
            if (ui.saving || ui.failure != null || ui.cut) return@launch
            val text = editor.text
            val bytes = DocLogic.encode(text, format)
            copyTo = target
            if (bytes == null) {
                ui = ui.copy(askUtf8 = true, message = null)
                return@launch
            }
            ui = ui.copy(saving = true, message = null)
            val to = target ?: uri
            var name: String? = null
            val result = withContext(NonCancellable + Dispatchers.IO) {
                DocIo.write(UriFile(resolver, to), bytes, fresh = target != null).also {
                    if (it == Written.Ok && target != null) name = DocIo.name(resolver, target)
                }
            }
            if (result == Written.Ok) {
                saved = text
                if (target != null) { uri = target; copied = true }
                ui = ui.copy(saving = false, name = name ?: ui.name, writable = ui.writable || target != null, done = closeAfterSave && !dirty)
            } else {
                ui = ui.copy(
                    saving = false, writable = ui.writable && !(target == null && result == Written.Denied),
                    message = if (result == Written.Damaged) R.string.doc_save_damaged else R.string.doc_save_failed
                )
            }
            closeAfterSave = false
        }
    }

    private fun formatOf(state: Bundle) = TextFormat(
        Enc.values()[state.getInt("enc")], state.getBoolean("bom"), Eol.values()[state.getInt("eol")]
    )

    fun saveState(out: Bundle) {
        // Not read yet: what was to be restored is carried on as it is.
        pending?.let { out.putAll(it); return }
        written?.let(drafts::delete)
        out.putString("uri", uri.toString())
        out.putString("name", ui.name)
        out.putBoolean("editing", ui.editing)
        out.putBoolean("source", ui.source)
        out.putBoolean("copy", copied)
        out.putBoolean("close", closeAfterSave)
        if (dirty) {
            drafts.put(out, editor.text)
            out.putInt("from", editor.value.selection.start)
            out.putInt("to", editor.value.selection.end)
            out.putInt("enc", format.enc.ordinal)
            out.putBoolean("bom", format.bom)
            out.putInt("eol", format.eol.ordinal)
        }
        written = out
    }

    /** The activity is closing for good. */
    fun closed() {
        written?.let(drafts::delete)
    }
}
