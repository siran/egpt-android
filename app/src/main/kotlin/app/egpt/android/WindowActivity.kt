package app.egpt.android

import android.app.ActivityManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.egpt.android.ui.WebContent
import app.egpt.android.ui.isWindowUrl
import app.egpt.android.ui.originOf

/** A separate task hosting one node page (a document) so it can sit beside the chat in split screen. */
class WindowActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onStart() { super.onStart(); app.egpt.android.notify.NotifyState.onStart() }

    override fun onStop() { app.egpt.android.notify.NotifyState.onStop(); super.onStop() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val url = intent.dataString
        val pairing = vm.pairing.value
        if (url == null || pairing == null || !isWindowUrl(url, originOf(pairing.url))) {
            finishAndRemoveTask()
            return
        }
        val holder = vm.windowHolder(url)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                val title by holder.title.collectAsState()
                val paired by vm.pairing.collectAsState()
                val error by vm.error.collectAsState()
                val snack = remember { SnackbarHostState() }
                LaunchedEffect(paired) { if (paired == null) finishAndRemoveTask() }
                LaunchedEffect(error) { error?.let { snack.showSnackbar(it); vm.clearMessages() } }
                LaunchedEffect(Unit) {
                    vm.intents.collect {
                        try { startActivity(it) } catch (e: Exception) { vm.error.value = "Cannot open: ${e.message}" }
                    }
                }
                LaunchedEffect(title) {
                    @Suppress("DEPRECATION")
                    setTaskDescription(ActivityManager.TaskDescription(if (title.isBlank()) "egpt" else "egpt · $title"))
                }
                Scaffold(snackbarHost = { SnackbarHost(snack) }) { pad ->
                    Column(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { finishAndRemoveTask() }) { Text("Close") }
                            Text(
                                title.ifBlank { "egpt" }, style = MaterialTheme.typography.titleMedium,
                                maxLines = 1, modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                            )
                        }
                        HorizontalDivider()
                        WebContent(vm, holder)
                    }
                }
            }
        }
    }
}
