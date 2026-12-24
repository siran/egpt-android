package app.egpt.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.egpt.android.AppViewModel
import app.egpt.android.R
import app.egpt.android.phone.PhoneControls
import app.egpt.android.phone.PhoneSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val TIMEOUTS = listOf(15, 30, 60, 120, 300, 600)

/** Sliders and switches for everything `set` can change, with the live value; a button where a special access is missing. [tick] re-reads on return from a Settings page. */
@Composable
internal fun PhoneControlsSection(vm: AppViewModel, tick: Int) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var values by remember { mutableStateOf<Map<String, Any?>>(emptyMap()) }
    var missing by remember { mutableStateOf<Map<String, String?>>(emptyMap()) }
    var refresh by remember { mutableStateOf(0) }
    LaunchedEffect(tick, refresh) {
        val shown = PhoneControls.SPECS + PhoneControls.SCREEN_SPECS
        val (v, m) = withContext(Dispatchers.IO) {
            shown.associate { it.id to PhoneSettings.read(ctx, it.id) } to shown.associate { it.id to PhoneSettings.missing(ctx, it) }
        }
        values = v
        missing = m
    }

    fun change(id: String, value: Any) {
        scope.launch {
            val o = withContext(Dispatchers.IO) { PhoneSettings.set(ctx, "app", mapOf("setting" to id, "value" to value)) }
            if (!o.ok) vm.info.value = o.error
            refresh++
        }
    }

    FoldSection(stringResource(R.string.phone_controls), "phone_controls") {
        SmallNote(stringResource(R.string.phone_controls_text))
        PhoneControls.SPECS.forEach { s ->
            val miss = missing[s.id]
            val label = stringResource(controlLabel(s.id))
            val v = values[s.id]
            when {
                miss != null -> AccessRow(vm, label, miss)
                s.kind == PhoneControls.Kind.PERCENT -> PercentRow(label, (v as? Int) ?: s.min, s.min, s.max) { change(s.id, it) }
                s.kind == PhoneControls.Kind.SWITCH -> SwitchLine(label, v == true) { change(s.id, it) }
                else -> ChoiceRow(label, v, if (s.kind == PhoneControls.Kind.SECONDS) TIMEOUTS else s.choices, s.kind == PhoneControls.Kind.SECONDS) { change(s.id, it) }
            }
        }
        SmallNote(stringResource(R.string.phone_pages_text))
        PhoneControls.SCREEN_SPECS.forEach { s ->
            val state = when (values[s.id]) { true -> stringResource(R.string.cc_on); false -> stringResource(R.string.cc_off); else -> "?" }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(controlLabel(s.id)) + ": " + state, modifier = Modifier.weight(1f).padding(end = 8.dp))
                OutlinedButton(onClick = { openSettingsPage(ctx, vm, pageOf(s.id)) }) { Text(stringResource(R.string.phone_open_page)) }
            }
        }
    }
}

/** The page that shows each switch that has no API of its own. */
private fun pageOf(setting: String) = when (setting) {
    "camera_location_tags" -> "app_permissions"
    else -> setting
}

@Composable
private fun AccessRow(vm: AppViewModel, label: String, missing: String) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(label)
            Text(stringResource(R.string.phone_needs_access, stringResource(accessName(missing))), style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(onClick = { openSettingsPage(ctx, vm, PhoneSettings.fixPage(missing) ?: "accessibility") }) { Text(stringResource(R.string.grant_access)) }
    }
}

private fun accessName(missing: String) = when (missing) {
    "write_settings" -> R.string.access_write_settings
    "dnd_access" -> R.string.access_dnd
    else -> R.string.access_service
}

@Composable
private fun PercentRow(label: String, now: Int, min: Int, max: Int, apply: (Int) -> Unit) {
    var drag by remember(now) { mutableStateOf(now.toFloat()) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, modifier = Modifier.weight(1f))
            Text("${drag.toInt()}%")
        }
        Slider(value = drag, onValueChange = { drag = it }, valueRange = min.toFloat()..max.toFloat(), onValueChangeFinished = { apply(drag.toInt()) })
    }
}

@Composable
private fun SwitchLine(label: String, on: Boolean, apply: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = on, onCheckedChange = apply)
    }
}

@Composable
private fun ChoiceRow(label: String, now: Any?, options: List<Any>, seconds: Boolean, apply: (Any) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(label)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { o ->
                val text = if (seconds) secondsText(o as Int) else stringResource(choiceText(o as String))
                if (o == now) Button(onClick = {}, modifier = Modifier.widthIn(min = 56.dp)) { Text(text) }
                else OutlinedButton(onClick = { apply(o) }, modifier = Modifier.widthIn(min = 56.dp)) { Text(text) }
            }
        }
    }
}

@Composable
private fun secondsText(s: Int) = if (s < 60) stringResource(R.string.unit_seconds, s) else stringResource(R.string.unit_minutes, s / 60)

private fun controlLabel(id: String) = when (id) {
    "media_volume" -> R.string.set_media_volume
    "ring_volume" -> R.string.set_ring_volume
    "notification_volume" -> R.string.set_notification_volume
    "alarm_volume" -> R.string.set_alarm_volume
    "ringer_mode" -> R.string.set_ringer_mode
    "do_not_disturb" -> R.string.set_do_not_disturb
    "brightness" -> R.string.set_brightness
    "auto_brightness" -> R.string.set_auto_brightness
    "screen_timeout" -> R.string.set_screen_timeout
    "auto_rotate" -> R.string.set_auto_rotate
    "torch" -> R.string.set_torch
    "wifi" -> R.string.set_wifi
    "bluetooth" -> R.string.set_bluetooth
    "location" -> R.string.location
    "mobile_data" -> R.string.set_mobile_data
    "airplane" -> R.string.set_airplane
    else -> R.string.set_camera_location_tags
}

private fun choiceText(c: String) = when (c) {
    "normal" -> R.string.choice_normal
    "vibrate" -> R.string.choice_vibrate
    "silent" -> R.string.choice_silent
    "off" -> R.string.cc_off
    "priority" -> R.string.choice_priority
    "alarms" -> R.string.choice_alarms
    else -> R.string.choice_total
}
