package app.egpt.android.ui

import android.Manifest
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.egpt.android.AppViewModel
import app.egpt.android.notify.Notifications
import app.egpt.android.notify.NotifyPrefs

@Composable
fun NotificationSettings(vm: AppViewModel) {
    val ctx = LocalContext.current
    val prefs = remember { NotifyPrefs(ctx) }
    var enabled by remember { mutableStateOf(prefs.enabled) }
    var muteDialog by remember { mutableStateOf(false) }

    fun turnOn() { enabled = true; Notifications.setEnabled(ctx, true) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) turnOn() else vm.info.value = "Notification permission denied; allow it in system settings"
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Notifications", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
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
        Text(
            "Messages arrive over a persistent connection to your own node. No Google services are used.",
            style = MaterialTheme.typography.bodySmall
        )
        if (enabled) {
            var workDone by remember { mutableStateOf(prefs.workDone) }
            var showRunning by remember { mutableStateOf(prefs.showRunning) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Notify when background work finishes", modifier = Modifier.weight(1f))
                Switch(checked = workDone, onCheckedChange = { workDone = it; prefs.workDone = it })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Show running work", modifier = Modifier.weight(1f))
                Switch(checked = showRunning, onCheckedChange = { showRunning = it; prefs.showRunning = it })
            }
            OutlinedButton(onClick = { muteDialog = true }) { Text("Muted chats") }
            OutlinedButton(onClick = {
                val pm = ctx.getSystemService(PowerManager::class.java)
                if (pm.isIgnoringBatteryOptimizations(ctx.packageName)) {
                    vm.info.value = "Already exempt from battery optimization"
                } else {
                    try {
                        ctx.startActivity(
                            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                        )
                    } catch (e: Exception) {
                        ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    }
                }
            }) { Text("Keep connected reliably") }
        }
    }
    if (muteDialog) MuteDialog(vm, prefs) { muteDialog = false }
}

@Composable
private fun MuteDialog(vm: AppViewModel, prefs: NotifyPrefs, close: () -> Unit) {
    val chats by vm.chats.collectAsState()
    var muted by remember { mutableStateOf(prefs.muted) }
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.refreshChats() }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Muted chats") },
        text = {
            if (chats.isEmpty()) Text("No chats yet.")
            LazyColumn {
                items(chats, key = { it.id }) { c ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = c.id in muted, onCheckedChange = {
                            prefs.setMuted(c.id, it)
                            muted = prefs.muted
                        })
                        Text("${c.emoji} ${c.title.ifBlank { c.being }}".trim())
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Done") } }
    )
}
