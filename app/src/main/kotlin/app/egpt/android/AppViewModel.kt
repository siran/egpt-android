package app.egpt.android

import app.egpt.android.ui.UPDATE_ASK_MS
import android.os.SystemClock
import androidx.annotation.StringRes
import app.egpt.android.voice.VoiceWidgetProvider
import app.egpt.android.ui.Lang
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Log
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.egpt.android.data.ApkVerify
import app.egpt.android.media.PhotoOriginal
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import app.egpt.android.data.ChatCache
import app.egpt.android.data.Outbox
import app.egpt.android.data.NotesSync
import app.egpt.android.data.OutboxSender
import app.egpt.android.data.NOTES_CHAT
import app.egpt.android.data.VoiceItem
import app.egpt.android.data.VoiceStore
import app.egpt.android.phone.PhoneNode
import app.egpt.android.plugins.PluginHub
import app.egpt.android.plugins.PluginLogic
import app.egpt.android.phone.PhoneUpload
import kotlinx.coroutines.delay
import app.egpt.android.data.NotesStore
import app.egpt.android.data.Pairing
import app.egpt.android.data.PairingStore
import app.egpt.android.net.ChatInfo
import app.egpt.android.net.Conversation
import app.egpt.android.net.FileInfo
import app.egpt.android.net.Being
import app.egpt.android.net.NodeBeings
import app.egpt.android.net.NodeReads
import app.egpt.android.net.NodeApi
import app.egpt.android.net.NodeStatus
import app.egpt.android.net.ReachJudge
import app.egpt.android.net.UpdateInfo
import app.egpt.android.net.UploadBatch
import app.egpt.android.net.describeError
import app.egpt.android.net.fallbackUrl
import app.egpt.android.net.normalizeUrl
import app.egpt.android.notify.Diag
import app.egpt.android.links.LinkDisplay
import app.egpt.android.links.LinkGroup
import app.egpt.android.links.LinkNoteEdit
import app.egpt.android.links.LinkNoteTarget
import app.egpt.android.links.LinksLog
import app.egpt.android.notify.Notifications
import app.egpt.android.notify.Notifier
import app.egpt.android.notify.NotifyPrefs
import app.egpt.android.notify.NotifyState
import app.egpt.android.target.EgptNodeTarget
import app.egpt.android.share.GroupDest
import app.egpt.android.share.HandedFile
import app.egpt.android.share.ShareHandover
import app.egpt.android.share.ShareDests
import app.egpt.android.share.ShareNote
import app.egpt.android.share.ShareTo
import app.egpt.android.target.Recipient
import app.egpt.android.target.Target
import app.egpt.android.ui.WebHolder
import app.egpt.android.ui.isWindowUrl
import app.egpt.android.ui.originOf
import app.egpt.android.ui.webStartUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val notes = NotesStore.get(app)
    private val pairingStore = PairingStore(app)

    private val _nodes = MutableStateFlow(pairingStore.all())
    /** Every paired node; one is home. */
    val nodes: StateFlow<List<Pairing>> = _nodes

    private val _pairing = MutableStateFlow(pairingStore.home())
    /** The node selected last (home by default): what the other tabs use. */
    val pairing: StateFlow<Pairing?> = _pairing

    private val _chatNode = MutableStateFlow<String?>(null)
    /** The node whose page the Chats tab shows; null: the list node ([NodeBeings.listNode]). */
    val chatNode: StateFlow<String?> = _chatNode

    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val info = MutableStateFlow<String?>(null)
    val lastError = MutableStateFlow<String?>(null)
    /** The URL pairing actually used, after probing a bare host. */
    val usedUrl = MutableStateFlow<String?>(null)

    /** The status last asked for, with the node it is of. */
    val status = MutableStateFlow<Pair<String, NodeStatus>?>(null)
    val recipients = MutableStateFlow<List<Recipient>>(emptyList())

    private val reachPrefs by lazy { getApplication<Application>().getSharedPreferences("reach", android.content.Context.MODE_PRIVATE) }

    /** up is null until the first probe; lastSeen is persisted. */
    val reach = MutableStateFlow(emptyMap<String, Reach>())

    /** Each node's last known beings, persisted beside its lastSeen. */
    private val knownBeings = MutableStateFlow(emptyMap<String, List<Being>>())

    init { seed() }

    /** Plugin tabs of the home node; starts from the last list seen so the tabs are there at launch. */
    val plugins = MutableStateFlow(PluginHub.cached(app))
    /** True once the node has answered (or said it has none) since launch. */
    val pluginsLoaded = MutableStateFlow(false)
    /** A plugin tab asked for by a notification tap, shown as soon as the list has it. */
    val pendingPlugin = MutableStateFlow<String?>(null)
    private val pluginUrls = HashMap<String, String>()

    init { viewModelScope.launch { PluginHub.changes.collect { refreshPlugins() } } }

    private fun pluginNode(): Pairing? = homeNode()?.takeIf { !it.guest }

    /** Fetch the plugin list again (on resume and when the node says a plugin changed). Failures keep the old list. */
    fun refreshPlugins() {
        viewModelScope.launch {
            val n = pluginNode()
            if (n == null) { plugins.value = emptyList(); pluginsLoaded.value = true; return@launch }
            try {
                val list = NodeApi(n.url, n.token).plugins()
                PluginHub.saveList(ctx, list)
                list.forEach { PluginHub.record(ctx, n.id, it.name, it.title, it.pending, false) }
                pluginUrls.keys.retainAll(list.map { it.name }.toSet())
                plugins.value = list
                pluginsLoaded.value = true
            } catch (e: Exception) {
                Log.w("egpt", "plugins failed", e)
            }
        }
    }

    fun pluginBase(): String? = pluginNode()?.url

    /** The URL (with its temporary pass) to load for a plugin; [fresh] asks the node for a new pass. */
    suspend fun pluginUrl(name: String, fresh: Boolean): String {
        if (!fresh) pluginUrls[name]?.let { return it }
        val n = pluginNode() ?: throw IOException("No node with plugins")
        val full = PluginLogic.fullUrl(n.url, NodeApi(n.url, n.token).pluginOpen(name))
            ?: throw IOException("Invalid answer from the node")
        pluginUrls[name] = full
        return full
    }

    private fun seed() {
        reach.value = _nodes.value.associate { it.id to Reach(reach.value[it.id]?.up, reachPrefs.getLong("seen.${it.id}", 0)) }
        knownBeings.value = _nodes.value.associate { it.id to NodeBeings.decode(reachPrefs.getString("beings.${it.id}", null)) }
    }

    private val probing = HashSet<String>()
    private var returns = 0   // times the app came to the front: a probe that began before the last one is stale

    /** The app is in front again: forget any "down" from before and look now, not at the next tick. */
    fun cameToFront() {
        returns++
        reach.value = reach.value.mapValues { (_, r) -> r.copy(up = ReachJudge.onReturn(r.up)) }
        probeNodes()
    }

    /**
     * Quick /app/status probe of every node in parallel, the one check behind reach, [briefs] and the beings;
     * 401 counts as reachable. A failed probe is repeated after [ReachJudge.RETRY_DELAY_MS]; only two failures
     * in a row make a node down, and until then it keeps its earlier state. A node already being probed is left to that probe. Out of sight nothing is probed.
     */
    fun probeNodes() {
        if (!NotifyState.foreground) return
        viewModelScope.launch {
            _nodes.value.forEach { n ->
                if (!probing.add(n.id)) return@forEach
                val began = returns
                launch {
                    try {
                        val api = NodeApi(n.url, n.token)
                        var answer = api.probeStatus()
                        val first = answer.up
                        var retry: Boolean? = null
                        if (ReachJudge.retryNeeded(first)) {
                            delay(ReachJudge.RETRY_DELAY_MS)
                            answer = api.probeStatus()
                            retry = answer.up
                        }
                        if (node(n.id) == null) return@launch   // unpaired while asking
                        val up = ReachJudge.verdict(reach.value[n.id]?.up, first, retry, NotifyState.foreground && began == returns)
                        val now = System.currentTimeMillis()
                        if (up == true) {
                            if (!n.guest && (n.home || n.role.equals("operator", true)) && System.currentTimeMillis() - NotesSync.lastOkAt > 60_000) scheduleNotesSync(300)
                            reachPrefs.edit().putLong("seen.${n.id}", now).apply()
                            launch {
                                try { ChatCache.save(ctx, n.id, NodeApi(n.url, n.token).chats()) } catch (_: Exception) {}
                                try { OutboxSender.flush(ctx, n) } catch (_: Exception) {}
                                if (PhoneNode.isTarget(ctx, n)) try { PhoneUpload.flush(ctx) } catch (_: Exception) {}
                            }
                        }
                        reach.value = reach.value + (n.id to Reach(up, if (up == true) now else reachPrefs.getLong("seen.${n.id}", 0)))
                        answer.status?.let { heard(n.id, it) }
                    } finally {
                        probing.remove(n.id)
                        if (began != returns) probeNodes()
                    }
                }
            }
        }
    }

    /** What each reachable node last said about itself (version, health), for the Settings cards. */
    val briefs = MutableStateFlow(emptyMap<String, NodeBrief>())

    /** What a probe's status answer said of node [id]. */
    private fun heard(id: String, s: NodeStatus) {
        briefs.value = briefs.value + (id to NodeBrief(s.version, s.health))
        val beings = NodeBeings.afterProbe(knownBeings.value[id].orEmpty(), s)
        reachPrefs.edit().putString("beings.$id", NodeBeings.encode(beings)).apply()
        knownBeings.value = knownBeings.value + (id to beings)
        saveIdentity(id, s)
    }

    /** egptNative.nodeBeings() for a page of node [pageNode]. */
    fun nodeBeings(pageNode: String): String = NodeBeings.json(pageNode, _nodes.value, reach.value, knownBeings.value)

    private var openingChat = false

    /** The own chat with [handle] on node [nodeId], asked by a page of [pageNode]. */
    fun openBeing(pageNode: String, nodeId: String, handle: String) {
        viewModelScope.launch {
            val n = NodeBeings.target(pageNode, _nodes.value, nodeId, handle) ?: return@launch
            openThere(n) { NodeApi(n.url, n.token).openChat(handle).id }
        }
    }

    /** egptNative.openChat(): [chatId] of node [nodeId], or with none the chat on [conversation]. */
    fun openChat(pageNode: String, nodeId: String, chatId: String, conversation: String, hit: String? = null) {
        viewModelScope.launch {
            val n = NodeBeings.linked(pageNode, _nodes.value, nodeId) ?: return@launch
            if (chatId.isBlank() && conversation.isBlank()) return@launch
            openThere(n, hit) { chatId.ifBlank { NodeApi(n.url, n.token).openDoor(conversation).id } }
        }
    }

    /** One at a time; the node shown changes only once the chat opened. */
    private fun openThere(n: Pairing, hit: String? = null, fromNotes: Boolean = false, chat: suspend () -> String) {
        if (openingChat) return
        openingChat = true
        run {
            try {
                val id = chat()
                if (node(n.id) == null) return@run
                selectNode(n.id)
                pendingChat.value = OpenAt(n.id, id, hit, fromNotes)
            } finally {
                openingChat = false
            }
        }
    }

    /** egptNative.nodeRead(): status 0 and no body when refused. */
    suspend fun readNode(pageNode: String, nodeId: String, path: String): Pair<Int, String> {
        val n = NodeBeings.linked(pageNode, _nodes.value, nodeId)
        if (n == null || !NodeReads.allowedPath(path)) return 0 to ""
        return NodeApi(n.url, n.token).read(path)
    }

    /** egptNative.listNode(). */
    fun listNode(pageNode: String): String =
        if (NodeBeings.allowed(node(pageNode))) NodeBeings.listNode(_nodes.value)?.id.orEmpty() else ""

    /** egptNative.toList(). */
    fun toList(pageNode: String) {
        if (NodeBeings.allowed(node(pageNode))) toList()
    }

    /** The one Chats list is to be brought up (the activity does it). */
    val pendingList = MutableStateFlow(false)

    fun toList() { pendingList.value = true }

    /** The Chats tab goes back to the list node's page; the node selected for the other tabs stays. */
    fun showList() { _chatNode.value = null }

    /** The beings strip would read differently: the pages that may ask for it are told. */
    private fun beingsChanged() {
        val may = _nodes.value.filter { NodeBeings.allowed(it) }.map { it.id }.toSet()
        (holders.values + listOfNotNull(settingsWeb)).filter { it.nodeId in may }.forEach { it.beingsChanged() }
    }

    /** The phone's counter switch changed: every node's page draws its list again. */
    fun chatsCountChanged() = holders.values.forEach { it.countChanged() }

    /** The theme changed in Settings: every open page re-reads it, no reload. */
    fun themeChanged() {
        holders.values.forEach { it.themeChanged() }
        settingsWeb?.themeChanged()
        window?.themeChanged()
    }

    /** The language changed (Settings, or the system's per-app choice): every open page loads again in it, and what the system shows is renamed. */
    fun languageChanged() {
        holders.values.forEach { it.reload() }
        settingsWeb?.reload()
        window?.reload()
        try { Notifier.ensureChannels(ctx) } catch (_: Exception) {}
        try { VoiceWidgetProvider.refreshAll(ctx) } catch (_: Exception) {}
    }

    private fun str(@StringRes id: Int, vararg args: Any): String = Lang.str(ctx, id, *args)

    private fun nodeById(id: String?): Pairing? = if (id == null) _pairing.value else _nodes.value.firstOrNull { it.id == id }
    private fun apiFor(id: String?): NodeApi? = nodeById(id)?.let { NodeApi(it.url, it.token) }
    /** Client for the home node, which serves a note's images; null when unpaired. */
    fun imageApi(): NodeApi? = homeNode()?.let { NodeApi(it.url, it.token) }

    private fun homeNode(): Pairing? = _nodes.value.firstOrNull { it.home } ?: _nodes.value.firstOrNull()

    fun node(id: String?): Pairing? = if (id == null) null else _nodes.value.firstOrNull { it.id == id }

    fun targetFor(nodeId: String?): Target? =
        nodeById(nodeId)?.let { EgptNodeTarget(NodeApi(it.url, it.token), it.nodeName, it.id) }

    /** Reload the node list from storage and keep the selected node valid. */
    private fun reload(select: String? = null) {
        val list = pairingStore.all()
        _nodes.value = list
        val wanted = select ?: _pairing.value?.id
        _pairing.value = list.firstOrNull { it.id == wanted } ?: list.firstOrNull { it.home } ?: list.firstOrNull()
        seed()
    }

    fun selectNode(id: String) {
        _chatNode.value = id
        if (_pairing.value?.id == id) return
        status.value = null
        _pairing.value = _nodes.value.firstOrNull { it.id == id } ?: return
    }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            busy.value = true
            lastError.value = null
            try {
                block()
            } catch (e: Exception) {
                Log.w("egpt", "call failed", e)
                describeError(e).let { error.value = it; lastError.value = it }
            } finally {
                busy.value = false
            }
        }
    }

    /** What is typed in the offline composer, kept here so a node coming back never discards it. */
    val offlineDraft = MutableStateFlow("")
    val offlineActive = MutableStateFlow(false)

    fun queueOutbox(text: String, node: Pairing, chat: ChatInfo) {
        val label = chat.title.ifBlank { chat.being }
        notes.saveOutbox(text.trim(), Outbox(node.id, node.nodeName, chat.id, label, UUID.randomUUID().toString()))
        offlineDraft.value = ""
        info.value = str(R.string.saved_to_notes, label, node.nodeName.ifBlank { str(R.string.node_the) })
        probeNodes()
    }

    /** A line from the web page that could not be sent: kept as an outbox note (the same flush sends it); its client id, "" when not kept. */
    fun queueWebSend(nodeId: String, chatId: String, text: String): String {
        val node = node(nodeId) ?: return ""
        if (text.isBlank()) return ""
        val label = ChatCache.load(ctx, nodeId).firstOrNull { it.id == chatId }?.title.orEmpty().ifBlank { chatId }
        val nid = notes.saveOutbox(text.trim(), Outbox(node.id, node.nodeName, chatId, label, ""))
        probeNodes()
        return "ob-$nid"
    }

    fun leaveOffline() { offlineActive.value = false }

    fun clearMessages() { error.value = null; info.value = null }

    fun pair(url: String, code: String) = run {
        val first = normalizeUrl(url)
        val second = fallbackUrl(url)
        val clean = when {
            second == null -> first
            NodeApi(first, null).probe() -> first
            NodeApi(second, null).probe() -> second
            else -> throw IOException("Neither $first nor $second answered /app/status")
        }
        usedUrl.value = clean
        Log.i("egpt", "pairing with $clean")
        val device = Build.MODEL ?: "android"
        val r = NodeApi(clean, null).pair(code.trim(), device)
        val existing = pairingStore.all().firstOrNull { originOf(it.url) == originOf(clean) }
        val p = Pairing(
            clean, r.token, r.nodeName, r.nodeVersion, device, r.role,
            home = existing?.home ?: false, notify = existing?.notify ?: true,
            id = existing?.id ?: UUID.randomUUID().toString(), you = r.you
        )
        pairingStore.save(p)
        reload(select = p.id)
        refreshIdentity(p)
    }

    /** Learn the role and name the node gave this device (a guest sees only its own status). */
    private fun refreshIdentity(n: Pairing) {
        viewModelScope.launch {
            try {
                saveIdentity(n.id, NodeApi(n.url, n.token).status())
            } catch (_: Exception) {
            }
        }
    }

    private fun saveIdentity(id: String, s: NodeStatus) {
        val n = node(id) ?: return
        val role = s.youRole.ifBlank { n.role.ifBlank { "operator" } }
        val you = s.youName.ifBlank { n.you }
        if (role != n.role || you != n.you) {
            pairingStore.save(n.copy(role = role, you = you))
            reload()
        }
    }

    fun setHome(id: String) {
        pairingStore.setHome(id)
        reload()
    }

    fun setNodeNotify(id: String, on: Boolean) {
        pairingStore.setNotify(id, on)
        reload()
        if (NotifyPrefs(ctx).enabled) Notifications.start(ctx)
    }

    /** Least recently shown first: past [MAX_HOLDERS] the oldest other node's page is dropped (its WebView is made again when shown). */
    private val holders = LinkedHashMap<String, WebHolder>(8, 0.75f, true)

    /** One WebView per paired node (at most [MAX_HOLDERS]), kept across tab switches; each is bound to its node's origin and token. */
    fun webHolder(node: Pairing): WebHolder {
        val url = webStartUrl(node.url)
        holders[node.id]?.takeIf { it.startUrl == url }?.let { return it }
        holders.remove(node.id)?.destroy()
        val made = WebHolder(getApplication(), this, viewModelScope, url, node.id).also { holders[node.id] = it }
        while (holders.size > MAX_HOLDERS) {
            val list = NodeBeings.listNode(_nodes.value)?.id   // its page keeps its scroll and state
            val old = holders.keys.firstOrNull { it != node.id && it != list } ?: break
            holders.remove(old)?.destroy()
        }
        return made
    }

    private var settingsWeb: WebHolder? = null

    /** The web view for a node's Settings pages, apart from the Chats one so opening Settings never disturbs the chat list. */
    fun settingsHolder(node: Pairing): WebHolder {
        val url = webStartUrl(node.url)
        settingsWeb?.takeIf { it.startUrl == url && it.nodeId == node.id }?.let { return it }
        settingsWeb?.destroy()
        return WebHolder(getApplication(), this, viewModelScope, url, node.id).also { settingsWeb = it }
    }

    private var window: WebHolder? = null

    /** The holder for a document window; kept here so rotation or resizing never reloads the page. */
    fun windowHolder(nodeId: String, url: String): WebHolder {
        window?.takeIf { it.startUrl == url }?.let { return it }
        window?.destroy()
        return WebHolder(getApplication(), this, viewModelScope, url, nodeId, exchangeFirst = false, allowOpenWindow = false)
            .also { window = it }
    }

    /** The chat to show in the Chats tab, set by a notification tap, a share or a page. */
    val pendingChat = MutableStateFlow<OpenAt?>(null)

    /** The chat Notes opened (a diary line, a saved message), while Back there returns; then [pendingNotes] asks the activity to show Notes. */
    val notesBack = MutableStateFlow<String?>(null)
    val pendingNotes = MutableStateFlow(false)

    fun returnToNotes() {
        notesBack.value = null
        pendingNotes.value = true
    }

    /** Set by the hosting activity, which registers its result launcher before it is STARTED. */
    @Volatile var chooserLauncher: ((Intent) -> Unit)? = null
    @Volatile var chooserOwner: WebHolder? = null

    /** Same for the microphone permission prompt the web UI triggers. */
    @Volatile var micLauncher: ((String) -> Unit)? = null
    @Volatile var micOwner: WebHolder? = null

    fun micResult(granted: Boolean) { micOwner?.deliverMicResult(granted) }

    fun chooserResult(resultCode: Int, data: Intent?) {
        (chooserOwner ?: window)?.deliverChooserResult(resultCode, data)
    }

    fun openChatFromNotification(nodeId: String, chatId: String) {
        pendingChat.value = OpenAt(nodeId, chatId)
        Notifier.cancelChat(ctx, "$nodeId|$chatId")
    }

    fun setViewing(nodeId: String, chatId: String?) {
        val id = chatId?.takeIf { it.isNotBlank() && it != "null" }
        NotifyState.viewing = id?.let { "$nodeId|$it" }
        if (id != null) Notifier.cancelChat(ctx, "$nodeId|$id")
    }

    /** A call to [chatId] of this node (the chat's page asks): the call screen opens; it asks for the microphone itself. */
    fun startCall(nodeId: String, chatId: String, label: String, being: String, emoji: String, door: Boolean) {
        if (node(nodeId) == null || chatId.isBlank() || being.isBlank()) return
        intents.tryEmit(app.egpt.android.call.CallTarget(nodeId, chatId, label, being, emoji, door).into(Intent(ctx, app.egpt.android.call.CallActivity::class.java)))
    }

    fun openWindow(nodeId: String, url: String) {
        val p = node(nodeId) ?: return
        if (!isWindowUrl(url, originOf(p.url))) { error.value = "Blocked window URL"; return }
        intents.tryEmit(
            Intent(ctx, WindowActivity::class.java).setData(Uri.parse(url)).putExtra(EXTRA_WINDOW, true)
                .putExtra(EXTRA_WINDOW_NODE, nodeId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        )
    }

    override fun onCleared() {
        window?.destroy()
        settingsWeb?.destroy()
        holders.values.forEach { it.destroy() }
        holders.clear()
    }

    fun unpair(id: String) {
        val p = node(id) ?: return
        holders.remove(id)?.destroy()
        if (settingsWeb?.nodeId == id) { settingsWeb?.destroy(); settingsWeb = null }
        try {
            val cm = CookieManager.getInstance()
            cm.setCookie(webStartUrl(p.url), "egpt_app=; Max-Age=0; Path=/app")
            cm.flush()
        } catch (_: Exception) {
        }
        reachPrefs.edit().remove("seen.$id").remove("beings.$id").apply()
        briefs.value = briefs.value - id
        NotifyPrefs(ctx).clearNode(id)
        Diag.resetNode(ctx, id)
        pairingStore.remove(id)
        reload()
        status.value = null
        recipients.value = emptyList()
        if (_nodes.value.isEmpty()) {
            Notifications.setEnabled(ctx, false)
            NotifyPrefs(ctx).reset()
            File(ctx.cacheDir, "downloads").deleteRecursively()
            File(ctx.cacheDir, "thumbs").deleteRecursively()
        } else if (NotifyPrefs(ctx).enabled) {
            Notifications.start(ctx)
        }
    }

    fun refreshStatus(nodeId: String) = run {
        val api = apiFor(nodeId) ?: return@run
        status.value = nodeId to api.status()
    }

    /** The chats of node [nodeId], latest first; empty, with the error shown, when it does not answer. */
    suspend fun chatsOf(nodeId: String): List<ChatInfo> = try {
        apiFor(nodeId)?.chats()?.sortedByDescending { it.lastTs }.orEmpty()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        error.value = describeError(e)
        emptyList()
    }

    val conversations = MutableStateFlow<List<Conversation>>(emptyList())

    fun loadConversations(nodeId: String?, being: String) = run {
        conversations.value = emptyList()
        val api = apiFor(nodeId) ?: return@run
        conversations.value = api.conversations(being)
    }

    fun loadRecipients(nodeId: String?) = run {
        recipients.value = emptyList()
        recipients.value = targetFor(nodeId)?.recipients() ?: emptyList()
    }

    fun sendNote(noteText: String, to: Recipient) = run {
        val t = targetFor(to.nodeId) ?: return@run
        t.sendNote(to, noteText)
        info.value = str(R.string.sent_to, to.label)
    }

    // ---- files, share, updates ----

    private val ctx get() = getApplication<Application>()

    val transfer = MutableStateFlow<Transfer?>(null)
    val shared = MutableStateFlow<Shared?>(null)
    val update = MutableStateFlow<UpdateInfo?>(null)
    val intents = MutableSharedFlow<Intent>(extraBufferCapacity = 4)

    val installedCode: Long
        get() = PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0))
    val installedName: String
        get() = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()

    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "file" }

    private fun progress(label: String): (Long, Long) -> Unit {
        var last = -1
        return { done, total ->
            val pct = if (total > 0) (done * 100 / total).toInt() else -1
            if (pct != last) {
                last = pct
                transfer.value = Transfer(label, if (pct >= 0) pct / 100f else -1f)
            }
        }
    }

    /** A file to send: what it is called and weighs, and the Uri its bytes are read from (the original, with its location, when kept). */
    private class Outgoing(val name: String, val mime: String, val size: Long, val src: Uri)

    private suspend fun outgoing(uri: Uri): Outgoing {
        val cr = ctx.contentResolver
        var name = "file"
        var size = -1L
        cr.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (ni >= 0) c.getString(ni)?.let { name = it }
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
        // The original (with its location) may differ in length from the redacted copy: its size is counted from that very stream.
        var src = withContext(Dispatchers.IO) { PhotoOriginal.resolve(ctx, uri) }
        suspend fun count(u: Uri): Long = withContext(Dispatchers.IO) {
            cr.openInputStream(u)?.use { s ->
                var n = 0L
                val b = ByteArray(65536)
                while (true) { val r = s.read(b); if (r < 0) break; n += r }
                n
            } ?: -1L
        }
        val column = size
        if (src != uri) {
            size = try { count(src) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { -1L }
            if (size < 0) { src = uri; size = column }
        }
        if (size < 0) size = count(src)
        return Outgoing(name, cr.getType(uri) ?: "application/octet-stream", size, src)
    }

    private fun open(f: Outgoing) = ctx.contentResolver.openInputStream(f.src) ?: throw IOException(str(R.string.cannot_read, f.name))

    private suspend fun uploadUri(api: NodeApi, chatId: String, uri: Uri, caption: String, clientId: String, batch: UploadBatch?) {
        val f = outgoing(uri)
        val name = f.name
        val size = f.size
        if (size > MAX_UPLOAD) throw IOException(str(R.string.file_too_big, name, size / 1048576))
        val report = progress(str(R.string.uploading, name))
        transfer.value = Transfer(str(R.string.uploading, name), 0f)
        try {
            api.upload(
                chatId, name, f.mime, size, caption, clientId,
                { open(f) },
                batch = batch
            ) { report(it, size) }
        } finally {
            transfer.value = null
        }
    }

    private suspend fun fetch(api: NodeApi, fileId: String, dest: File, label: String) {
        val report = progress(label)
        transfer.value = Transfer(label, 0f)
        try { api.download(fileId, dest, report) } finally { transfer.value = null }
    }

    suspend fun uiSession(nodeId: String): List<String> =
        (apiFor(nodeId) ?: throw IOException("Node is no longer paired")).uiSession()

    fun openFileById(nodeId: String, id: String, name: String, mime: String) = openFile(FileInfo(id, name, 0, mime), nodeId)

    fun openFile(f: FileInfo, nodeId: String? = null) = run {
        val api = apiFor(nodeId) ?: return@run
        val owner = nodeById(nodeId)?.id.orEmpty()
        val dest = File(ctx.cacheDir, "downloads/${safe(owner)}/${safe(f.id)}/${safe(f.name)}")
        if (!(f.size > 0 && dest.exists() && dest.length() == f.size)) fetch(api, f.id, dest, str(R.string.downloading, f.name))
        view(dest, f.mime)
    }

    /** The saved timeline of [date], if the phone has one. */
    fun diaryCached(date: java.time.LocalDate): List<app.egpt.android.notes.DiaryItem>? = app.egpt.android.data.DiaryCache.load(ctx, date)

    /** The day's timeline from the home operator node, kept for offline; when it does not answer, the saved copy (not fresh). */
    suspend fun diaryTimeline(date: java.time.LocalDate): app.egpt.android.notes.DiaryResult {
        val n = homeNode()?.takeIf { !it.guest } ?: return app.egpt.android.notes.DiaryResult(diaryCached(date), false)
        return try {
            val raw = NodeApi(n.url, n.token).diary(date.toString(), app.egpt.android.notes.DiaryLogic.tzMinutes(date))
            val items = app.egpt.android.net.parseDiary(raw)
            app.egpt.android.data.DiaryCache.save(ctx, date, raw)
            app.egpt.android.notes.DiaryResult(items, true)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            app.egpt.android.notes.DiaryResult(diaryCached(date), false)
        }
    }

    /** The days of [month] with something in their timeline, as last heard. */
    fun diaryMonthCached(month: java.time.YearMonth): Set<java.time.LocalDate> = app.egpt.android.data.DiaryCache.loadMonth(ctx, month)

    /** The same, asked of the home operator node; when it does not answer (or is too old to), the saved copy. */
    suspend fun diaryMonth(month: java.time.YearMonth): Set<java.time.LocalDate> {
        val n = homeNode()?.takeIf { !it.guest } ?: return diaryMonthCached(month)
        return try {
            val raw = NodeApi(n.url, n.token).diaryMonth(month.toString(), java.time.ZoneId.systemDefault().id)
            val days = app.egpt.android.net.parseDiaryMonth(raw)
            app.egpt.android.data.DiaryCache.saveMonth(ctx, month, raw)
            days
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            diaryMonthCached(month)
        }
    }

    /** [chat] (an app chat's id, else a conversation) of node [n], at the message [hit] names; Back there returns to Notes. */
    private fun openFromNotes(n: Pairing, chat: String, hit: String?) = openThere(n, hit, fromNotes = true) {
        if (app.egpt.android.notes.DiaryLogic.isAppChat(chat)) chat else NodeApi(n.url, n.token).openDoor(chat).id
    }

    /** The chat a timeline line came from, at its message; the diary's are the home node's. */
    fun openDiaryChat(i: app.egpt.android.notes.DiaryItem) {
        openFromNotes(homeNode() ?: return, i.chatId ?: return, i.hit)
    }

    /** The conversation of a saved message, at it; false when there is none to open here. */
    fun openSaved(s: app.egpt.android.notes.Saved): Boolean {
        val n = app.egpt.android.notes.SavedLogic.nodeFor(s.ref, _nodes.value, { it.nodeName }, homeNode()) ?: return false
        openFromNotes(n, s.ref.conversation ?: s.ref.chat ?: return false, app.egpt.android.notes.SavedLogic.hit(s))
        return true
    }

    /** A timeline line's target: a link in the browser, a file downloaded from the home node and shown by the phone's viewer. */
    fun openDiaryItem(i: app.egpt.android.notes.DiaryItem) {
        val u = i.url ?: return
        if (i.kind == "link") { openUrl(u); return }
        val node = homeNode() ?: return
        openFile(FileInfo(Uri.decode(u.substringAfterLast('/')), i.title, 0, ""), node.id)
    }

    private fun view(file: File, mime: String) {
        val isApk = file.name.endsWith(".apk", true) || mime == APK_MIME
        if (isApk && !ctx.packageManager.canRequestPackageInstalls()) {
            intents.tryEmit(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
            )
            info.value = str(R.string.allow_installs)
            return
        }
        val type = when {
            isApk -> APK_MIME
            mime.isNotBlank() && mime != "application/octet-stream" -> mime
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        intents.tryEmit(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }

    /** The node the offered update came from; the download uses the same one. */
    private var updateNodeId: String? = null
    val updateFrom = MutableStateFlow("")

    /** A newer candidate build the node offers; installed only when the user asks for it. */
    val candidate = MutableStateFlow<UpdateInfo?>(null)

    fun tryCandidate() { candidate.value?.let { update.value = it } }

    /** When (SystemClock.elapsedRealtime) a node last answered that there is nothing newer; null when the last ask did not. */
    val upToDateAt = MutableStateFlow<Long?>(null)
    val stableOffer = MutableStateFlow<UpdateInfo?>(null)
    private var updateAskedAt: Long? = null

    /** Installs stable only. [quiet] is Settings asking by itself: at most once a minute, and nothing is said. */
    fun checkUpdate(quiet: Boolean = false) {
        if (!quiet) { run { askForUpdate(quiet = false) }; return }
        if (updateAskedAt?.let { SystemClock.elapsedRealtime() - it < UPDATE_ASK_MS } == true) return
        viewModelScope.launch {
            try { askForUpdate(quiet = true) } catch (e: Exception) { Log.w("egpt", "update check failed", e) }
        }
    }

    /** Asks the home node first; if it does not answer, the other operator nodes. */
    private suspend fun askForUpdate(quiet: Boolean) {
        val eligible = _nodes.value.filter { !it.guest }
        val home = eligible.firstOrNull { it.home } ?: eligible.firstOrNull()
        if (home == null) { if (!quiet) info.value = str(R.string.updates_operator_only); return }
        updateAskedAt = SystemClock.elapsedRealtime()
        val candidates = listOf(home) + eligible.filter { it.id != home.id && it.role.equals("operator", ignoreCase = true) }
        var lastError: Exception? = null
        for (n in candidates) {
            try {
                val (stable, cand) = NodeApi(n.url, n.token).updates()
                updateNodeId = n.id
                updateFrom.value = n.nodeName
                candidate.value = cand?.takeIf { it.versionCode > installedCode }
                stableOffer.value = stable?.takeIf { it.versionCode > installedCode }
                upToDateAt.value = if (stable != null && stable.versionCode <= installedCode) SystemClock.elapsedRealtime() else null
                if (!quiet) when {
                    stable == null -> info.value = str(R.string.no_stable_update, n.nodeName.ifBlank { str(R.string.node_the_cap) })
                    stable.versionCode <= installedCode -> info.value = str(R.string.up_to_date, installedName)
                    else -> update.value = stable
                }
                return
            } catch (e: Exception) {
                lastError = e
                Log.w("egpt", "update check failed on ${n.nodeName}", e)
            }
        }
        upToDateAt.value = null
        throw lastError ?: IOException("No node to ask")
    }

    fun installUpdate(u: UpdateInfo) = run {
        val source = node(updateNodeId) ?: homeNode() ?: return@run
        update.value = null
        val dest = File(ctx.cacheDir, "updates/egpt-android-${u.versionCode}.apk")
        fetch(NodeApi(source.url, source.token), u.fileId, dest, str(R.string.downloading, u.versionName))
        val problem = withContext(Dispatchers.IO) { ApkVerify.check(ctx, dest) }
        if (problem != null) {
            dest.delete()
            error.value = str(R.string.update_refused, problem)
            return@run
        }
        view(dest, APK_MIME)
    }

    fun dismissUpdate() { update.value = null }

    /** The share dialog's step and note: here, so a rotation, leaving the app or a failed send keeps them. */
    var shareDraft by mutableStateOf(ShareDraft())
        private set

    fun share(s: Shared?) {
        if (s !== shared.value) shareDraft = ShareDraft()
        shared.value = s
    }

    /** A share from another app. Its links were cleaned and written to Links by the activity before this runs. */
    fun receiveShare(s: Shared) = share(s)

    /** Adds [note] under the links this share wrote to today's Links note; a blank note changes nothing, and nothing is written when it is already there. */
    fun saveLinkNote(s: Shared, note: String) {
        val at = s.at ?: return
        if (s.logged <= 0 || note.isBlank()) return
        try {
            val id = LinksLog.noteId(at.toLocalDate())
            val cur = notes.get(id)?.text
            fun withNote(body: String?) = s.urls.fold(body.orEmpty()) { b, u -> LinksLog.setNote(b, at.toLocalTime(), u, note) }
            if (cur != null && withNote(cur) == cur) return
            notes.edit(id) { body -> withNote(body) }
        } catch (e: Exception) {
            Diag.error(ctx, "save link note", e)
        }
    }

    /** The entry of [url] (a cleaned address) that [setLinkNote] would write to, with its current note; null when no links note holds it. */
    fun linkNoteTarget(url: String): LinkNoteTarget? =
        LinkNoteEdit.target(notes.notes.value.filter { LinksLog.isLinksNote(it.id) }.map { it.id to it.text }, url)

    /** Sets, changes or (blank [text]) removes the note of the link [url] in every links note that holds its line. */
    fun setLinkNote(url: String, text: String) {
        val t = linkNoteTarget(url) ?: return
        try {
            for (id in t.noteIds) {
                val cur = notes.get(id)?.text ?: continue
                if (LinksLog.setNote(cur, t.time, t.url, text) == cur) continue
                notes.edit(id) { body -> if (body == null) "" else LinksLog.setNote(body, t.time, t.url, text) }
            }
        } catch (e: Exception) {
            Diag.error(ctx, "set link note", e)
        }
    }

    fun copyText(text: String) {
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("link", text))
        info.value = str(R.string.copied)
    }

    /** A saved link to a being or a group, its note filled in: straight to the destinations. */
    fun sendLink(g: LinkGroup) {
        share(Shared(g.url, emptyList()))
        shareDraft.note = LinkDisplay.note(g)
        shareDraft.direct = true
        shareDraft.picking = true
    }

    /** Android's chooser with the text; eGPT itself is left out of it. */
    fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        val chooser = Intent.createChooser(send, null)
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(ctx, MainActivity::class.java)))
        intents.tryEmit(chooser)
    }

    fun openUrl(url: String) { intents.tryEmit(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }

    /** The destinations step 1 of a share offers, filled node by node by [loadShareTargets]. */
    val shareGroups = MutableStateFlow<List<GroupDest>>(emptyList())
    val shareOwns = MutableStateFlow<List<Recipient>>(emptyList())
    val shareRecents = MutableStateFlow<List<String>>(emptyList())
    private val sharePrefs by lazy { ctx.getSharedPreferences("share", android.content.Context.MODE_PRIVATE) }

    fun loadShareTargets() = run {
        shareRecents.value = ShareDests.decode(sharePrefs.getString("recent", null))
        shareGroups.value = emptyList()
        shareOwns.value = emptyList()
        for (n in _nodes.value) {
            val api = NodeApi(n.url, n.token)
            try {
                shareOwns.value = shareOwns.value + EgptNodeTarget(api, n.nodeName, n.id).recipients()
            } catch (e: Exception) { Log.w("egpt", "share beings of ${n.id}", e) }
            // Guest devices get 403 here: they have no groups to offer.
            try {
                shareGroups.value = shareGroups.value + api.allConversations().map {
                    GroupDest(n.id, n.nodeName.ifBlank { n.url }, it.conversation, it.title, it.surface, it.beings, it.lastTs)
                }
            } catch (e: Exception) { Log.w("egpt", "share groups of ${n.id}", e) }
        }
    }

    fun rememberShareDest(key: String) {
        shareRecents.value = ShareDests.push(ShareDests.decode(sharePrefs.getString("recent", null)), key)
        sharePrefs.edit().putString("recent", ShareDests.encode(shareRecents.value)).apply()
    }

    /** Posts the share's text or files into chat [chatId]; [handle] (a being of a group) is put in front of the text or caption. */
    private suspend fun postShared(api: NodeApi, chatId: String, s: Shared, note: String, seed: String, handle: String?) {
        val text = s.text.orEmpty()
        val message = ShareDests.message(handle, note, text)
        if (s.uris.isEmpty()) {
            if (text.isNotBlank() || note.isNotBlank()) api.send(chatId, message, ShareDests.clientId(seed, chatId, "text"))
        } else {
            val captions = ShareDests.captions(s.uris.size, message)
            val batch = ShareDests.clientId(seed, chatId, "batch")
            s.uris.forEachIndexed { i, u ->
                uploadUri(
                    api, chatId, u, captions[i], ShareDests.clientId(seed, chatId, "$i"),
                    if (s.uris.size > 1) UploadBatch(batch, s.uris.size, i) else null
                )
            }
        }
    }

    /**
     * Opens chat [chatId] and gives the share to its page, which shows it from the phone's copy and uploads it in its own
     * queue, under the ids the app would use. When the page does not take it, the app sends it itself.
     */
    private suspend fun deliverShared(nodeId: String?, api: NodeApi, chatId: String, s: Shared, note: String, seed: String, handle: String?) {
        val n = nodeById(nodeId)
        if (n != null) {
            selectNode(n.id)
            pendingChat.value = OpenAt(n.id, chatId)
            if (handOver(webHolder(n), chatId, s, note, seed, handle)) return
        }
        postShared(api, chatId, s, note, seed, handle)
    }

    private suspend fun handOver(page: WebHolder, chatId: String, s: Shared, note: String, seed: String, handle: String?): Boolean {
        val text = s.text.orEmpty()
        val message = ShareDests.message(handle, note, text)
        val items = JSONArray()
        val files = mutableListOf<HandedFile>()
        if (s.uris.isEmpty()) {
            if (text.isBlank() && note.isBlank()) return false
            items.put(JSONObject().put("id", ShareDests.clientId(seed, chatId, "text")).put("text", message))
        } else {
            val captions = ShareDests.captions(s.uris.size, message)
            val batch = ShareDests.clientId(seed, chatId, "batch")
            s.uris.forEachIndexed { i, u ->
                val f = outgoing(u)
                // Too big: not copied into the page; the app's own send says so.
                if (f.size < 0 || f.size > MAX_UPLOAD) return false
                val file = HandedFile(UUID.randomUUID().toString(), f.name, f.mime, f.size) { open(f) }
                files.add(file)
                val item = JSONObject().put("id", ShareDests.clientId(seed, chatId, "$i")).put("text", captions[i])
                    .put("key", file.key).put("name", file.name).put("type", file.mime).put("size", file.size)
                if (s.uris.size > 1) item.put("batch", JSONObject().put("id", batch).put("count", s.uris.size).put("index", i))
                items.put(item)
            }
        }
        val share = ShareHandover(UUID.randomUUID().toString(), files)
        return page.handOver(chatId, JSONObject().put("id", share.id).put("items", items).toString(), share)
    }

    /** Closes the dialog and sends; a send that fails brings the share back with its note and destination. */
    private fun sending(s: Shared, post: suspend (ShareDraft) -> Unit) {
        if (shared.value !== s) return
        val draft = shareDraft
        draft.failed = null
        shared.value = null
        run {
            try {
                post(draft)
            } catch (e: Exception) {
                if (shared.value == null) {
                    draft.failed = describeError(e)
                    shareDraft = draft
                    shared.value = s
                }
                throw e
            }
        }
    }

    /** Send shared text or files to a being on the chosen node, and show that chat in the Chats tab. */
    fun sendShared(to: Recipient, s: Shared) = sending(s) { draft ->
        rememberShareDest(ShareDests.ownKey(to))
        val api = apiFor(to.nodeId) ?: return@sending
        val chat = if (to.kind == "person") api.openPerson(to.id) else api.openChat(to.id, to.conversation)
        deliverShared(to.nodeId, api, chat.id, s, draft.note, draft.seed, to.id.takeIf { to.kind != "person" })
    }

    /** Post a share into a group; with [handle] through that being's door, addressed to it, else to the group alone. */
    fun sendToGroup(g: GroupDest, handle: String?, s: Shared) = sending(s) { draft ->
        rememberShareDest(ShareDests.groupKey(g))
        val api = apiFor(g.nodeId) ?: return@sending
        val chat = if (handle != null) api.openChat(handle, g.conversation) else api.openDoor(g.conversation)
        deliverShared(g.nodeId, api, chat.id, s, draft.note, draft.seed, handle)
    }

    /**
     * A share of files saved as one new note, posted to no chat. The files are copied into the outbox's storage while the
     * share's read grant lasts; the note is on the phone at once, and each file is attached when the home node answers.
     */
    fun saveShareNote(s: Shared) {
        val draft = shareDraft
        if (shared.value !== s || draft.saving) return
        val node = NotesSync.syncNodes(ctx).firstOrNull() ?: return
        draft.saving = true
        draft.failed = null
        viewModelScope.launch {
            val copies = mutableListOf<File>()
            try {
                val files = s.uris.map { uri ->
                    val f = outgoing(uri)
                    fun checkSize(size: Long) { if (size > MAX_UPLOAD) throw IOException(str(R.string.file_too_big, f.name, size / 1048576)) }
                    checkSize(f.size)
                    val copy = File.createTempFile("share", null, ctx.cacheDir).also { copies.add(it) }
                    withContext(Dispatchers.IO) { open(f).use { input -> copy.outputStream().use { input.copyTo(it) } } }
                    checkSize(copy.length())
                    f
                }
                val names = ShareNote.names(files.map { it.name to it.mime })
                val fallback = if (files.all { it.mime.startsWith("image/") }) R.plurals.note_photos else R.plurals.note_files
                val id = notes.save(null, ShareNote.body(draft.note, s.text.orEmpty(), ctx.resources.getQuantityString(fallback, files.size)))
                val now = System.currentTimeMillis()
                files.forEachIndexed { i, f ->
                    VoiceStore.enqueue(ctx, copies[i], noteFile(node, id, names[i], f.mime, now + i))
                }
                if (shared.value === s) share(null)
                info.value = str(R.string.share_note_saved)
                launch { try { OutboxSender.flush(ctx, node) } catch (e: Exception) { Diag.log(ctx, "share note: ${e.message}") } }
            } catch (e: Exception) {
                Log.w("egpt", "save share as note", e)
                draft.failed = describeError(e)
            } finally {
                draft.saving = false
                copies.forEach { it.delete() }
            }
        }
    }

    private fun noteFile(node: Pairing, noteId: String, name: String, mime: String, createdAt: Long) = VoiceItem(
        node.id, NOTES_CHAT, str(R.string.tab_notes), UUID.randomUUID().toString(), mime, createdAt,
        node.nodeName, noteId = noteId, name = name
    )

    /** A photo just taken for a note: kept in the outbox until the home node takes it, so none is lost offline. */
    fun attachPhoto(noteId: String, photo: File) {
        val node = NotesSync.syncNodes(ctx).firstOrNull() ?: return
        val item = noteFile(node, noteId, photo.name, "image/jpeg", System.currentTimeMillis())
        VoiceStore.enqueue(ctx, photo, item)
        viewModelScope.launch {
            try { OutboxSender.flush(ctx, node) } catch (e: Exception) { Diag.log(ctx, "note photo: ${e.message}") }
            if (VoiceStore.isPending(ctx, item.clientId)) info.value = str(R.string.camera_note_waiting)
        }
    }

    fun newNoteFromShare(text: String): String {
        shared.value = null
        return notes.save(null, text)
    }

    private var syncJob: Job? = null

    /** Debounced sync of the notes with the home node. */
    fun scheduleNotesSync(afterMs: Long = 2000) {
        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            delay(afterMs)
            // Only the wait is cancelled by a newer edit; a sync under way finishes (it holds the lock, so the next one follows it),
            // and a failure in it is logged, not thrown into the scope.
            withContext(NonCancellable) {
                try { NotesSync.syncAll(ctx) } catch (e: Exception) { app.egpt.android.notify.Diag.log(ctx, "notes sync: ${e.javaClass.simpleName} ${e.message}") }
            }
        }
    }

    init {
        viewModelScope.launch { notes.changes.collect { scheduleNotesSync() } }
        scheduleNotesSync(0)
    }

    init {
        viewModelScope.launch {
            combine(_nodes, reach, knownBeings) { n, r, b -> NodeBeings.changeKey(n, r, b) }
                .distinctUntilChanged().drop(1).collect { beingsChanged() }
        }
    }

    private companion object {
        const val MAX_HOLDERS = 3
        const val MAX_UPLOAD = 50L * 1048576
        const val APK_MIME = "application/vnd.android.package-archive"
    }
}

/** A chat of a node to show, at the message [hit] names when there is one. */
data class OpenAt(val node: String, val chat: String, val hit: String? = null, val fromNotes: Boolean = false)

/** Where the share dialog is for one share, and what was written in it. */
class ShareDraft {
    val seed = UUID.randomUUID().toString()
    /** Begun at the destinations ([AppViewModel.sendLink]): leaving them ends the share. */
    var direct = false
    var picking by mutableStateOf(false)
    var group by mutableStateOf<GroupDest?>(null)
    var to by mutableStateOf<ShareTo?>(null)
    var note by mutableStateOf("")
    var failed by mutableStateOf<String?>(null)
    /** The files of a share are being copied into a note. */
    var saving by mutableStateOf(false)
}

data class Transfer(val label: String, val fraction: Float)
/** [logged] is how many of its links were saved to the Links note. */
/** [urls] and [at] say which Links entries this share wrote, so a note typed in the dialog can be added to them. */
data class Shared(
    val text: String?, val uris: List<Uri>, val source: String? = null, val logged: Int = 0,
    val urls: List<String> = emptyList(), val at: java.time.LocalDateTime? = null
)

const val EXTRA_WINDOW = "egpt_window"
const val EXTRA_WINDOW_NODE = "egpt_window_node"

data class Reach(val up: Boolean?, val lastSeen: Long)

/** A node's version and health map, as its /app/status gave them. */
data class NodeBrief(val version: String, val health: Map<String, String>)
