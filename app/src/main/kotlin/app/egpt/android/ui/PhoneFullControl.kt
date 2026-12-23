package app.egpt.android.ui

import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.R
import app.egpt.android.phone.PhonePrefs
import app.egpt.android.phone.ScreenService

private fun serviceEnabled(ctx: android.content.Context): Boolean {
    if (ScreenService.connected) return true
    val flat = try { Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty() } catch (_: Exception) { "" }
    return flat.split(':').any { it.startsWith(ctx.packageName + "/") && it.endsWith("ScreenService") }
}

/**
 * "Full control from the chat": what it means in plain words, the switch, the steps that turn the Android accessibility service on
 * for a sideloaded app, and the list of apps it must not touch. [tick] re-reads the service state on return from Settings.
 */
@Composable
internal fun PhoneFullControl(vm: AppViewModel, tick: Int, control: Boolean, setControl: (Boolean) -> Unit, pickExcluded: () -> Unit) {
    val ctx = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    val enabled = remember(tick, control) { serviceEnabled(ctx) }
    SwitchRow(stringResource(R.string.control_title), control) { on -> if (on) confirm = true else setControl(false) }
    if (control && !enabled) Text(stringResource(R.string.control_not_ready), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.control_text), style = MaterialTheme.typography.bodySmall)
    Text(
        stringResource(R.string.control_service, stringResource(if (enabled) R.string.cc_on else R.string.cc_off)),
        style = MaterialTheme.typography.titleSmall
    )
    if (!enabled) {
        Text(stringResource(R.string.control_steps), style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { openSettingsPage(ctx, vm, "app_permissions") }) { Text(stringResource(R.string.control_open_appinfo)) }
            OutlinedButton(onClick = { openSettingsPage(ctx, vm, "accessibility") }) { Text(stringResource(R.string.control_open_accessibility)) }
        }
        Text(stringResource(R.string.control_blockers), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { openSettingsPage(ctx, vm, "security") }) { Text(stringResource(R.string.control_open_security)) }
    }
    OutlinedButton(onClick = pickExcluded) { Text(stringResource(R.string.control_excluded, PhonePrefs.excluded(ctx).size)) }
    Text(stringResource(R.string.control_excluded_text), style = MaterialTheme.typography.bodySmall)
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.control_title)) },
        text = { Text(stringResource(R.string.control_confirm)) },
        confirmButton = { TextButton(onClick = { confirm = false; setControl(true) }) { Text(stringResource(R.string.control_confirm_yes)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } }
    )
}
