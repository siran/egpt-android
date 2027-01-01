package app.egpt.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.R
import app.egpt.android.Reach
import app.egpt.android.data.Pairing
import app.egpt.android.net.NodeBeings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun dotOf(r: Reach?): Color = when (r?.up) {
    true -> DotUp
    false -> DotDown
    null -> MaterialTheme.colorScheme.outline
}

@Composable
private fun downText(r: Reach): String =
    if (r.lastSeen > 0) stringResource(R.string.not_reachable_seen, SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(r.lastSeen)))
    else stringResource(R.string.not_reachable)

@Composable
private fun marksOf(n: Pairing): List<String> = listOfNotNull(
    stringResource(R.string.mark_home).takeIf { n.home },
    if (n.guest && n.you.isNotBlank()) stringResource(R.string.mark_guest, n.you) else n.role.takeIf { it.isNotBlank() },
    stringResource(R.string.mark_muted).takeIf { !n.notify }
)

private fun hostOf(n: Pairing) = n.url.substringAfter("://").trimEnd('/')

/** The linked nodes, the main one first, and the form that links another. */
@Composable
internal fun NodeList(vm: AppViewModel, open: (String) -> Unit) {
    val nodes by vm.nodes.collectAsState()
    val reach by vm.reach.collectAsState()
    val briefs by vm.briefs.collectAsState()
    val busy by vm.busy.collectAsState()
    var adding by remember { mutableStateOf(false) }
    if (nodes.isNotEmpty()) SettingsCard {
        nodes.sortedByDescending { it.home }.forEachIndexed { i, n ->
            if (i > 0) RowDivider()
            val r = reach[n.id]
            val health = briefs[n.id]?.health?.takeIf { h -> h.values.any { !NodeLine.isOk(it) } }
                ?.let { NodeLine.health(it, stringResource(R.string.health_ok), stringResource(R.string.health_not_ok)) }
            val down = if (r?.up == false) downText(r) else null
            CardRow(
                n.nodeName.ifBlank { stringResource(R.string.egpt_node) },
                (listOf(hostOf(n)) + listOfNotNull(down, health) + marksOf(n)).joinToString(" \u00b7 "),
                dot = dotOf(r), onClick = { open(n.id) }
            )
        }
    }
    if (nodes.isEmpty() || adding) PairForm(vm, busy)
    else SettingsCard {
        CardRow(stringResource(R.string.add_node), icon = rememberVectorPainter(Icons.Filled.Add), onClick = { adding = true })
    }
}

/** One node: its connection, whether it is the main one, what it lets this phone open, and Unlink. */
@Composable
internal fun NodePage(vm: AppViewModel, n: Pairing, openStatus: (String) -> Unit, openPage: (String, String) -> Unit) {
    val nodes by vm.nodes.collectAsState()
    val reach by vm.reach.collectAsState()
    val briefs by vm.briefs.collectAsState()
    var confirmUnpair by remember { mutableStateOf(false) }
    val r = reach[n.id]
    val brief = briefs[n.id]
    val state = when (r?.up) {
        true -> stringResource(R.string.connected)
        false -> downText(r)
        null -> stringResource(R.string.checking)
    }
    val health = brief?.let { NodeLine.health(it.health, stringResource(R.string.health_ok), stringResource(R.string.health_not_ok)) }
    val detail = (listOf(hostOf(n)) + listOfNotNull(NodeLine.version(brief?.version ?: n.nodeVersion), health) + marksOf(n)).joinToString(" \u00b7 ")

    SettingsCard {
        CardRow(state, detail, trailing = { Box(Modifier.padding(start = 8.dp)) { Dot(dotOf(r), 12) } })
        RowDivider()
        CardRow(
            stringResource(R.string.main_node),
            stringResource(
                when {
                    !n.home -> R.string.main_node_not
                    NodeBeings.listNode(nodes)?.id == n.id -> R.string.main_node_chats
                    else -> R.string.main_node_other
                }
            ),
            trailing = { if (!n.home) TextButton(onClick = { vm.setHome(n.id) }) { Text(stringResource(R.string.make_home)) } }
        )
        RowDivider()
        Box(Modifier.padding(horizontal = 16.dp)) {
            LabelSwitch(stringResource(R.string.node_notifications), n.notify) { vm.setNodeNotify(n.id, it) }
        }
    }
    SettingsCard {
        if (!n.guest) {
            CardRow(stringResource(R.string.heartbeats), stringResource(R.string.heartbeats_summary), rememberVectorPainter(Icons.Filled.DateRange), onClick = { openPage(n.id, "heartbeats") })
            RowDivider()
            CardRow(stringResource(R.string.scripts), icon = rememberVectorPainter(Icons.AutoMirrored.Filled.List), onClick = { openPage(n.id, "scripts") })
            RowDivider()
            CardRow(stringResource(R.string.paired_phones), icon = rememberVectorPainter(Icons.Filled.Phone), onClick = { openPage(n.id, "devices") })
            RowDivider()
            CardRow(stringResource(R.string.voice_buttons), icon = painterResource(R.drawable.ic_set_voices), onClick = { openPage(n.id, "voice-buttons") })
            RowDivider()
        }
        CardRow(
            stringResource(R.string.status), stringResource(if (n.guest) R.string.status_summary_guest else R.string.status_summary),
            rememberVectorPainter(Icons.Filled.Info), onClick = { openStatus(n.id) }
        )
    }
    SettingsCard {
        CardRow(stringResource(R.string.unlink_node), titleColor = MaterialTheme.colorScheme.error, onClick = { confirmUnpair = true })
    }

    if (confirmUnpair) AlertDialog(
        onDismissRequest = { confirmUnpair = false },
        title = { Text(stringResource(R.string.unpair_title, n.nodeName.ifBlank { stringResource(R.string.this_node) })) },
        text = { Text(stringResource(R.string.unpair_text)) },
        confirmButton = { TextButton(onClick = { confirmUnpair = false; vm.unpair(n.id) }) { Text(stringResource(R.string.unpair)) } },
        dismissButton = { TextButton(onClick = { confirmUnpair = false }) { Text(stringResource(R.string.cancel)) } }
    )
}
