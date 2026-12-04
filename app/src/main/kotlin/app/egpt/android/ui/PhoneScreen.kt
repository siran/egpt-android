package app.egpt.android.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.egpt.android.AppViewModel
import app.egpt.android.phone.MirrorFilter
import app.egpt.android.phone.PhoneLog
import app.egpt.android.phone.PhoneNode
import app.egpt.android.phone.PhonePrefs
import app.egpt.android.phone.PhoneQueue

private data class AppRow(val pkg: String, val label: String)

@Composable
fun PhoneScreen(vm: AppViewModel, back: () -> Unit) {
    val ctx = LocalContext.current
    val nodes by vm.nodes.collectAsState()
    val target = remember(nodes) { PhoneNode.target(ctx) }
    val log by PhoneLog.entries.collectAsState()
    LaunchedEffect(Unit) { PhoneLog.load(ctx) }

    var mirror by remember { mutableStateOf(PhonePrefs.mirror(ctx)) }
    var battery by remember { mutableStateOf(PhonePrefs.battery(ctx)) }
    var location by remember { mutableStateOf(PhonePrefs.location(ctx)) }
    var picker by remember { mutableStateOf(false) }
    var granted by remember { mutableStateOf(listenerGranted(ctx)) }
    var queued by remember { mutableStateOf(PhoneQueue.size(ctx)) }
    LaunchedEffect(log) { granted = listenerGranted(ctx); queued = PhoneQueue.size(ctx) }

    val background = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val fine = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) {
            location = true
            PhonePrefs.setLocation(ctx, true)
            if (Build.VERSION.SDK_INT >= 29 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED
            ) background.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else {
            vm.info.value = "Location permission denied"
        }
    }

    Header("Phone", onBack = back)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (target == null) {
            Text("The phone features work only with one of your own operator nodes, and none is paired.")
            return@Column
        }
        Text(
            "Read-only. The node ${target.nodeName.ifBlank { "" }} can ask this phone for the capabilities below, " +
                "and only while their switch is on. Every request is listed in the log.",
            style = MaterialTheme.typography.bodySmall
        )

        Button(
            onClick = {
                PhonePrefs.stopAll(ctx)
                mirror = false; battery = false; location = false
            },
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)
        ) { Text("Stop all", style = MaterialTheme.typography.titleLarge) }

        SwitchRow("Notification mirror", mirror) { on ->
            mirror = on
            PhonePrefs.setMirror(ctx, on)
        }
        Text(
            "Sends notifications from the apps you pick to the node. Banking, wallets, authenticators, password managers, " +
                "one-time codes, ongoing and progress notifications are never sent.",
            style = MaterialTheme.typography.bodySmall
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                Text(if (granted) "Notification access: granted" else "Grant notification access")
            }
            OutlinedButton(onClick = { picker = true }) { Text("Choose apps (${PhonePrefs.allowed(ctx).size})") }
        }
        if (queued > 0) Text("$queued waiting to upload", style = MaterialTheme.typography.bodySmall)

        SwitchRow("Battery", battery) { on ->
            battery = on
            PhonePrefs.setBattery(ctx, on)
        }
        SwitchRow("Location", location) { on ->
            if (!on) {
                location = false
                PhonePrefs.setLocation(ctx, false)
            } else {
                fine.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        }
        Text(
            "One-shot position when asked. To answer while the app is closed, location needs \"Allow all the time\" in the app's permissions.",
            style = MaterialTheme.typography.bodySmall
        )

        HorizontalDivider()
        Text("Log (last ${log.size})", style = MaterialTheme.typography.titleSmall)
        if (log.isEmpty()) Text("Nothing yet.", style = MaterialTheme.typography.bodySmall)
        log.asReversed().forEach {
            Text(
                PhoneLog.format(it), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                color = if (it.ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
            )
        }
    }
    if (picker) AppPicker(onClose = { picker = false })
}

private fun listenerGranted(ctx: android.content.Context) =
    NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleSmall)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Installed apps with a launcher entry, minus the ones that may never be mirrored. */
@Composable
private fun AppPicker(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val apps = remember {
        val pm = ctx.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(launcher, 0)
            .map { AppRow(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.pkg != ctx.packageName && !MirrorFilter.deniedPackage(it.pkg) }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }
    var allowed by remember { mutableStateOf(PhonePrefs.allowed(ctx)) }
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Apps to mirror") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Search") }, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(apps.filter { query.isBlank() || it.label.contains(query, true) }, key = { it.pkg }) { a ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = a.pkg in allowed, onCheckedChange = {
                                PhonePrefs.setAllowed(ctx, a.pkg, it)
                                allowed = PhonePrefs.allowed(ctx)
                            })
                            Text(a.label, maxLines = 1)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } }
    )
}
