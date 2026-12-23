package app.egpt.android.ui

import app.egpt.android.R
import androidx.compose.ui.res.stringResource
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.egpt.android.AppViewModel
import app.egpt.android.phone.CameraCheck
import app.egpt.android.phone.CameraDiagnosis
import app.egpt.android.phone.MirrorFilter
import app.egpt.android.phone.PhoneLog
import app.egpt.android.phone.PhoneNode
import app.egpt.android.phone.PhonePrefs
import app.egpt.android.phone.PhoneQueue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var camera by remember { mutableStateOf(PhonePrefs.camera(ctx)) }
    var diagnostics by remember { mutableStateOf(PhonePrefs.diagnostics(ctx)) }
    var changes by remember { mutableStateOf(PhonePrefs.changes(ctx)) }
    var control by remember { mutableStateOf(PhonePrefs.control(ctx)) }
    // Counts up when the user comes back from a Settings page, so access states and live values are read again.
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++; control = PhonePrefs.control(ctx) }
    var report by remember { mutableStateOf<CameraDiagnosis.Report?>(null) }
    val scope = rememberCoroutineScope()
    val cameraPerms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        camera = true
        PhonePrefs.setCamera(ctx, true)
        if (!r.values.all { it }) vm.info.value = ctx.getString(R.string.camera_perms_partial)
    }
    var picker by remember { mutableStateOf(false) }
    var excludedPicker by remember { mutableStateOf(false) }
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
            vm.info.value = ctx.getString(R.string.location_denied)
        }
    }

    Header(stringResource(R.string.phone_title), onBack = back)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (target == null) {
            Text(stringResource(R.string.phone_no_node))
            return@Column
        }
        Text(
            stringResource(R.string.phone_intro, target.nodeName),
            style = MaterialTheme.typography.bodySmall
        )

        PhoneCheckupSection(vm)
        PhoneControlsSection(vm, tick)
        PhoneAppsSection(vm, tick)

        FoldSection(stringResource(R.string.phone_chat_access), "phone_chat_access", startOpen = true) {
        Button(
            onClick = {
                PhonePrefs.stopAll(ctx)
                mirror = false; battery = false; location = false; camera = false
                diagnostics = false; changes = false; control = false
            },
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)
        ) { Text(stringResource(R.string.stop_all), style = MaterialTheme.typography.titleLarge) }

        SwitchRow(stringResource(R.string.diagnostics_title), diagnostics) { on ->
            diagnostics = on
            PhonePrefs.setDiagnostics(ctx, on)
        }
        Text(stringResource(R.string.diagnostics_text), style = MaterialTheme.typography.bodySmall)
        SwitchRow(stringResource(R.string.changes_title), changes) { on ->
            changes = on
            PhonePrefs.setChanges(ctx, on)
        }
        Text(stringResource(R.string.changes_text), style = MaterialTheme.typography.bodySmall)
        PhoneFullControl(vm, tick, control, { on -> control = on; PhonePrefs.setControl(ctx, on) }, { excludedPicker = true })

        SwitchRow(stringResource(R.string.mirror_title), mirror) { on ->
            mirror = on
            PhonePrefs.setMirror(ctx, on)
        }
        Text(
            stringResource(R.string.mirror_text),
            style = MaterialTheme.typography.bodySmall
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                Text(stringResource(if (granted) R.string.access_granted else R.string.access_grant))
            }
            OutlinedButton(onClick = { picker = true }) { Text(stringResource(R.string.choose_apps, PhonePrefs.allowed(ctx).size)) }
        }
        if (queued > 0) Text(stringResource(R.string.waiting_upload, queued), style = MaterialTheme.typography.bodySmall)

        SwitchRow(stringResource(R.string.battery), battery) { on ->
            battery = on
            PhonePrefs.setBattery(ctx, on)
        }
        SwitchRow(stringResource(R.string.location), location) { on ->
            if (!on) {
                location = false
                PhonePrefs.setLocation(ctx, false)
            } else {
                fine.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        }
        Text(
            stringResource(R.string.location_text),
            style = MaterialTheme.typography.bodySmall
        )

        SwitchRow(stringResource(R.string.camera_title), camera) { on ->
            if (!on) {
                camera = false
                PhonePrefs.setCamera(ctx, false)
            } else {
                cameraPerms.launch(CameraCheck.permissions())
            }
        }
        Text(stringResource(R.string.camera_text), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { scope.launch { report = withContext(Dispatchers.IO) { CameraCheck.run(ctx) } } }) {
            Text(stringResource(R.string.camera_check_now))
        }
        report?.let { CameraReportView(it) }
        }

        FoldSection(stringResource(R.string.log_last, log.size), "phone_log") {
        if (log.isEmpty()) Text(stringResource(R.string.nothing_yet), style = MaterialTheme.typography.bodySmall)
        log.asReversed().forEach {
            Text(
                PhoneLog.format(it), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                color = if (it.ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
            )
        }
        }
    }
    if (picker) AppPicker(
        stringResource(R.string.apps_to_mirror), { PhonePrefs.allowed(ctx) }, { pkg, on -> PhonePrefs.setAllowed(ctx, pkg, on) },
        denyMirrorExclusions = true, onClose = { picker = false }
    )
    if (excludedPicker) AppPicker(
        stringResource(R.string.control_excluded_title), { PhonePrefs.excluded(ctx) }, { pkg, on -> PhonePrefs.setExcluded(ctx, pkg, on) },
        denyMirrorExclusions = false, onClose = { excludedPicker = false }
    )
}

@Composable
internal fun CameraReportView(r: CameraDiagnosis.Report) {
    val yes = stringResource(R.string.cc_yes)
    val no = stringResource(R.string.cc_no)
    val unknown = stringResource(R.string.cc_unknown)
    fun gps(g: CameraDiagnosis.Gps) = when (g) { CameraDiagnosis.Gps.YES -> yes; CameraDiagnosis.Gps.NO -> no; CameraDiagnosis.Gps.UNKNOWN -> unknown }
    val verdict = CameraDiagnosis.verdict(r)
    val body = MaterialTheme.typography.bodySmall
    Text(stringResource(verdictText(verdict)), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.cc_location, stringResource(if (r.locationOn) R.string.cc_on else R.string.cc_off)), style = body)
    if (r.cameras.isEmpty()) Text(stringResource(R.string.cc_camera_none), style = body)
    else if (r.defaultKnown) r.cameras.forEach {
        Text(stringResource(R.string.cc_camera, "${it.label} (${it.pkg})", if (it.fine || it.coarse) yes else no), style = body)
    } else Text(stringResource(R.string.cc_camera_ask, r.cameras.joinToString { it.label }), style = body)
    val access = stringResource(when (r.imageAccess) {
        CameraDiagnosis.Access.FULL -> R.string.cc_access_full
        CameraDiagnosis.Access.PARTIAL -> R.string.cc_access_partial
        CameraDiagnosis.Access.NONE -> R.string.cc_access_none
    })
    Text(stringResource(R.string.cc_access, access, if (r.mediaLocation) yes else no), style = body)
    r.photos.forEach {
        val whenTaken = if (it.taken > 0) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(it.taken)) else "?"
        Text(stringResource(R.string.cc_photo, whenTaken, listOf(it.make, it.model).filter { s -> s.isNotBlank() }.joinToString(" ").ifBlank { "?" }, gps(it.gps)), style = body)
    }
    Text(stringResource(R.string.cc_not_readable), style = body)
}

internal fun verdictText(v: CameraDiagnosis.Verdict) = when (v) {
    CameraDiagnosis.Verdict.LOCATION_OFF -> R.string.cc_v_location_off
    CameraDiagnosis.Verdict.NO_CAMERA_APP -> R.string.cc_v_no_camera_app
    CameraDiagnosis.Verdict.CAMERA_NO_PERMISSION -> R.string.cc_v_camera_no_permission
    CameraDiagnosis.Verdict.NO_PHOTO_ACCESS -> R.string.cc_v_no_photo_access
    CameraDiagnosis.Verdict.NO_PHOTOS -> R.string.cc_v_no_photos
    CameraDiagnosis.Verdict.ORIGINALS_UNREADABLE -> R.string.cc_v_originals_unreadable
    CameraDiagnosis.Verdict.LAST_PHOTO_NO_GPS -> R.string.cc_v_last_photo_no_gps
    CameraDiagnosis.Verdict.PHOTOS_HAVE_GPS -> R.string.cc_v_photos_have_gps
}

private fun listenerGranted(ctx: android.content.Context) =
    NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

@Composable
internal fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleSmall)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Installed apps with a launcher entry; [denyMirrorExclusions]: minus the ones that may never be mirrored. [chosen] and [onSet] are the list it edits. */
@Composable
private fun AppPicker(title: String, chosen: () -> Set<String>, onSet: (String, Boolean) -> Unit, denyMirrorExclusions: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val apps = remember {
        val pm = ctx.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(launcher, 0)
            .map { AppRow(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.pkg != ctx.packageName && (!denyMirrorExclusions || !MirrorFilter.deniedPackage(it.pkg)) }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }
    var allowed by remember { mutableStateOf(chosen()) }
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text(stringResource(R.string.search)) }, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(apps.filter { query.isBlank() || it.label.contains(query, true) }, key = { it.pkg }) { a ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = a.pkg in allowed, onCheckedChange = {
                                onSet(a.pkg, it)
                                allowed = chosen()
                            })
                            Text(a.label, maxLines = 1)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.done)) } }
    )
}
