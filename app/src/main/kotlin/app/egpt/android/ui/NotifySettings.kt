package app.egpt.android.ui

import app.egpt.android.R
import androidx.compose.ui.res.stringResource
import android.Manifest
import app.egpt.android.net.ChatInfo
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.Box
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.egpt.android.AppViewModel
import app.egpt.android.net.describeError
import app.egpt.android.net.display
import app.egpt.android.notify.CH_HEALTH
import app.egpt.android.notify.Diag
import app.egpt.android.notify.EventsService
import app.egpt.android.notify.Notifications
import app.egpt.android.notify.Notifier
import app.egpt.android.notify.NotifyPrefs
import app.egpt.android.notify.healthMuteKey
import kotlinx.coroutines.delay

@Composable
fun NotificationSettings(vm: AppViewModel) {
    val ctx = LocalContext.current
    val prefs = remember { NotifyPrefs(ctx) }
    var enabled by remember { mutableStateOf(prefs.enabled) }
    var muteDialog by remember { mutableStateOf(false) }
    val nodes by vm.nodes.collectAsState()
    fun isExempt() = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    var exempt by remember { mutableStateOf(isExempt()) }
    LaunchedEffect(Unit) {
        while (true) {
            exempt = isExempt()
            delay(1000)
        }
    }

    fun start() {
        Notifications.start(ctx)?.let { vm.info.value = ctx.getString(R.string.start_failed, describeError(it)) }
    }
    /** Android's own "let it run in the background?" question, or its list when the phone has no such question. */
    fun askExempt() {
        try {
            ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
        } catch (_: Exception) {
            try { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {}
        }
    }
    fun turnOn() {
        enabled = true
        prefs.enabled = true
        start()
        if (!isExempt()) askExempt()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) vm.info.value = ctx.getString(R.string.permission_denied)
        turnOn()
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.notifications), modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Switch(checked = enabled, onCheckedChange = { on ->
                if (!on) {
                    enabled = false
                    Notifications.setEnabled(ctx, false)
                } else if (Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    turnOn()
                }
            })
        }
        if (enabled) {
            var workDone by remember { mutableStateOf(prefs.workDone) }
            var showRunning by remember { mutableStateOf(prefs.showRunning) }
            LabelSwitch(stringResource(R.string.notify_work_done), workDone) { workDone = it; prefs.workDone = it }
            LabelSwitch(stringResource(R.string.show_running), showRunning) { showRunning = it; prefs.showRunning = it }
            var health by remember { mutableStateOf(prefs.healthAlerts) }
            LabelSwitch(stringResource(R.string.alert_down), health) { health = it; prefs.healthAlerts = it }
            if (health) {
                nodes.filter { it.notify }.forEach { n ->
                    var on by remember(n.id) { mutableStateOf(!prefs.isMuted(healthMuteKey(n.id))) }
                    FoldSection(n.nodeName.ifBlank { n.url }, "health-${n.id}", sub = true) {
                        LabelSwitch(stringResource(R.string.health_alerts), on) { on = it; prefs.setMuted(healthMuteKey(n.id), !it) }
                    }
                }
                OutlinedButton(onClick = {
                    try {
                        ctx.startActivity(
                            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                                .putExtra(Settings.EXTRA_CHANNEL_ID, CH_HEALTH)
                        )
                    } catch (_: Exception) {}
                }) { Text(stringResource(R.string.health_sound)) }
            }
            OutlinedButton(onClick = { muteDialog = true }) { Text(stringResource(R.string.muted_chats)) }
            // The switch shows what Android has set. Only the user can take it back, in the phone's own screen.
            LabelSwitch(stringResource(R.string.keep_connected), exempt) { on ->
                if (on) askExempt()
                else try { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {}
            }
        }
    }
    if (muteDialog) MuteDialog(vm, prefs) { muteDialog = false }
}

/** The event connection's state per node, with retry, a test notification and the report to copy. */
@Composable
internal fun ConnectionDiagnostics(vm: AppViewModel) {
    val ctx = LocalContext.current
    val nodes by vm.nodes.collectAsState()
    fun statusText(): String = buildString {
        append(Diag.summary(ctx, EventsService.running))
        nodes.forEach {
            append("\n\n[").append(it.nodeName.ifBlank { it.url }).append("]\n")
            append(Diag.summary(ctx, EventsService.running, it.id))
        }
    }
    var diagnostics by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(statusText()) }
    LaunchedEffect(nodes, diagnostics) {
        while (diagnostics) {
            status = statusText()
            delay(1000)
        }
    }
    TextButton(onClick = { diagnostics = !diagnostics }) { Text(stringResource(if (diagnostics) R.string.hide_diag else R.string.diag)) }
    if (diagnostics) {
        Text(status, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (NotifyPrefs(ctx).enabled) OutlinedButton(onClick = {
                Notifications.start(ctx)?.let { vm.info.value = ctx.getString(R.string.start_failed, describeError(it)) }
            }) { Text(stringResource(R.string.retry)) }
            OutlinedButton(onClick = {
                val r = Notifier.test(ctx)
                Diag.log(ctx, "test notification: $r")
                vm.info.value = r
            }) { Text(stringResource(R.string.test)) }
            OutlinedButton(onClick = {
                val text = Diag.report(ctx, EventsService.running, vm.installedName, vm.installedCode)
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("egpt diagnostics", text))
                vm.info.value = ctx.getString(R.string.diag_copied)
            }) { Text(stringResource(R.string.copy_diag)) }
        }
        Text(stringResource(R.string.connection_note), style = MaterialTheme.typography.bodySmall)
    }
}

/** Label wraps in the remaining width; exactly one switch at the end. */
@Composable
internal fun LabelSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun MuteDialog(vm: AppViewModel, prefs: NotifyPrefs, close: () -> Unit) {
    var muted by remember { mutableStateOf(prefs.muted) }
    val nodes by vm.nodes.collectAsState()
    val current by vm.pairing.collectAsState()
    var picked by remember { mutableStateOf(current?.id) }
    var choosing by remember { mutableStateOf(false) }
    val node = nodes.firstOrNull { it.id == picked } ?: nodes.firstOrNull()
    var loaded by remember(node?.id) { mutableStateOf<List<ChatInfo>?>(null) }
    fun key(chatId: String) = "${node?.id.orEmpty()}|$chatId"
    LaunchedEffect(node?.id) { loaded = node?.let { vm.chatsOf(it.id) }.orEmpty() }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.muted_chats)) },
        text = {
            Column {
            if (nodes.size > 1) Box {
                TextButton(onClick = { choosing = true }) {
                    Text(node?.nodeName.orEmpty().ifBlank { stringResource(R.string.node_default) })
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.switch_node))
                }
                DropdownMenu(choosing, { choosing = false }) { NodeMenuItems(vm, { picked = it }) { choosing = false } }
            }
            val chats = loaded
            if (chats == null) Text(stringResource(R.string.loading))
            else if (chats.isEmpty()) Text(stringResource(R.string.no_chats))
            LazyColumn {
                items(chats.orEmpty(), key = { it.id }) { c ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = key(c.id) in muted, onCheckedChange = {
                            prefs.setMuted(key(c.id), it)
                            muted = prefs.muted
                        })
                        Text(c.display())
                    }
                }
            }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.done)) } }
    )
}

