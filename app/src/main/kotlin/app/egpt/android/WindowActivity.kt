package app.egpt.android

import app.egpt.android.ui.Lang
import android.content.Context
import androidx.compose.ui.res.stringResource
import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
    private val chooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        vm.chooserResult(r.resultCode, r.data)
    }

    private val mic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { vm.micResult(it) }

    private var fallbackTitle = ""

    /** Task label (recents / split-screen switcher) and activity title: "egpt . <page title>". */
    private fun applyLabel(page: String) {
        val label = if (page.isBlank()) "egpt" else "egpt \u00b7 $page"
        title = label
        @Suppress("DEPRECATION")
        setTaskDescription(ActivityManager.TaskDescription(label))
    }

    /** Before the page reports a title: its file name, from a query parameter or the last path segment. */
    private fun titleFromUrl(url: String): String {
        val u = Uri.parse(url)
        val q = listOf("name", "file", "path", "title").firstNotNullOfOrNull { u.getQueryParameter(it)?.takeIf { v -> v.isNotBlank() } }
        return (q ?: u.lastPathSegment.orEmpty()).substringAfterLast('/')
    }

    override fun onDestroy() {
        vm.chooserLauncher = null
        vm.micLauncher = null
        super.onDestroy()
    }

    override fun onStart() { super.onStart(); app.egpt.android.notify.NotifyState.onStart() }

    override fun onStop() { app.egpt.android.notify.NotifyState.onStop(); super.onStop() }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(Lang.wrap(base))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        vm.chooserLauncher = { chooser.launch(it) }
        vm.micLauncher = { mic.launch(it) }
        val url = intent.dataString
        val nodeId = intent.getStringExtra(EXTRA_WINDOW_NODE)
        val node = vm.node(nodeId)
        if (url == null || nodeId == null || node == null || !isWindowUrl(url, originOf(node.url))) {
            finishAndRemoveTask()
            return
        }
        fallbackTitle = titleFromUrl(url)
        applyLabel(fallbackTitle)
        val holder = vm.windowHolder(nodeId, url)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                val title by holder.title.collectAsState()
                val nodes by vm.nodes.collectAsState()
                val error by vm.error.collectAsState()
                val snack = remember { SnackbarHostState() }
                LaunchedEffect(nodes) { if (nodes.none { it.id == nodeId }) finishAndRemoveTask() }
                LaunchedEffect(error) { error?.let { snack.showSnackbar(it); vm.clearMessages() } }
                LaunchedEffect(Unit) {
                    vm.intents.collect {
                        try { startActivity(it) } catch (e: Exception) { vm.error.value = getString(R.string.cannot_open, e.message) }
                    }
                }
                val label = title.ifBlank { fallbackTitle }
                LaunchedEffect(label) { applyLabel(label) }
                Scaffold(
                    snackbarHost = { SnackbarHost(snack) },
                    contentWindowInsets = WindowInsets(0, 0, 0, 0)
                ) { pad ->
                    Column(Modifier.fillMaxSize().padding(pad).windowInsetsPadding(WindowInsets.safeDrawing)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { finishAndRemoveTask() }) { Text(stringResource(R.string.close)) }
                            Text(
                                label, style = MaterialTheme.typography.titleMedium,
                                maxLines = 1, modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                            )
                        }
                        HorizontalDivider()
                        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) { WebContent(vm, holder, allowSwitch = false) }
                    }
                }
            }
        }
    }
}
