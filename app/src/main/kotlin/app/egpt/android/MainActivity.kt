package app.egpt.android

import android.os.Bundle
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import app.egpt.android.data.CrashLog
import app.egpt.android.ui.CrashScreen
import app.egpt.android.ui.PhoneScreen
import app.egpt.android.ui.SafeApp
import kotlinx.coroutines.delay
import android.app.Activity
import app.egpt.android.notify.EXTRA_CHAT
import app.egpt.android.notify.EXTRA_NODE
import app.egpt.android.notify.Notifications
import app.egpt.android.notify.NotifyState
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.IntentCompat
import app.egpt.android.ui.ShareDialog
import app.egpt.android.ui.UpdateDialog
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
    private var vmRef: AppViewModel? = null
    private val queued = mutableListOf<(AppViewModel) -> Unit>()
    private val chooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        vmRef?.chooserResult(r.resultCode, r.data)
    }

    /** Runs now if the ViewModel is up, otherwise as soon as the gate lets the app start. */
    private fun withVm(block: (AppViewModel) -> Unit) {
        val v = vmRef
        if (v != null) block(v) else queued.add(block)
    }

    fun attach(vm: AppViewModel) {
        vmRef = vm
        vm.chooserLauncher = { chooser.launch(it) }
        queued.toList().forEach { it(vm) }
        queued.clear()
    }

    fun detach(vm: AppViewModel) {
        vm.chooserLauncher = null
        vmRef = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val safe = CrashLog.safeMode(this)
        if (!safe) {
            if (savedInstanceState == null) handleIntent(intent)
            Notifications.ensureRunning(this)
        }
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Gate(this, safe)
            }
        }
    }

    override fun onStart() { super.onStart(); NotifyState.onStart() }

    override fun onStop() { NotifyState.onStop(); super.onStop() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!CrashLog.safeMode(this)) handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        if (uris.isNotEmpty() || !text.isNullOrBlank()) withVm { it.share(Shared(text, uris)) }
        val chat = intent.getStringExtra(EXTRA_CHAT)
        val node = intent.getStringExtra(EXTRA_NODE)
        if (chat != null && node != null) withVm { it.openChatFromNotification(node, chat) }
    }
}

/** Crash report first, safe mode after repeated startup crashes, otherwise the app. */
@Composable
private fun Gate(activity: MainActivity, safe: Boolean) {
    val ctx = LocalContext.current
    var crash by remember { mutableStateOf(CrashLog.pending(ctx)) }
    val trace = crash
    if (safe) {
        SafeApp(trace) { CrashLog.dismiss(ctx); crash = null }
        return
    }
    if (trace != null) {
        CrashScreen(trace) { CrashLog.dismiss(ctx); crash = null }
        return
    }
    val vm: AppViewModel = viewModel()
    LaunchedEffect(vm) {
        activity.attach(vm)
        delay(5000)
        CrashLog.markStarted(ctx)
    }
    DisposableEffect(vm) { onDispose { activity.detach(vm) } }
    Root(vm)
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
    val pendingChat by vm.pendingChat.collectAsState()
    LaunchedEffect(pendingChat) {
        val pc = pendingChat
        val node = pc?.let { vm.node(it.first) }
        if (pc != null && node != null) {
            vm.selectNode(node.id)
            vm.webHolder(node).navigateChat(pc.second)
            tab = Tab.Chats
            detail = null
            vm.pendingChat.value = null
        }
    }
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
        Column(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()) {
            val d = detail
            if (tab != Tab.Node || d != null) lastError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp))
            }
            when {
                d == "chat" -> ChatScreen(vm) { vm.closeChat(); detail = null }
                d == "status" -> StatusScreen(vm) { detail = null }
                d == "phone" -> PhoneScreen(vm) { detail = null }
                d != null && d.startsWith("note:") -> NoteEditScreen(vm, d.removePrefix("note:").ifBlank { null }) { detail = null }
                tab == Tab.Notes -> NotesScreen(vm) { detail = "note:${it ?: ""}" }
                tab == Tab.Chats -> WebTab(vm)
                else -> NodeScreen(vm, { detail = "status" }, { detail = "phone" })
            }
        }
    }
}
