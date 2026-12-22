package app.egpt.android.ui

import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.R
import app.egpt.android.Shared
import app.egpt.android.share.GroupDest
import app.egpt.android.share.ShareDest
import app.egpt.android.share.ShareDests

/**
 * Where a share goes. Step 1: recent destinations, Links, Notes, any group of the paired nodes, a being's own chat.
 * Step 2, for a group with several beings: which one is addressed, or none.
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
    var query by remember { mutableStateOf("") }
    var group by remember { mutableStateOf<GroupDest?>(null) }
    LaunchedEffect(Unit) { vm.loadShareTargets() }

    fun pick(d: ShareDest) {
        when (d) {
            ShareDest.Links -> { vm.rememberShareDest(d.key); onLinks() }
            ShareDest.Notes -> { vm.rememberShareDest(d.key); onNote() }
            is ShareDest.Own -> vm.sendShared(d.r, s)
            is ShareDest.Group -> if (ShareDests.needsBeing(d.g)) group = d.g
                else vm.sendToGroup(d.g, ShareDests.defaultBeing(d.g)?.handle, s)
        }
    }
    @Composable fun DestRow(d: ShareDest) {
        val (title, sub) = when (d) {
            ShareDest.Links -> stringResource(R.string.share_links) to ""
            ShareDest.Notes -> stringResource(R.string.share_notes) to ""
            is ShareDest.Own -> d.r.label to nodeOf(nodes.size, d.r.nodeId?.let { vm.node(it)?.nodeName }.orEmpty())
            is ShareDest.Group -> d.g.title to listOf(
                d.g.surface, if (nodes.size > 1) d.g.nodeName else "", d.g.beings.joinToString(" · ") { "${it.emoji} ${it.handle}".trim() }
            ).filter { it.isNotBlank() }.joinToString(" · ")
        }
        TextButton(onClick = { pick(d) }) {
            Column(Modifier.fillMaxWidth()) {
                Text(title)
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.labelSmall)
            }
        }
    }

    val g = group
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (g == null) stringResource(R.string.share_to) else stringResource(R.string.share_which_being, g.title)) },
        text = {
            if (g != null) {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(g.beings, key = { it.handle }) { b ->
                        TextButton(onClick = { vm.sendToGroup(g, b.handle, s) }) {
                            val mark = if (b == ShareDests.defaultBeing(g)) " " + stringResource(R.string.share_default_mark) else ""
                            Text("${b.emoji} ${b.handle}".trim() + mark)
                        }
                    }
                    item { TextButton(onClick = { vm.sendToGroup(g, null, s) }) { Text(stringResource(R.string.share_nobody)) } }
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
        dismissButton = { if (g != null) TextButton(onClick = { group = null }) { Text(stringResource(R.string.back)) } }
    )
}

private fun nodeOf(count: Int, name: String) = if (count > 1) name else ""
