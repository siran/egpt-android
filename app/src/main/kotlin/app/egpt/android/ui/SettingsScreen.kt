package app.egpt.android.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.egpt.android.AppViewModel
import app.egpt.android.R
import app.egpt.android.media.PhotoOriginal
import app.egpt.android.notify.NotifyPrefs
import app.egpt.android.phone.PhonePrefs
import kotlinx.coroutines.delay

/**
 * The main screen: grouped rows, each with its current value, opening its own page. [openStatus] and [openPage] take the node
 * they are for, so the node the Chats tab shows never changes from here.
 */
@Composable
fun SettingsScreen(vm: AppViewModel, openStatus: (String) -> Unit, openPhone: () -> Unit, openPage: (String, String) -> Unit) {
    val nodes by vm.nodes.collectAsState()
    var route by rememberSaveable { mutableStateOf(SettingsRoute.MAIN) }
    // Held here, so it is still there on the way back from a page.
    val mainScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
    LaunchedEffect(nodes) {
        while (true) {
            vm.probeNodes()
            delay(30000)
        }
    }
    // Asked while Settings is in front, on opening it and on coming back to it; the view model keeps it to once a minute.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(nodes.isNotEmpty()) {
        if (nodes.isNotEmpty()) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                vm.checkUpdate(quiet = true)
                delay(30000)
            }
        }
    }
    val back = { route = SettingsRoute.parent(route) }
    BackHandler(enabled = route != SettingsRoute.MAIN, onBack = back)

    val nodeId = SettingsRoute.nodeId(route)
    if (nodeId != null) {
        val n = nodes.firstOrNull { it.id == nodeId }
        if (n == null) {
            LaunchedEffect(Unit) { route = SettingsRoute.NODES }   // unlinked
            return
        }
        SubPage(n.nodeName.ifBlank { stringResource(R.string.egpt_node) }, back) { NodePage(vm, n, openStatus, openPage) }
        return
    }
    when (route) {
        SettingsRoute.NODES -> SubPage(stringResource(R.string.nodes), back) { NodeList(vm) { route = SettingsRoute.node(it) } }
        SettingsRoute.NOTIFICATIONS -> SubPage(stringResource(R.string.notifications), back) { NotificationSettings(vm) }
        SettingsRoute.CALLS -> SubPage(stringResource(R.string.call_title), back) { CallSettingsRows() }
        SettingsRoute.VOICES -> SubPage(stringResource(R.string.voices), back) { VoiceSettings() }
        SettingsRoute.APPEARANCE -> SubPage(stringResource(R.string.appearance), back) { AppearanceSettings(vm) }
        SettingsRoute.LANGUAGE -> SubPage(stringResource(R.string.language), back) { LanguageSettings(vm) }
        SettingsRoute.PHOTOS -> SubPage(stringResource(R.string.photos), back) { PhotoSettings(vm) }
        SettingsRoute.ABOUT -> SubPage(stringResource(R.string.about), back) { AboutSettings(vm) }
        else -> MainPage(vm, mainScroll, openPhone) { route = it }
    }
}

@Composable
private fun SubPage(title: String, back: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Header(title, onBack = back)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content
    )
}

@Composable
private fun MainPage(vm: AppViewModel, scroll: ScrollState, openPhone: () -> Unit, open: (String) -> Unit) {
    val ctx = LocalContext.current
    val nodes by vm.nodes.collectAsState()
    val reach by vm.reach.collectAsState()
    val offer by vm.stableOffer.collectAsState()
    val answeredAt by vm.upToDateAt.collectAsState()
    val (state, names) = nodesSummary(nodes.map { it.nodeName.ifBlank { stringResource(R.string.node_default) } to reach[it.id]?.up })
    val who = joinNames(names, stringResource(R.string.list_and))
    val prefs = NotifyPrefs(ctx)
    val muted = mutedChatCount(prefs.muted, nodes.map { it.id }.toSet())
    val about = when (aboutState(offer != null, answeredAt, SystemClock.elapsedRealtime())) {
        AboutState.UPDATE -> R.string.about_update
        AboutState.UP_TO_DATE -> R.string.about_up_to_date
        AboutState.UNKNOWN -> R.string.about_version
    }
    SettingsContent(
        SettingsValues(
            nodesState = state,
            nodes = when (state) {
                NodesState.NONE -> stringResource(R.string.nodes_none)
                NodesState.CHECKING -> stringResource(R.string.nodes_checking, who)
                NodesState.DOWN -> stringResource(R.string.nodes_down, who)
                NodesState.UP -> stringResource(R.string.nodes_connected, who)
            },
            phone = if (nodes.any { !it.guest }) stringResource(R.string.phone_summary, PhonePrefs.onCount(ctx), PhonePrefs.SWITCHES) else null,
            notifications = when {
                !prefs.enabled -> stringResource(R.string.notif_off)
                muted == 0 -> stringResource(R.string.notif_all)
                else -> stringResource(R.string.notif_muted, muted)
            },
            call = callSummary(),
            voices = voicesSummary(),
            appearance = stringResource(modeLabel(ThemeState.choice(ctx).mode)),
            language = stringResource(languageLabel(UiPrefs.language(ctx))),
            photos = photosSummary(
                UiPrefs.photoQuality(ctx), stringResource(R.string.photo_quality_standard_short), stringResource(R.string.photo_quality_original_short),
                stringResource(if (photoLocationKept(ctx)) R.string.photos_location_kept else R.string.photos_location_dropped)
            ),
            about = stringResource(about, vm.installedName)
        ),
        scroll, openPhone, open
    )
}

/** What each row of the main screen says. [phone] null leaves its row out. */
internal class SettingsValues(
    val nodesState: NodesState, val nodes: String, val phone: String?, val notifications: String, val call: String, val voices: String,
    val appearance: String, val language: String, val photos: String, val about: String
)

@Composable
internal fun SettingsContent(v: SettingsValues, scroll: ScrollState, openPhone: () -> Unit, open: (String) -> Unit) {
    Header(stringResource(R.string.tab_settings))
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SettingsCard {
            CardRow(
                stringResource(R.string.nodes), v.nodes, painterResource(R.drawable.ic_set_nodes),
                dot = when (v.nodesState) {
                    NodesState.NONE -> null
                    NodesState.CHECKING -> MaterialTheme.colorScheme.outline
                    NodesState.DOWN -> DotDown
                    NodesState.UP -> DotUp
                },
                onClick = { open(SettingsRoute.NODES) }
            )
            if (v.phone != null) {
                RowDivider()
                CardRow(stringResource(R.string.phone_title), v.phone, painterResource(R.drawable.ic_set_phone), onClick = openPhone)
            }
        }
        SettingsCard {
            CardRow(stringResource(R.string.notifications), v.notifications, rememberVectorPainter(Icons.Filled.Notifications), onClick = { open(SettingsRoute.NOTIFICATIONS) })
            RowDivider()
            CardRow(stringResource(R.string.call_title), v.call, rememberVectorPainter(Icons.Filled.Call), onClick = { open(SettingsRoute.CALLS) })
            RowDivider()
            CardRow(stringResource(R.string.voices), v.voices, painterResource(R.drawable.ic_set_voices), onClick = { open(SettingsRoute.VOICES) })
        }
        SettingsCard {
            CardRow(
                stringResource(R.string.appearance), v.appearance,
                painterResource(R.drawable.ic_set_appearance), onClick = { open(SettingsRoute.APPEARANCE) },
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Dot(MaterialTheme.colorScheme.primary, 18)
                        Dot(MaterialTheme.colorScheme.secondary, 18)
                    }
                }
            )
            RowDivider()
            CardRow(stringResource(R.string.language), v.language, painterResource(R.drawable.ic_set_language), onClick = { open(SettingsRoute.LANGUAGE) })
            RowDivider()
            CardRow(stringResource(R.string.photos), v.photos, painterResource(R.drawable.ic_set_photos), onClick = { open(SettingsRoute.PHOTOS) })
        }
        SettingsCard {
            CardRow(stringResource(R.string.about), v.about, rememberVectorPainter(Icons.Filled.Info), onClick = { open(SettingsRoute.ABOUT) })
        }
    }
}

/** The voices chosen, and the pitch when it is not the voice's own. */
@Composable
private fun voicesSummary(): String {
    val ctx = LocalContext.current
    val chosen = VoiceChoice.languages.mapNotNull { (lang, _) -> UiPrefs.voice(ctx, lang)?.let { "${voiceLangName(lang)}: $it" } }
    val percent = VoicePitch.percent(UiPrefs.voicePitch(ctx))
    val pitch = if (percent == 100) null else stringResource(R.string.voice_pitch, percent)
    return (chosen.ifEmpty { listOf(stringResource(R.string.voice_auto)) } + listOfNotNull(pitch)).joinToString(" \u00b7 ")
}

@Composable
private fun VoiceSettings() {
    val ctx = LocalContext.current
    var voiceFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    var voices by remember { mutableStateOf(VoiceChoice.languages.associate { (l, _) -> l to UiPrefs.voice(ctx, l) }) }
    VoiceChoice.languages.forEach { (lang, langName) ->
        NavRow(stringResource(R.string.voice_of, voiceLangName(lang)), voices[lang] ?: stringResource(R.string.voice_auto)) { voiceFor = lang to langName }
    }
    VoicePitchRow()
    voiceFor?.let { (lang, langName) ->
        VoiceDialog(lang, langName, onPicked = { voices = voices + (lang to it) }, close = { voiceFor = null })
    }
}

@Composable
private fun AppearanceSettings(vm: AppViewModel) {
    val ctx = LocalContext.current
    var counter by remember { mutableStateOf(UiPrefs.chatsCount(ctx) != "off") }
    ThemeRows(vm)
    LabelSwitch(stringResource(if (counter) R.string.counter_number else R.string.counter_dot), counter) {
        counter = it
        UiPrefs.setChatsCount(ctx, it)
        vm.chatsCountChanged()
    }
}

/** Automatic (the phone's language), Español or English. */
@Composable
private fun LanguageSettings(vm: AppViewModel) {
    val ctx = LocalContext.current
    var language by remember { mutableStateOf(UiPrefs.language(ctx)) }
    fun pick(choice: String) {
        if (choice == language) return
        language = choice
        Lang.set(ctx, choice)
        vm.languageChanged()
        if (Lang.needsRecreate) ctx.findActivity()?.recreate()
    }
    Column {
        listOf("", "es", "en").forEach { choice ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(choice == language, role = Role.RadioButton) { pick(choice) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = choice == language, onClick = null)
                Text(stringResource(languageLabel(choice)), modifier = Modifier.padding(start = 12.dp))
            }
        }
    }
}

/** A permission taken away later counts as off, and the stored choice is cleared with it. */
private fun photoLocationKept(ctx: Context): Boolean {
    if (UiPrefs.keepPhotoLocation(ctx) && !PhotoOriginal.permitted(ctx)) UiPrefs.setKeepPhotoLocation(ctx, false)
    return UiPrefs.keepPhotoLocation(ctx)
}

@Composable
private fun PhotoSettings(vm: AppViewModel) {
    val ctx = LocalContext.current
    var keepLocation by remember { mutableStateOf(photoLocationKept(ctx)) }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        keepLocation = granted
        UiPrefs.setKeepPhotoLocation(ctx, granted)
        if (!granted) vm.info.value = ctx.getString(R.string.photo_location_denied)
    }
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

/** The app's version, its update from the main node, and the connection's diagnostics. */
@Composable
private fun AboutSettings(vm: AppViewModel) {
    val nodes by vm.nodes.collectAsState()
    val busy by vm.busy.collectAsState()
    val offer by vm.stableOffer.collectAsState()
    val answeredAt by vm.upToDateAt.collectAsState()
    val cand by vm.candidate.collectAsState()
    val shown = offer
    if (shown != null) {
        Text(stringResource(R.string.update_available_x, shown.versionName), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    } else if (aboutState(false, answeredAt, SystemClock.elapsedRealtime()) == AboutState.UP_TO_DATE) {
        Text(stringResource(R.string.up_to_date_now, vm.installedName), style = MaterialTheme.typography.titleSmall)
    }
    NavRow(stringResource(R.string.app_version), "${vm.installedName} (${vm.installedCode})")
    if (nodes.isNotEmpty()) {
        OutlinedButton(onClick = { vm.checkUpdate() }, enabled = !busy) { Text(stringResource(R.string.check_update)) }
        cand?.let { c -> OutlinedButton(onClick = { vm.tryCandidate() }) { Text(stringResource(R.string.try_candidate, c.versionName)) } }
    }
    ConnectionDiagnostics(vm)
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

/** A page node [nodeId] serves, in its own web view; its Back (the page's or the phone's) returns to Settings. */
@Composable
fun SettingsPage(vm: AppViewModel, nodeId: String, route: String, close: () -> Unit) {
    val nodes by vm.nodes.collectAsState()
    val n = nodes.firstOrNull { it.id == nodeId }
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
    if (state != WebState.Ready) Header(route.replace('-', ' ').replaceFirstChar { it.uppercase() }, onBack = close)
    WebContent(vm, holder, allowSwitch = false, pageBack = false)
}

/** A heading that folds its [content] on a tap; the open state is saved under [id]. [sub] is the smaller, undivided form. */
@Composable
internal fun FoldSection(title: String, id: String, startOpen: Boolean = false, sub: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(key = id) { mutableStateOf(startOpen) }
    Column(Modifier.fillMaxWidth().padding(top = if (sub) 0.dp else 12.dp)) {
        if (!sub) HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { open = !open }.semantics { heading() },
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

/** The item with its current value under it. A tap opens it, when there is [onClick]. */
@Composable
internal fun NavRow(title: String, value: String = "", onClick: (() -> Unit)? = null) {
    val tap = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).then(tap), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodySmall)
        }
        if (onClick != null) Text("\u203A", modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
    }
}
