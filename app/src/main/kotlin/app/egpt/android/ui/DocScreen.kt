package app.egpt.android.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.egpt.android.R
import app.egpt.android.doc.DocKind
import app.egpt.android.doc.DocLogic
import app.egpt.android.doc.DocUi
import app.egpt.android.notes.Block
import app.egpt.android.notes.MarkdownParse
import java.io.ByteArrayInputStream
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class DocActions(
    val back: () -> Unit, val edit: () -> Unit, val view: () -> Unit, val source: (Boolean) -> Unit, val save: () -> Unit,
    val copy: () -> Unit, val saveAndClose: () -> Unit, val discard: () -> Unit, val utf8: () -> Unit, val dismiss: () -> Unit
)

/** One document: its name, the notices of the limits that apply, and the viewer or the editor. */
@Composable
fun ColumnScope.DocContent(ui: DocUi, st: EditorState, dirty: Boolean, canEdit: Boolean, actions: DocActions) {
    val ready = !ui.loading && ui.failure == null
    val html = ui.kind == DocKind.Html && st.text.length <= DocLogic.HTML_CHARS
    Header(ui.name, onBack = actions.back) {
        if (ready) {
            if (ui.editing) IconButton(onClick = actions.view) { Icon(EyeIcon, contentDescription = stringResource(R.string.note_preview)) }
            else {
                if (html) TextButton(onClick = { actions.source(!ui.source) }) {
                    Text(stringResource(if (ui.source) R.string.doc_page else R.string.doc_text))
                }
                if (canEdit) IconButton(onClick = actions.edit) { Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.note_edit)) }
            }
            if (ui.editing || dirty) TextButton(onClick = actions.save, enabled = !ui.saving && (dirty || !ui.writable)) {
                Text(stringResource(if (ui.writable) R.string.save else R.string.doc_save_copy))
            }
        }
    }
    if (ui.loading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    else if (ui.failure != null) Text(stringResource(ui.failure), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
    else if (ui.editing) DocEditor(ui.kind, st)
    else DocViewer(ui, st.text, canEdit, html && !ui.source)
}

@Composable
private fun ColumnScope.DocEditor(kind: DocKind, st: EditorState) {
    val style = MaterialTheme.typography.bodyLarge
    Column(Modifier.fillMaxWidth().weight(1f).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            st.value, { st.onChange(it) }, modifier = Modifier.fillMaxWidth().weight(1f),
            textStyle = if (kind == DocKind.Code || kind == DocKind.Html) style.copy(fontFamily = FontFamily.Monospace) else style
        )
        EditorToolbar(st, onImage = null, markdown = kind == DocKind.Markdown)
    }
}

@Composable
private fun Notice(text: String) =
    Text(text, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = mutedInk())

private fun count(n: Int): String = NumberFormat.getIntegerInstance().format(n)

@Composable
private fun ColumnScope.DocViewer(ui: DocUi, text: String, canEdit: Boolean, page: Boolean) {
    var pageFailed by remember { mutableStateOf(false) }
    val asPage = page && !pageFailed
    val markdown = ui.kind == DocKind.Markdown && text.length <= DocLogic.MARKDOWN_CHARS
    if (ui.cut) Notice(stringResource(R.string.doc_cut, DocLogic.VIEW_BYTES / (1024 * 1024)))
    else if (!canEdit) Notice(stringResource(R.string.doc_too_big_to_edit, count(DocLogic.EDIT_CHARS)))
    if (ui.kind == DocKind.Markdown && !markdown) Notice(stringResource(R.string.doc_markdown_as_text, count(DocLogic.MARKDOWN_CHARS)))
    if (ui.kind == DocKind.Html && text.length > DocLogic.HTML_CHARS) Notice(stringResource(R.string.doc_html_as_text, count(DocLogic.HTML_CHARS)))
    if (!asPage && text.length > DocLogic.WHOLE_CHARS) Notice(stringResource(R.string.doc_blocks))
    val modifier = Modifier.fillMaxWidth().weight(1f)
    val context = LocalContext.current
    val links = remember(context) { object : UriHandler { override fun openUri(uri: String) = openOutside(context, Uri.parse(uri)) } }
    CompositionLocalProvider(LocalUriHandler provides links) {
        if (asPage) HtmlPage(text, modifier) { pageFailed = true }
        else if (markdown) MarkdownText(text, modifier)
        else PlainText(text, ui.kind == DocKind.Code || ui.kind == DocKind.Html, modifier)
    }
}

@Composable
private fun PlainText(text: String, mono: Boolean, modifier: Modifier) {
    val base = MaterialTheme.typography.bodyLarge
    val style = if (mono) MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace) else base
    if (text.length <= DocLogic.WHOLE_CHARS) SelectionContainer(modifier) {
        Text(text, Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), style = style)
    } else {
        val blocks = remember(text) { DocLogic.blocks(text) }
        LazyColumn(modifier.padding(horizontal = 16.dp)) {
            items(blocks.size) { SelectionContainer { Text(blocks[it], Modifier.fillMaxWidth(), style = style) } }
        }
    }
}

@Composable
private fun MarkdownText(text: String, modifier: Modifier) {
    val image: @Composable (Block.Image) -> Unit = { NoteImage(it.alt, it.url, null) {} }
    if (text.length <= DocLogic.WHOLE_CHARS) {
        val blocks = remember(text) { MarkdownParse.blocks(text) }
        SelectionContainer(modifier) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MarkdownBlocks(blocks, onToggle = null, image = image)
            }
        }
    } else {
        val blocks by produceState(emptyList<Block>(), text) { value = withContext(Dispatchers.Default) { MarkdownParse.blocks(text) } }
        LazyColumn(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(blocks) { block -> SelectionContainer { Column { MarkdownBlocks(listOf(block), onToggle = null, image = image) } } }
        }
    }
}

private fun openOutside(c: Context, uri: Uri) {
    if (!DocLogic.opensOutside(uri.toString())) return
    try {
        c.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {}
}

/** A page that can run nothing and fetch nothing: no script, network, files, content providers, bridge or cookies. */
internal fun sealPage(w: WebView) {
    w.settings.apply {
        javaScriptEnabled = false
        blockNetworkLoads = true
        blockNetworkImage = true
        allowFileAccess = false
        allowContentAccess = false
        domStorageEnabled = false
        setGeolocationEnabled(false)
        builtInZoomControls = true
        displayZoomControls = false
        useWideViewPort = true
        loadWithOverviewMode = true
    }
    CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)
}

@Composable
private fun HtmlPage(html: String, modifier: Modifier, failed: () -> Unit) {
    AndroidView(
        factory = { c ->
            WebView(c).apply {
                sealPage(this)
                settings.textZoom = (c.resources.configuration.fontScale * 100).toInt()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (request.url.scheme == "about") return false
                        // A tap only: a page that redirects itself opens nothing.
                        if (request.hasGesture()) openOutside(c, request.url)
                        return true
                    }

                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                        if (request.url.scheme == "data" || request.url.scheme == "about") null
                        else WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        failed()
                        return true
                    }
                }
            }
        },
        modifier = modifier,
        update = { if (it.tag != html) { it.tag = html; it.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null) } },
        onRelease = { it.destroy() }
    )
}

@Composable
fun DocDialogs(ui: DocUi, actions: DocActions) {
    if (ui.askLeave) AlertDialog(
        onDismissRequest = actions.dismiss,
        title = { Text(stringResource(R.string.doc_leave_title)) },
        confirmButton = {
            TextButton(onClick = actions.saveAndClose) { Text(stringResource(if (ui.writable) R.string.save else R.string.doc_save_copy)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = actions.dismiss) { Text(stringResource(R.string.cancel)) }
                TextButton(onClick = actions.discard) { Text(stringResource(R.string.doc_discard)) }
            }
        }
    )
    if (ui.askUtf8) AlertDialog(
        onDismissRequest = actions.dismiss,
        text = { Text(stringResource(R.string.doc_utf8)) },
        confirmButton = { TextButton(onClick = actions.utf8) { Text(stringResource(R.string.doc_utf8_save)) } },
        dismissButton = { TextButton(onClick = actions.dismiss) { Text(stringResource(R.string.cancel)) } }
    )
    ui.message?.let { message ->
        val failed = message == R.string.doc_save_failed || message == R.string.doc_save_damaged
        AlertDialog(
            onDismissRequest = actions.dismiss,
            text = { Text(stringResource(message)) },
            confirmButton = {
                if (failed) TextButton(onClick = { actions.dismiss(); actions.copy() }) { Text(stringResource(R.string.doc_save_copy)) }
                else TextButton(onClick = actions.dismiss) { Text(stringResource(R.string.close)) }
            },
            dismissButton = if (failed) { { TextButton(onClick = actions.dismiss) { Text(stringResource(R.string.close)) } } } else null
        )
    }
}
