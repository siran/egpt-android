package app.egpt.android.ui

import app.egpt.android.R
import androidx.compose.ui.res.stringResource
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.clickable
import androidx.compose.material3.RadioButton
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
    var language by remember { mutableStateOf(UiPrefs.language(ctx)) }
    var pickLanguage by remember { mutableStateOf(false) }
    val name = current?.nodeName.orEmpty().ifBlank { stringResource(R.string.node_default) }

    Header(stringResource(R.string.tab_settings)) { if (nodes.size > 1) NodeSwitch(vm, name) }
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Section(stringResource(R.string.this_phone))
        NotificationSettings(vm)
        LabelSwitch(stringResource(if (counter) R.string.counter_number else R.string.counter_dot), counter) {
            counter = it
            UiPrefs.setChatsCount(ctx, it)
            vm.chatsCountChanged()
        }
        NavRow(stringResource(R.string.language), stringResource(languageLabel(language))) { pickLanguage = true }
        ThemeRows(vm)
        VoiceChoice.languages.forEach { (lang, langName) ->
            NavRow(stringResource(R.string.voice_of, voiceLangName(lang)), voices[lang] ?: stringResource(R.string.voice_auto)) { voiceFor = lang to langName }
        }
        if (nodes.any { !it.guest }) {
            val on = listOf(PhonePrefs.mirror(ctx), PhonePrefs.battery(ctx), PhonePrefs.location(ctx)).count { it }
            NavRow(stringResource(R.string.phone_title), stringResource(R.string.phone_summary, on), openPhone)
        }
        NavRow(stringResource(R.string.app_version), "${vm.installedName} (${vm.installedCode})")
        if (nodes.isNotEmpty()) {
            OutlinedButton(onClick = { vm.checkUpdate() }, enabled = !busy) { Text(stringResource(R.string.check_update)) }
            val cand by vm.candidate.collectAsState()
            cand?.let { c -> OutlinedButton(onClick = { vm.tryCandidate() }) { Text(stringResource(R.string.try_candidate, c.versionName)) } }
        }

        Section(stringResource(R.string.nodes))
        nodes.sortedByDescending { it.home }.forEach { n -> NodeCard(vm, n, reach[n.id], briefs[n.id]) { unpairId = n.id } }
        if (nodes.isEmpty() || adding) PairForm(vm, busy) else OutlinedButton(onClick = { adding = true }) { Text(stringResource(R.string.add_node)) }
        if (nodes.isNotEmpty()) NavRow(stringResource(R.string.status), name, openStatus)

        if (current?.guest == false) {
            Section(stringResource(R.string.automation_for, name))
            NavRow(stringResource(R.string.heartbeats)) { openPage("heartbeats") }
            NavRow(stringResource(R.string.scripts)) { openPage("scripts") }
            Section(stringResource(R.string.devices_for, name))
            NavRow(stringResource(R.string.paired_phones)) { openPage("devices") }
        }
    }

    val target = nodes.firstOrNull { it.id == unpairId }
    if (target != null) AlertDialog(
        onDismissRequest = { unpairId = null },
        title = { Text(stringResource(R.string.unpair_title, target.nodeName.ifBlank { stringResource(R.string.this_node) })) },
        text = { Text(stringResource(R.string.unpair_text)) },
        confirmButton = { TextButton(onClick = { unpairId = null; vm.unpair(target.id) }) { Text(stringResource(R.string.unpair)) } },
        dismissButton = { TextButton(onClick = { unpairId = null }) { Text(stringResource(R.string.cancel)) } }
    )
    if (pickLanguage) LanguageDialog(
        language,
        onPick = {
            pickLanguage = false
            if (it != language) {
                language = it
                Lang.set(ctx, it)
                vm.languageChanged()
                if (Lang.needsRecreate) ctx.findActivity()?.recreate()
            }
        },
        close = { pickLanguage = false }
    )
    voiceFor?.let { (lang, langName) ->
        VoiceDialog(lang, langName, onPicked = { voices = voices + (lang to it) }, close = { voiceFor = null })
    }
}

private fun languageLabel(choice: String): Int = when (choice) {
    "es" -> R.string.lang_es
    "en" -> R.string.lang_en
    else -> R.string.lang_auto
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Automatic (the phone's language), Español or English. */
@Composable
private fun LanguageDialog(current: String, onPick: (String) -> Unit, close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.language)) },
        text = {
            Column {
                listOf("", "es", "en").forEach { choice ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(choice) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = choice == current, onClick = { onPick(choice) })
                        Text(stringResource(languageLabel(choice)))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } }
    )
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
internal fun NavRow(title: String, value: String = "", onClick: (() -> Unit)? = null) {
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
            Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.switch_node))
        }
        DropdownMenu(open, { open = false }) { NodeMenuItems(vm) { open = false } }
    }
}
