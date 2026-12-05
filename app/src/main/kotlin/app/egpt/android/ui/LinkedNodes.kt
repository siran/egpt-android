package app.egpt.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.net.PeerRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun lastSync(raw: String): String {
    if (raw.isBlank()) return "never"
    val n = raw.toLongOrNull() ?: return raw
    val ms = if (n < 100_000_000_000L) n * 1000 else n
    return SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(ms))
}

/** Which of your own operator nodes are linked to each other, with a one-tap full mesh. */
@Composable
fun LinkedNodes(vm: AppViewModel) {
    val nodes by vm.nodes.collectAsState()
    val peers by vm.peers.collectAsState()
    val report by vm.meshReport.collectAsState()
    val busy by vm.busy.collectAsState()
    val ops = nodes.filter { !it.guest }
    var unlink by remember { mutableStateOf<Pair<String, PeerRow>?>(null) }
    LaunchedEffect(nodes) { vm.refreshPeers() }
    if (ops.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Linked nodes", style = MaterialTheme.typography.titleSmall)
        ops.forEach { n ->
            Text(n.nodeName.ifBlank { n.url }, style = MaterialTheme.typography.labelLarge)
            val st = peers[n.id]
            when {
                st == null -> Text("checking...", style = MaterialTheme.typography.bodySmall)
                st.error != null -> Text("peers unavailable: ${st.error}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                st.peers.isEmpty() -> Text("not linked to any node", style = MaterialTheme.typography.bodySmall)
                else -> st.peers.forEach { p ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${p.name}  ${p.status}", style = MaterialTheme.typography.bodyMedium)
                            Text("last sync ${lastSync(p.lastSync)}" + if (p.lastError.isNotBlank()) " · ${p.lastError}" else "", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { unlink = n.id to p }) { Text("Unlink") }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.linkAll() }, enabled = ops.size >= 2 && !busy) { Text("Link all my nodes") }
            OutlinedButton(onClick = { vm.refreshPeers() }, enabled = !busy) { Text("Refresh") }
        }
        if (ops.size < 2) Text("Pair a second operator node to link them.", style = MaterialTheme.typography.bodySmall)
        report.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    }

    unlink?.let { (nodeId, p) ->
        AlertDialog(
            onDismissRequest = { unlink = null },
            title = { Text("Unlink ${p.name}?") },
            text = { Text("The link is removed on both nodes. Notes already copied stay where they are.") },
            confirmButton = { TextButton(onClick = { unlink = null; vm.unlinkPeer(nodeId, p) }) { Text("Unlink") } },
            dismissButton = { TextButton(onClick = { unlink = null }) { Text("Cancel") } }
        )
    }
}
