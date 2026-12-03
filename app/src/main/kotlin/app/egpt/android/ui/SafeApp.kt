package app.egpt.android.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.egpt.android.data.CrashLog
import app.egpt.android.data.NotesStore
import app.egpt.android.data.PairingStore
import app.egpt.android.notify.Diag
import app.egpt.android.notify.EventsService

private fun copy(ctx: Context, label: String, text: String) {
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
}

/** Shown on the first launch after a crash: the trace, Copy, and Continue. */
@Composable
fun CrashScreen(trace: String, onContinue: () -> Unit) {
    val ctx = LocalContext.current
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("The app crashed last time", style = MaterialTheme.typography.titleLarge)
            Text("Copy the trace and send it along. Your notes and paired nodes are untouched.", style = MaterialTheme.typography.bodySmall)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text(trace, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { copy(ctx, "egpt crash", trace) }) { Text("Copy") }
                Button(onClick = onContinue) { Text("Continue") }
            }
        }
    }
}

/**
 * Safe mode after two startup crashes in a row: notes and the node list with diagnostics,
 * using plain stores only. No WebView, no network probes, no notification service.
 */
@Composable
fun SafeApp(crash: String?, dismissCrash: () -> Unit) {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(0) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text("Safe mode", style = MaterialTheme.typography.titleLarge)
                Text(
                    "The app crashed twice while starting. Nothing is probing the network and no web view is open.",
                    style = MaterialTheme.typography.bodySmall
                )
                Button(onClick = { CrashLog.resetSafeMode(ctx); (ctx as? Activity)?.recreate() }) { Text("Try full mode") }
            }
            Row(Modifier.fillMaxWidth()) {
                TextButton(onClick = { tab = 0 }, modifier = Modifier.weight(1f)) { Text(if (tab == 0) "[Notes]" else "Notes") }
                TextButton(onClick = { tab = 1 }, modifier = Modifier.weight(1f)) { Text(if (tab == 1) "[Node]" else "Node") }
            }
            HorizontalDivider()
            if (tab == 0) SafeNotes() else SafeNode(crash, dismissCrash)
        }
    }
}

@Composable
private fun SafeNotes() {
    val ctx = LocalContext.current
    val store = remember { NotesStore.get(ctx) }
    val notes by store.notes.collectAsState()
    var editing by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    if (editing != null) {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    if (text.isNotBlank()) store.save(editing!!.ifBlank { null }, text)
                    editing = null
                }) { Text("Save") }
                OutlinedButton(onClick = { editing?.takeIf { it.isNotBlank() }?.let { store.delete(it) }; editing = null }) { Text("Delete") }
                TextButton(onClick = { editing = null }) { Text("Back") }
            }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Button(onClick = { text = ""; editing = "" }, modifier = Modifier.padding(12.dp)) { Text("New note") }
        LazyColumn(Modifier.fillMaxSize()) {
            items(notes, key = { it.id }) { n ->
                Column(Modifier.fillMaxWidth().clickable { text = n.text; editing = n.id }.padding(16.dp)) {
                    Text(n.title, maxLines = 1)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun SafeNode(crash: String?, dismissCrash: () -> Unit) {
    val ctx = LocalContext.current
    val nodes = remember { try { PairingStore(ctx).all() } catch (e: Throwable) { emptyList() } }
    val report = remember {
        try {
            val i = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            Diag.report(ctx, EventsService.running, i.versionName.orEmpty(), androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(i))
        } catch (e: Throwable) {
            "Diagnostics unavailable: ${e.javaClass.simpleName}: ${e.message}"
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Paired nodes", style = MaterialTheme.typography.titleSmall)
        if (nodes.isEmpty()) Text("None.")
        nodes.forEach { Text("${it.nodeName.ifBlank { "node" }}${if (it.home) " (home)" else ""}  ${it.url}", style = MaterialTheme.typography.bodySmall) }
        if (crash != null) {
            Text("Last crash", style = MaterialTheme.typography.titleSmall)
            Text(crash, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { copy(ctx, "egpt crash", crash) }) { Text("Copy trace") }
                TextButton(onClick = dismissCrash) { Text("Dismiss") }
            }
        }
        Text("Diagnostics", style = MaterialTheme.typography.titleSmall)
        Text(report, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { copy(ctx, "egpt diagnostics", report) }) { Text("Copy diagnostics") }
    }
}
