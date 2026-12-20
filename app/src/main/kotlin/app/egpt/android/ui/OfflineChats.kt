package app.egpt.android.ui

import app.egpt.android.R
import androidx.compose.ui.res.stringResource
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
import app.egpt.android.net.display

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
                Text(stringResource(R.string.node_back), color = on, style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = onOpenChats) { Text(stringResource(R.string.open_chats)) }
            } else {
                Text(
                    stringResource(if (nodes.isEmpty()) R.string.no_node_paired else R.string.no_node_reachable),
                    color = on, style = MaterialTheme.typography.titleSmall
                )
                Text(
                    stringResource(if (nodes.isEmpty()) R.string.offline_hint_none else R.string.offline_hint),
                    color = on, style = MaterialTheme.typography.bodySmall
                )
            }
        }
        if (nodes.isNotEmpty() && all.isEmpty()) {
            Text(
                stringResource(R.string.no_chats_cached),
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
                    Text(chat.display(), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Text(node.nodeName.ifBlank { node.url }, style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                draft, { vm.offlineDraft.value = it }, modifier = Modifier.weight(1f), maxLines = 4,
                placeholder = { Text(stringResource(if (selected == null) R.string.pick_chat else R.string.message)) }
            )
            Button(
                onClick = { selected?.let { (n, c) -> vm.queueOutbox(draft, n, c) } },
                enabled = selected != null && draft.isNotBlank()
            ) { Text(stringResource(R.string.save)) }
        }
    }
}
