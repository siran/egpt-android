package app.egpt.android

import app.egpt.android.ui.EgptTheme
import app.egpt.android.ui.Lang
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import android.os.Bundle
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import app.egpt.android.data.CrashLog
import app.egpt.android.data.NotesStore
import app.egpt.android.links.LinksLog
import app.egpt.android.links.ShareText
import app.egpt.android.net.NodeBeings
import app.egpt.android.notify.Diag
import java.time.LocalDateTime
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
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.dp
import app.egpt.android.ui.DiaryScreen
import app.egpt.android.ui.LinksScreen
import app.egpt.android.ui.WebTab
import app.egpt.android.ui.SettingsPage
import app.egpt.android.ui.SettingsRoute
import app.egpt.android.ui.SettingsScreen
import app.egpt.android.ui.NoteEditScreen
import app.egpt.android.ui.NotesScreen
import app.egpt.android.ui.StatusScreen
import app.egpt.android.ui.PluginTab
import app.egpt.android.plugins.PluginLogic
import app.egpt.android.plugins.TabPrefs
import app.egpt.android.notify.EXTRA_PLUGIN
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

private enum class Tab(@StringRes val label: Int) {
    Notes(R.string.tab_notes), Links(R.string.tab_links), Chats(R.string.tab_chats), Settings(R.string.tab_settings)
}

/** The bottom bar, text only (NavigationBar is a fixed 80dp tall): 52dp plus the system inset. */
@Composable
private fun TabBar(items: @Composable RowScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.windowInsetsPadding(WindowInsets.navigationBars).fillMaxWidth().height(52.dp).selectableGroup(), content = items)
    }
}

@Composable
private fun RowScope.TabBarItem(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit) {
    Box(Modifier.weight(1f).fillMaxHeight().selectable(selected, onClick = onClick, role = Role.Tab), contentAlignment = Alignment.Center) {
        val pill = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
        val ink = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
        Box(Modifier.clip(RoundedCornerShape(16.dp)).background(pill).padding(horizontal = 14.dp, vertical = 6.dp)) {
            CompositionLocalProvider(LocalContentColor provides ink) {
                ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)) { label() }
            }
        }
    }
}

/** Detail screens on top of the tabs: "note:<id or empty>", "status:<node>", "phone", "page:<node>/<route>" (a page the node serves). */
class MainActivity : ComponentActivity() {
    private var vmRef: AppViewModel? = null
    private val mic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { vmRef?.micResult(it) }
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
        vm.micLauncher = { mic.launch(it) }
        queued.toList().forEach { it(vm) }
        queued.clear()
    }

    fun detach(vm: AppViewModel) {
        vm.chooserLauncher = null
        vm.micLauncher = null
        vmRef = null
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(Lang.wrap(base))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        app.egpt.android.ui.ThemeState.paintWindow(this)
        // Android 13+: the language may have been changed in the system's per-app settings; the pages then load again.
        if (Lang.syncFromSystem(this)) withVm { it.languageChanged() }
        val safe = CrashLog.safeMode(this)
        if (savedInstanceState == null) handleIntent(intent, safe)
        if (!safe) Notifications.ensureRunning(this)
        setContent {
            EgptTheme {
                Gate(this, safe)
            }
        }
    }

    override fun onStart() { super.onStart(); NotifyState.onStart(); vmRef?.cameToFront() }

    override fun onStop() { NotifyState.onStop(); super.onStop() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent, CrashLog.safeMode(this))
    }

    /** The app that sent the share, when Android says so. */
    private fun sourceApp(intent: Intent): String? {
        val ref = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_REFERRER, Uri::class.java) ?: referrer
        val pkg = ref?.takeIf { it.scheme == "android-app" }?.host?.takeIf { it != packageName } ?: return null
        return try { packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString() } catch (_: Exception) { pkg }
    }

    /** The text of a share: EXTRA_TEXT, and a link found elsewhere in the intent when EXTRA_TEXT has none. */
    private fun sharedText(intent: Intent, sharing: Boolean): String? {
        val own = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            ?: intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT)?.joinToString("\n")
        if (!sharing) return own
        val others = mutableListOf(
            intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getStringExtra(Intent.EXTRA_HTML_TEXT), intent.dataString
        )
        val clip = intent.clipData
        if (clip != null) for (i in 0 until clip.itemCount) {
            val item = clip.getItemAt(i)
            others.add(item.text?.toString())
            others.add(item.uri?.toString())
        }
        return ShareText.merge(own, others)
    }

    /**
     * Links go into today's Links note here, at once, not when the ViewModel is up: a crash screen, safe mode or an
     * activity closed before the gate opens cannot lose them. Returns how many were saved.
     */
    private fun recordLinks(urls: List<String>, source: String?, now: LocalDateTime): Int {
        if (urls.isEmpty()) return 0
        return try {
            NotesStore.get(this).edit(LinksLog.noteId(now.toLocalDate())) {
                LinksLog.appendAll(it, now.toLocalDate(), now.toLocalTime(), urls, source)
            }
            urls.size
        } catch (e: Exception) {
            Diag.error(this, "record links", e)
            0
        }
    }

    private fun handleIntent(intent: Intent, safe: Boolean) {
        // Reopening the task from Recents replays its first intent: not a new share.
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        val sharing = intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        val text = sharedText(intent, sharing)
        if (uris.isNotEmpty() || !text.isNullOrBlank()) {
            val source = sourceApp(intent)
            val prepared = text?.takeIf { it.isNotBlank() }?.let { ShareText.prepare(it) }
            val now = LocalDateTime.now()
            val logged = recordLinks(prepared?.urls.orEmpty(), source, now)
            val shown = prepared?.text ?: text
            if (!safe) withVm { it.receiveShare(Shared(shown, uris, source, logged, prepared?.urls.orEmpty(), now)) }
        }
        if (safe) return
        val chat = intent.getStringExtra(EXTRA_CHAT)
        val node = intent.getStringExtra(EXTRA_NODE)
        if (chat != null && node != null) withVm { it.openChatFromNotification(node, chat) }
        intent.getStringExtra(EXTRA_PLUGIN)?.takeIf { it.isNotBlank() }?.let { name -> withVm { it.pendingPlugin.value = name } }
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
    val context = LocalContext.current
    // The tab is a string: a built-in Tab name, or "plugin:<name>" for a plugin tab. The last one used is remembered.
    var tab by rememberSaveable {
        mutableStateOf(PluginLogic.validTab(TabPrefs.last(context), Tab.entries.map { it.name }, vm.plugins.value.map { it.name }, Tab.Notes.name))
    }
    val plugins by vm.plugins.collectAsState()
    val pluginsLoaded by vm.pluginsLoaded.collectAsState()
    val pendingPlugin by vm.pendingPlugin.collectAsState()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshPlugins() }
    LaunchedEffect(tab) { TabPrefs.save(context, tab) }
    LaunchedEffect(tab, plugins) {
        tab = PluginLogic.validTab(tab, Tab.entries.map { it.name }, plugins.map { it.name }, Tab.Notes.name)
    }
    LaunchedEffect(pendingPlugin, plugins, pluginsLoaded) {
        val want = pendingPlugin
        if (want != null && plugins.any { it.name == want }) { tab = PluginLogic.tabKey(want); vm.pendingPlugin.value = null }
        else if (want != null && pluginsLoaded) { vm.pendingPlugin.value = null }
    }
    val pluginName = PluginLogic.pluginOf(tab)
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    val saveHolder = rememberSaveableStateHolder()
    val snack = remember { SnackbarHostState() }
    val error by vm.error.collectAsState()
    val info by vm.info.collectAsState()
    val lastError by vm.lastError.collectAsState()
    val transfer by vm.transfer.collectAsState()

    LaunchedEffect(error) { error?.let { snack.showSnackbar(it); vm.clearMessages() } }
    LaunchedEffect(info) { info?.let { snack.showSnackbar(it); vm.clearMessages() } }
    val pendingChat by vm.pendingChat.collectAsState()
    LaunchedEffect(pendingChat) {
        val pc = pendingChat
        val node = pc?.let { vm.node(it.node) }
        if (pc != null && node != null) {
            vm.selectNode(node.id)
            vm.webHolder(node).navigateChat(pc.chat, pc.hit)
            vm.diaryBack.value = pc.chat.takeIf { pc.diary }
            tab = Tab.Chats.name
            detail = null
            vm.pendingChat.value = null
        }
    }
    val pendingList by vm.pendingList.collectAsState()
    LaunchedEffect(pendingList) {
        if (pendingList) {
            vm.diaryBack.value = null
            vm.showList()
            NodeBeings.listNode(vm.nodes.value)?.let { vm.webHolder(it).showList() }
            tab = Tab.Chats.name
            detail = null
            vm.pendingList.value = false
        }
    }
    val pendingDiary by vm.pendingDiary.collectAsState()
    LaunchedEffect(pendingDiary) {
        if (pendingDiary) {
            tab = Tab.Notes.name
            detail = "diary"
            vm.pendingDiary.value = false
        }
    }
    LaunchedEffect(Unit) {
        vm.intents.collect {
            try {
                if (it.getBooleanExtra(EXTRA_WINDOW, false) && (context as? Activity)?.isInMultiWindowMode == true) {
                    it.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
                }
                context.startActivity(it)
            } catch (e: Exception) { vm.error.value = context.getString(R.string.cannot_open, e.message) }
        }
    }
    BackHandler(enabled = detail != null) {
        detail = null
    }
    // Chats stays composed under the other tabs so its page is never rebuilt; hidden, it draws nothing and takes no input.
    val chatsUp = tab == Tab.Chats.name && detail == null && pluginName == null
    var chatHidesBar by remember { mutableStateOf(false) }

    ShareDialog(vm) { id -> tab = Tab.Notes.name; detail = "note:$id" }
    UpdateDialog(vm)

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            if (detail == null && !(chatsUp && chatHidesBar)) TabBar {
                Tab.entries.forEach {
                    TabBarItem(selected = tab == it.name, onClick = { vm.diaryBack.value = null; if (it == Tab.Chats) vm.showList(); tab = it.name }) { Text(stringResource(it.label), maxLines = 1) }
                }
                plugins.forEach { p ->
                    val key = PluginLogic.tabKey(p.name)
                    TabBarItem(selected = tab == key, onClick = { tab = key }) {
                        BadgedBox(badge = { if (p.pending > 0) Badge { Text("${p.pending}") } }) { Text(p.title, maxLines = 1) }
                    }
                }
            }
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()) {
            val d = detail
            if (tab != Tab.Settings.name || d != null) lastError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp))
            }
            transfer?.let { t ->
                Text(t.label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 12.dp), maxLines = 1)
                if (t.fraction >= 0f) LinearProgressIndicator(progress = { t.fraction }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Box(Modifier.weight(1f, fill = true).fillMaxWidth()) {
            Box(Modifier.fillMaxSize().zIndex(-1f).graphicsLayer { alpha = if (chatsUp) 1f else 0f }) {
                WebTab(vm, active = chatsUp) { chatHidesBar = it }
                if (!chatsUp) Box(Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
                })
            }
            Column(Modifier.fillMaxSize()) {
            when {
                d != null && SettingsRoute.statusNode(d) != null -> StatusScreen(vm, SettingsRoute.statusNode(d).orEmpty()) { detail = null }
                d == "phone" -> PhoneScreen(vm) { detail = null }
                // Saved, so a return from a line's chat finds the same day and scroll place.
                d == "diary" -> saveHolder.SaveableStateProvider("diary") { DiaryScreen(vm, { detail = "note:$it" }) { detail = null } }
                d != null && SettingsRoute.pageOf(d) != null -> {
                    val (node, route) = SettingsRoute.pageOf(d)!!
                    SettingsPage(vm, node, route) { detail = null }
                }
                d != null && d.startsWith("note:") -> NoteEditScreen(vm, d.removePrefix("note:").ifBlank { null }) { detail = null }
                pluginName != null -> androidx.compose.runtime.key(pluginName) { PluginTab(vm, pluginName) }
                tab == Tab.Notes.name -> saveHolder.SaveableStateProvider(Tab.Notes.name) {
                    NotesScreen(vm, { saveHolder.removeState("diary"); detail = "diary" }) { detail = "note:${it ?: ""}" }
                }
                tab == Tab.Links.name -> saveHolder.SaveableStateProvider(Tab.Links.name) { LinksScreen(vm) }
                tab == Tab.Chats.name -> {}
                else -> saveHolder.SaveableStateProvider("settings") {
                    SettingsScreen(vm, { detail = SettingsRoute.status(it) }, { detail = "phone" }) { node, route -> detail = SettingsRoute.page(node, route) }
                }
            }
            }
            }
        }
    }
}
