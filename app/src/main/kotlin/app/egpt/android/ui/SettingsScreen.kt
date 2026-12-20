package app.egpt.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.phone.PhonePrefs
import kotlinx.coroutines.delay

/**
 * Everything that is set once, in four sections: this phone, the nodes, the automation and the devices of the node selected
 * in the header. The node's own pages (heartbeats, scripts, devices) open through [openPage] with their route.
 */
@Composable
fun SettingsScreen(vm: AppViewModel, openStatus: () -> Unit, openPhone: () -> Unit, openPage: (String) -> Unit) {
    val ctx = LocalContext.current
    val nodes by vm.nodes.collectAsState()
    val current by vm.pairing.collectAsState()
    val busy by vm.busy.collectAsState()
    val reach by vm.reach.collectAsState()
    val briefs by vm.briefs.collectAsState()
    LaunchedEffect(nodes) {
        while (true) {
            vm.probeNodes()
            vm.refreshBriefs()
            delay(30000)
        }
    }
    var adding by remember { mutableStateOf(false) }
    var unpairId by remember { mutableStateOf<String?>(null) }
    var voiceFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    var voices by remember { mutableStateOf(VoiceChoice.languages.associate { (l, _) -> l to UiPrefs.voice(ctx, l) }) }
    var counter by remember { mutableStateOf(UiPrefs.chatsCount(ctx) != "off") }
    val name = current?.nodeName.orEmpty().ifBlank { "node" }

    Header("Settings") { if (nodes.size > 1) NodeSwitch(vm, name) }
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Section("This phone")
        NotificationSettings(vm)
        LabelSwitch(if (counter) "New messages show a number" else "New messages show a dot", counter) {
            counter = it
            UiPrefs.setChatsCount(ctx, it)
            vm.chatsCountChanged()
        }
        VoiceChoice.languages.forEach { (lang, langName) ->
            NavRow("$langName voice", voices[lang] ?: "Automatic") { voiceFor = lang to langName }
        }
        if (nodes.any { !it.guest }) {
            val on = listOf(PhonePrefs.mirror(ctx), PhonePrefs.battery(ctx), PhonePrefs.location(ctx)).count { it }
            NavRow("Phone", "mirror, battery, location: $on on", openPhone)
        }
        NavRow("App version", "${vm.installedName} (${vm.installedCode})")
        if (nodes.isNotEmpty()) {
            OutlinedButton(onClick = { vm.checkUpdate() }, enabled = !busy) { Text("Check for update (home node)") }
            val cand by vm.candidate.collectAsState()
            cand?.let { c -> OutlinedButton(onClick = { vm.tryCandidate() }) { Text("Try new version ${c.versionName} (candidate)") } }
        }

        Section("Nodes")
        nodes.sortedByDescending { it.home }.forEach { n -> NodeCard(vm, n, reach[n.id], briefs[n.id]) { unpairId = n.id } }
        if (nodes.isEmpty() || adding) PairForm(vm, busy) else OutlinedButton(onClick = { adding = true }) { Text("Add another node") }
        if (nodes.isNotEmpty()) NavRow("Status", name, openStatus)

        if (current?.guest == false) {
            Section("Automation \u00b7 $name")
            NavRow("Heartbeats") { openPage("heartbeats") }
            NavRow("Scripts") { openPage("scripts") }
            Section("Devices \u00b7 $name")
            NavRow("Paired phones") { openPage("devices") }
        }
    }

    val target = nodes.firstOrNull { it.id == unpairId }
    if (target != null) AlertDialog(
        onDismissRequest = { unpairId = null },
        title = { Text("Unpair ${target.nodeName.ifBlank { "this node" }}?") },
        text = { Text("The token is removed from this device. Revoke it on the node with /devices revoke.") },
        confirmButton = { TextButton(onClick = { unpairId = null; vm.unpair(target.id) }) { Text("Unpair") } },
        dismissButton = { TextButton(onClick = { unpairId = null }) { Text("Cancel") } }
    )
    voiceFor?.let { (lang, langName) ->
        VoiceDialog(lang, langName, onPicked = { voices = voices + (lang to it) }, close = { voiceFor = null })
    }
}

/** The page the selected node serves, in its own web view; its Back (the page's or the phone's) returns to Settings. */
@Composable
fun SettingsPage(vm: AppViewModel, route: String, close: () -> Unit) {
    val node by vm.pairing.collectAsState()
    val n = node
    if (n == null) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val holder = vm.webHolder(n)
    val state by holder.state.collectAsState()
    DisposableEffect(holder, route) {
        holder.onSettingsClose = close
        holder.navigate("#/$route", replace = true)
        onDispose {
            holder.onSettingsClose = null
            holder.navigate("#/", replace = true)
        }
    }
    // While the page is not up, there is no page Back: this one is the app's.
    if (state != WebState.Ready) Header(route.replaceFirstChar { it.uppercase() }, onBack = close)
    WebContent(vm, holder, allowSwitch = false, pageBack = false)
}

@Composable
private fun Section(title: String) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        HorizontalDivider()
        Text(
            title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 8.dp).semantics { heading() }
        )
    }
}

/** One line: the item, its current value to the right (cut short, never the item). A tap opens it, when there is [onClick]. */
@Composable
private fun NavRow(title: String, value: String = "", onClick: (() -> Unit)? = null) {
    val tap = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(tap), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.padding(end = 12.dp), style = MaterialTheme.typography.titleSmall)
        Text(
            value, modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodySmall,
            maxLines = 2, overflow = TextOverflow.Ellipsis
        )
        if (onClick != null) Text("\u203A", modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
    }
}

/** The selected node, in the header: a tap lists the others. */
@Composable
private fun NodeSwitch(vm: AppViewModel, name: String) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.widthIn(max = 160.dp)) {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = "Switch node")
        }
        DropdownMenu(open, { open = false }) { NodeMenuItems(vm) { open = false } }
    }
}
