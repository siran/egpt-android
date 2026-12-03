package app.egpt.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.data.ChatCache
import app.egpt.android.data.Pairing
import app.egpt.android.net.ChatInfo

/** Shown when no node answers: the last known chats and a composer that saves to the outbox. */
@Composable
fun OfflineChats(vm: AppViewModel, nodeBack: Boolean, onOpenChats: () -> Unit) {
    val ctx = LocalContext.current
    val nodes by vm.nodes.collectAsState()
    val draft by vm.offlineDraft.collectAsState()
    val all = remember(nodes) {
        nodes.flatMap { n -> ChatCache.load(ctx, n.id).map { n to it } }.sortedByDescending { it.second.lastTs }
    }
    var selected by remember { mutableStateOf<Pair<Pairing, ChatInfo>?>(null) }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(12.dp)) {
            val on = MaterialTheme.colorScheme.onSecondaryContainer
            if (nodeBack) {
                Text("A node is answering again.", color = on, style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = onOpenChats) { Text("Open chats") }
            } else {
                Text(
                    if (nodes.isEmpty()) "No node is paired." else "No node is reachable.",
                    color = on, style = MaterialTheme.typography.titleSmall
                )
                Text(
                    if (nodes.isEmpty()) "Notes work as always. Pair a node on the Node tab to chat."
                    else "Pick a chat and write: the message is kept as a note and sent when that node answers.",
                    color = on, style = MaterialTheme.typography.bodySmall
                )
            }
        }
        if (nodes.isNotEmpty() && all.isEmpty()) {
            Text(
                "No chats cached yet. They are saved the next time a node answers.",
                modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall
            )
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(all, key = { it.first.id + "|" + it.second.id }) { (node, chat) ->
                val on = selected?.first?.id == node.id && selected?.second?.id == chat.id
                Column(
                    Modifier.fillMaxWidth()
                        .background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                        .clickable { selected = node to chat }
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Text("${chat.emoji} ${chat.title.ifBlank { chat.being }}".trim(), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Text(node.nodeName.ifBlank { node.url }, style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                draft, { vm.offlineDraft.value = it }, modifier = Modifier.weight(1f), maxLines = 4,
                placeholder = { Text(if (selected == null) "Pick a chat above" else "Message") }
            )
            Button(
                onClick = { selected?.let { (n, c) -> vm.queueOutbox(draft, n, c) } },
                enabled = selected != null && draft.isNotBlank()
            ) { Text("Save") }
        }
    }
}
