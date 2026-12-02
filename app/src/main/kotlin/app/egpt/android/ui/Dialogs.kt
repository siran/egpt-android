package app.egpt.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.egpt.android.AppViewModel

/** Offered when another app shares text or files into eGPT. */
@Composable
fun ShareDialog(vm: AppViewModel, onNewNote: (String) -> Unit) {
    val shared by vm.shared.collectAsState()
    val pairing by vm.pairing.collectAsState()
    val recipients by vm.recipients.collectAsState()
    val s = shared ?: return
    LaunchedEffect(pairing) { if (pairing != null) vm.loadRecipients() }
    val text = s.text.orEmpty()
    AlertDialog(
        onDismissRequest = { vm.share(null) },
        title = { Text(if (s.uris.isEmpty()) "Shared text" else "Shared ${s.uris.size} file(s)") },
        text = {
            Column {
                if (s.uris.isEmpty() && text.isNotBlank()) {
                    TextButton(onClick = { onNewNote(vm.newNoteFromShare(text)) }) { Text("New note") }
                }
                if (pairing == null) {
                    Text("Pair a node on the Node tab to send this to a being.")
                } else {
                    recipients.forEach { r ->
                        TextButton(onClick = { vm.sendShared(r.id, s) }) { Text("Send to ${r.label}") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.share(null) }) { Text("Cancel") } }
    )
}

@Composable
fun UpdateDialog(vm: AppViewModel) {
    val u by vm.update.collectAsState()
    val info = u ?: return
    AlertDialog(
        onDismissRequest = { vm.dismissUpdate() },
        title = { Text("Update available") },
        text = { Text("Version ${info.versionName} (${humanSize(info.size)}). You have ${vm.installedName}.") },
        confirmButton = { TextButton(onClick = { vm.installUpdate(info) }) { Text("Download and install") } },
        dismissButton = { TextButton(onClick = { vm.dismissUpdate() }) { Text("Later") } }
    )
}
