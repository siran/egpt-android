package app.egpt.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.links.LinkDisplay
import app.egpt.android.links.LinksLog
import java.text.DateFormat
import java.util.Date

/** Every link shared into eGPT, newest first, read from the daily links notes (so other devices' links show too). */
@Composable
fun LinksScreen(vm: AppViewModel) {
    val notes by vm.notes.notes.collectAsState()
    val entries = remember(notes) {
        LinksLog.allEntries(notes.filter { LinksLog.isLinksNote(it.id) }.map { it.id to it.text })
    }
    var query by remember { mutableStateOf("") }
    val shown = remember(entries, query) { entries.filter { LinkDisplay.matches(it, query) } }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    Header("Links")
    if (entries.isEmpty()) Text("No links yet. Share a link to eGPT from any app.", modifier = Modifier.padding(16.dp))
    if (entries.isNotEmpty()) OutlinedTextField(
        value = query, onValueChange = { query = it }, singleLine = true, label = { Text("Search") },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
    )
    LazyColumn(Modifier.fillMaxSize()) {
        items(shown, key = { "${it.ts}|${it.url}" }) { e ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                if (e.title != null) {
                    Text(e.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, maxLines = 2)
                    Text(e.url, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                } else {
                    Text(e.url, style = MaterialTheme.typography.bodyMedium, maxLines = 3)
                }
                Text(
                    fmt.format(Date(e.ts)) + (e.source?.let { " \u00b7 $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall
                )
                LinkDisplay.sentText(e)?.let { Text("Sent to: $it", style = MaterialTheme.typography.bodySmall) }
                LinkDisplay.gotText(e)?.let { Text("Got from: $it", style = MaterialTheme.typography.bodySmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { vm.openUrl(e.url) }) { Text("Open") }
                    TextButton(onClick = { vm.copyText(e.url) }) { Text("Copy") }
                    TextButton(onClick = { vm.shareText(e.url) }) { Text("Share") }
                }
            }
            HorizontalDivider()
        }
    }
}
