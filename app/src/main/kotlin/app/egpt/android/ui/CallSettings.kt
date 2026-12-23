package app.egpt.android.ui

import android.media.audiofx.AcousticEchoCanceler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.egpt.android.R
import app.egpt.android.call.CallPrefs

/** The rows of the call's settings: how long a silence ends what he says, and hearing him while the app speaks. */
@Composable
internal fun CallSettingsRows() {
    val ctx = LocalContext.current
    var silence by remember { mutableStateOf(CallPrefs.silenceMs(ctx)) }
    var bargeIn by remember { mutableStateOf(CallPrefs.bargeIn(ctx)) }
    var pick by remember { mutableStateOf(false) }
    NavRow(stringResource(R.string.call_silence), stringResource(R.string.call_seconds, silence / 1000.0)) { pick = true }
    Text(stringResource(R.string.call_silence_text), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
    val echo = try { AcousticEchoCanceler.isAvailable() } catch (e: Exception) { false }
    LabelSwitch(stringResource(R.string.call_barge_in), bargeIn && echo) {
        bargeIn = it
        CallPrefs.setBargeIn(ctx, it)
    }
    Text(
        stringResource(if (echo) R.string.call_barge_in_text else R.string.call_barge_in_unavailable),
        style = androidx.compose.material3.MaterialTheme.typography.bodySmall
    )
    if (pick) AlertDialog(
        onDismissRequest = { pick = false },
        title = { Text(stringResource(R.string.call_silence)) },
        text = {
            Column {
                CallPrefs.silenceChoices.forEach { ms ->
                    val choose = { silence = ms; CallPrefs.setSilenceMs(ctx, ms); pick = false }
                    Row(Modifier.fillMaxWidth().clickable { choose() }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = ms == silence, onClick = { choose() })
                        Text(stringResource(R.string.call_seconds, ms / 1000.0))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { pick = false }) { Text(stringResource(R.string.cancel)) } }
    )
}
