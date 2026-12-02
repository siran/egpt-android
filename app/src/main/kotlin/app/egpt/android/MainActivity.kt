package app.egpt.android

import android.os.Bundle
import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.IntentCompat
import app.egpt.android.ui.ShareDialog
import app.egpt.android.ui.UpdateDialog
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.egpt.android.ui.ChatScreen
import app.egpt.android.ui.WebTab
import app.egpt.android.ui.NodeScreen
import app.egpt.android.ui.NoteEditScreen
import app.egpt.android.ui.NotesScreen
import app.egpt.android.ui.StatusScreen

private enum class Tab(val label: String) { Notes("Notes"), Chats("Chats"), Node("Node") }

/** Detail screens on top of the tabs: "note:<id or empty>", "status", "chat". */
class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleShare(intent)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) { Root(vm) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(intent: Intent) {
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return
        }
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        if (uris.isNotEmpty() || !text.isNullOrBlank()) vm.share(Shared(text, uris))
    }
}

@Composable
private fun Root(vm: AppViewModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.Notes) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    val snack = remember { SnackbarHostState() }
    val error by vm.error.collectAsState()
    val info by vm.info.collectAsState()
    val chat by vm.openChat.collectAsState()
    val lastError by vm.lastError.collectAsState()

    LaunchedEffect(error) { error?.let { snack.showSnackbar(it); vm.clearMessages() } }
    LaunchedEffect(info) { info?.let { snack.showSnackbar(it); vm.clearMessages() } }
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        vm.intents.collect {
            try {
                if (it.getBooleanExtra(EXTRA_WINDOW, false) && (context as? Activity)?.isInMultiWindowMode == true) {
                    it.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
                }
                context.startActivity(it)
            } catch (e: Exception) { vm.error.value = "Cannot open: ${e.message}" }
        }
    }
    LaunchedEffect(chat) { if (chat != null) detail = "chat" else if (detail == "chat") detail = null }

    BackHandler(enabled = detail != null) {
        if (detail == "chat") vm.closeChat()
        detail = null
    }

    ShareDialog(vm) { id -> tab = Tab.Notes; detail = "note:$id" }
    UpdateDialog(vm)

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            if (detail == null) NavigationBar {
                Tab.entries.forEach {
                    NavigationBarItem(selected = tab == it, onClick = { tab = it }, icon = {}, label = { Text(it.label) })
                }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).imePadding()) {
            val d = detail
            if (tab != Tab.Node || d != null) lastError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp))
            }
            when {
                d == "chat" -> ChatScreen(vm) { vm.closeChat(); detail = null }
                d == "status" -> StatusScreen(vm) { detail = null }
                d != null && d.startsWith("note:") -> NoteEditScreen(vm, d.removePrefix("note:").ifBlank { null }) { detail = null }
                tab == Tab.Notes -> NotesScreen(vm) { detail = "note:${it ?: ""}" }
                tab == Tab.Chats -> WebTab(vm)
                else -> NodeScreen(vm) { detail = "status" }
            }
        }
    }
}
