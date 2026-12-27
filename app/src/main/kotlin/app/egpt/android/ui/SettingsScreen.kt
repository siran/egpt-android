package app.egpt.android.ui

import app.egpt.android.R
import androidx.compose.ui.res.stringResource
import android.Manifest
import android.app.Activity
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import app.egpt.android.media.PhotoOriginal
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.clickable
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.ScrollState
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.phone.PhonePrefs
import kotlinx.coroutines.delay

/**
 * App version and update at the top, then foldable sections: nodes, notifications, energy, themes, voices and reading, and the
 * automation and devices of the node selected in the header. The node's own pages open through [openPage] with their route.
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
            delay(30000)
        }
    }
    LaunchedEffect(nodes.isNotEmpty()) { if (nodes.isNotEmpty()) vm.checkUpdate(quiet = true) }
    var adding by remember { mutableStateOf(false) }
    var unpairId by remember { mutableStateOf<String?>(null) }
    var voiceFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    var voices by remember { mutableStateOf(VoiceChoice.languages.associate { (l, _) -> l to UiPrefs.voice(ctx, l) }) }
    var counter by remember { mutableStateOf(UiPrefs.chatsCount(ctx) != "off") }
    var language by remember { mutableStateOf(UiPrefs.language(ctx)) }
    var pickLanguage by remember { mutableStateOf(false) }
    var keepLocation by remember {
        // A permission taken away later counts as off, and the stored choice is cleared with it.
        if (UiPrefs.keepPhotoLocation(ctx) && !PhotoOriginal.permitted(ctx)) UiPrefs.setKeepPhotoLocation(ctx, false)
        mutableStateOf(UiPrefs.keepPhotoLocation(ctx))
    }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        keepLocation = granted
        UiPrefs.setKeepPhotoLocation(ctx, granted)
        if (!granted) vm.info.value = ctx.getString(R.string.photo_location_denied)
    }
    val name = current?.nodeName.orEmpty().ifBlank { stringResource(R.string.node_default) }

    Header(stringResource(R.string.tab_settings)) { if (nodes.size > 1) NodeSwitch(vm, name) }
    Column(
        Modifier.verticalScroll(rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val offer by vm.stableOffer.collectAsState()
        val upToDate by vm.upToDate.collectAsState()
        val shown = offer
        if (shown != null) {
            Text(stringResource(R.string.update_available_x, shown.versionName), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        } else if (upToDate == true) {
            Text(stringResource(R.string.up_to_date_now, vm.installedName), style = MaterialTheme.typography.titleSmall)
        }
        NavRow(stringResource(R.string.app_version), "${vm.installedName} (${vm.installedCode})")
        if (nodes.isNotEmpty()) {
            OutlinedButton(onClick = { vm.checkUpdate() }, enabled = !busy) { Text(stringResource(R.string.check_update)) }
            val cand by vm.candidate.collectAsState()
            cand?.let { c -> OutlinedButton(onClick = { vm.tryCandidate() }) { Text(stringResource(R.string.try_candidate, c.versionName)) } }
        }

        FoldSection(stringResource(R.string.nodes), "nodes", startOpen = true) {
            nodes.sortedByDescending { it.home }.forEach { n -> NodeCard(vm, n, reach[n.id], briefs[n.id], { vm.selectNode(n.id); openStatus() }) { unpairId = n.id } }
            if (nodes.isEmpty() || adding) PairForm(vm, busy) else OutlinedButton(onClick = { adding = true }) { Text(stringResource(R.string.add_node)) }
        }
        FoldSection(stringResource(R.string.notifications), "notifications") { NotificationSettings(vm) }
        if (nodes.any { !it.guest }) SectionLink(
            stringResource(R.string.phone_title), stringResource(R.string.phone_summary, PhonePrefs.onCount(ctx), PhonePrefs.SWITCHES), openPhone
        )
        FoldSection(stringResource(R.string.themes), "themes") {
            ThemeRows(vm)
            NavRow(stringResource(R.string.language), stringResource(languageLabel(language))) { pickLanguage = true }
            LabelSwitch(stringResource(if (counter) R.string.counter_number else R.string.counter_dot), counter) {
                counter = it
                UiPrefs.setChatsCount(ctx, it)
                vm.chatsCountChanged()
            }
        }
        FoldSection(stringResource(R.string.photos), "photos") {
            PhotoQualitySetting()
            LabelSwitch(stringResource(R.string.keep_photo_location), keepLocation) { on ->
                if (!on || Build.VERSION.SDK_INT < 29 || PhotoOriginal.permitted(ctx)) {
                    keepLocation = on
                    UiPrefs.setKeepPhotoLocation(ctx, on)
                } else {
                    locationPermission.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
                }
            }
            Text(stringResource(R.string.keep_photo_location_text), style = MaterialTheme.typography.bodySmall)
        }
        FoldSection(stringResource(R.string.voices_reading), "voices") {
            VoiceChoice.languages.forEach { (lang, langName) ->
                NavRow(stringResource(R.string.voice_of, voiceLangName(lang)), voices[lang] ?: stringResource(R.string.voice_auto)) { voiceFor = lang to langName }
            }
            VoicePitchRow()
        }
        FoldSection(stringResource(R.string.call_title), "call") { CallSettingsRows() }
        if (current?.guest == false) {
            FoldSection(stringResource(R.string.automation_for, name), "automation") {
                NavRow(stringResource(R.string.heartbeats)) { openPage("heartbeats") }
                NavRow(stringResource(R.string.scripts)) { openPage("scripts") }
            }
            FoldSection(stringResource(R.string.devices_for, name), "devices") {
                NavRow(stringResource(R.string.paired_phones)) { openPage("devices") }
            }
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
    val holder = vm.settingsHolder(n)
    val state by holder.state.collectAsState()
    DisposableEffect(holder, route) {
        holder.onSettingsClose = close
        holder.navigate("#/$route", replace = true)
        onDispose { holder.onSettingsClose = null }
    }
    // While the page is not up, there is no page Back: this one is the app's.
    if (state != WebState.Ready) Header(route.replaceFirstChar { it.uppercase() }, onBack = close)
    WebContent(vm, holder, allowSwitch = false, pageBack = false)
}

/** A section that opens its own screen: it looks like the folding ones around it. */
@Composable
private fun SectionLink(title: String, value: String, open: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { open() }.semantics { heading() }, verticalAlignment = Alignment.CenterVertically) {
            Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(value, style = MaterialTheme.typography.bodySmall)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.rotate(-90f))
        }
    }
}

/** A heading that folds its [content] on a tap; the open state is saved under [id]. [sub] is the smaller, undivided form. */
@Composable
internal fun FoldSection(title: String, id: String, startOpen: Boolean = false, sub: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(key = id) { mutableStateOf(startOpen) }
    Column(Modifier.fillMaxWidth().padding(top = if (sub) 0.dp else 12.dp)) {
        if (!sub) HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { open = !open }.semantics { heading() },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title, modifier = Modifier.weight(1f),
                style = if (sub) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.rotate(if (open) 180f else 0f))
        }
        if (open) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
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
