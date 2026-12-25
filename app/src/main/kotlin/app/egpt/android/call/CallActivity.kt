package app.egpt.android.call

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import app.egpt.android.R
import app.egpt.android.ui.EgptTheme
import app.egpt.android.ui.Lang
import app.egpt.android.voice.VoiceState
import kotlinx.coroutines.delay

/**
 * The call screen. It asks for what the call needs, starts the service while it is in front (the only moment Android lets
 * a microphone service start), and shows what [CallHub] says. The call lives in the service, so turning the phone or
 * leaving the screen changes nothing; the screen closes when the call ends.
 */
class CallActivity : ComponentActivity() {
    private var target: CallTarget? = null
    /** The service was asked to start: only then is a call that never comes up a reason to close (a permission question may take long). */
    private var asking by mutableStateOf(false)
    private val asked = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { go() }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(Lang.wrap(base))
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        target = CallTarget.from(intent)
        if (b == null && !CallHub.active) begin() else asking = true
        setContent { EgptTheme { CallScreen(asking) { finish() } } }
    }

    private fun begin() {
        if (target == null) { finish(); return }
        if (VoiceState.recording) { Toast.makeText(this, R.string.call_busy_recording, Toast.LENGTH_LONG).show(); finish(); return }
        val need = ArrayList<String>()
        if (!granted(Manifest.permission.RECORD_AUDIO)) need.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 31 && !granted(Manifest.permission.BLUETOOTH_CONNECT)) need.add(Manifest.permission.BLUETOOTH_CONNECT)
        if (need.isEmpty()) go() else asked.launch(need.toTypedArray())
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    /** Microphone and visible notification are the two things without which there is no call; Bluetooth only improves it. */
    private fun go() {
        val t = target ?: return finish()
        if (!granted(Manifest.permission.RECORD_AUDIO)) { Toast.makeText(this, R.string.mic_needed, Toast.LENGTH_LONG).show(); finish(); return }
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) { Toast.makeText(this, R.string.call_no_notifications, Toast.LENGTH_LONG).show(); finish(); return }
        CallService.start(this, t)
        asking = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }
}

@Composable
private fun CallScreen(asking: Boolean, close: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val ui by CallHub.ui.collectAsState()
    var seen by remember { mutableStateOf(false) }
    LaunchedEffect(ui.active) { if (ui.active) seen = true else if (seen) close() }
    LaunchedEffect(asking) { if (asking) { delay(6000); if (!CallHub.active) close() } }
    val run = { action: String -> CallService.command(ctx, action) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(ui.emoji.ifBlank { "\u2022" }, fontSize = 56.sp)
            Text(ui.being, style = MaterialTheme.typography.headlineMedium)
            if (ui.label.isNotBlank() && !ui.label.equals(ui.being, true)) Text(ui.label, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(phaseLabel(ui.phase, ui.muted)), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            if (ui.phase == Phase.Paused && ui.pauseLine != 0) Text(stringResource(ui.pauseLine), style = MaterialTheme.typography.bodyLarge)
            LinearProgressIndicator(progress = { ui.level }, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).height(8.dp))
            if (ui.note.isNotBlank()) Text(ui.note, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                if (ui.waiting.isNotEmpty()) {
                    Text(stringResource(R.string.call_waiting), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    ui.waiting.forEach { Text("\u2022 $it", style = MaterialTheme.typography.bodyLarge) }
                    Spacer(Modifier.height(12.dp))
                }
                if (ui.heard.isNotBlank() && (ui.waiting.isEmpty() || ui.phase == Phase.Hearing)) {
                    Text(stringResource(R.string.call_you), style = MaterialTheme.typography.labelMedium)
                    Text(ui.heard, style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(12.dp))
                }
                if (ui.answer.isNotBlank()) {
                    Text(ui.being, style = MaterialTheme.typography.labelMedium)
                    Text(ui.answer, style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (ui.phase == Phase.Paused) Button(onClick = { run(CallService.ACTION_RESUME) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.call_resume)) }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { run(CallService.ACTION_MUTE) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(if (ui.muted) R.string.call_unmute else R.string.call_mute), maxLines = 1)
                }
                OutlinedButton(onClick = { run(CallService.ACTION_SPEAKER) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(if (ui.speaker) R.string.call_earpiece else R.string.call_speaker), maxLines = 1)
                }
                OutlinedButton(onClick = { run(CallService.ACTION_INTERRUPT) }, enabled = ui.phase == Phase.Speaking, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.call_interrupt), maxLines = 1)
                }
            }
            Button(
                onClick = { run(CallService.ACTION_HANGUP) },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            ) { Text(stringResource(R.string.call_hangup)) }
        }
    }
}

private fun phaseLabel(p: Phase, muted: Boolean): Int = when (p) {
    Phase.Listening -> if (muted) R.string.call_muted else R.string.call_listening
    Phase.Hearing -> R.string.call_hearing
    Phase.Sending -> R.string.call_sending
    Phase.Thinking -> R.string.call_thinking
    Phase.Speaking -> R.string.call_speaking
    Phase.Paused -> R.string.call_paused
    Phase.Ended -> R.string.call_ended
}
