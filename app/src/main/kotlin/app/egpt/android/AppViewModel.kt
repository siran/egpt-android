package app.egpt.android

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Log
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.egpt.android.data.ApkVerify
import app.egpt.android.data.ChatCache
import app.egpt.android.data.Outbox
import app.egpt.android.data.NotesSync
import app.egpt.android.data.OutboxSender
import app.egpt.android.phone.PhoneNode
import app.egpt.android.phone.PhoneUpload
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import app.egpt.android.data.NotesStore
import app.egpt.android.data.Pairing
import app.egpt.android.data.PairingStore
import app.egpt.android.net.ChatInfo
import app.egpt.android.net.Conversation
import app.egpt.android.net.FileInfo
import app.egpt.android.net.Message
import app.egpt.android.net.NodeApi
import app.egpt.android.net.NodeStatus
import app.egpt.android.net.PeerRow
import app.egpt.android.net.UpdateInfo
import app.egpt.android.net.describeError
import app.egpt.android.net.fallbackUrl
import app.egpt.android.net.normalizeUrl
import app.egpt.android.notify.Diag
import app.egpt.android.notify.Notifications
import app.egpt.android.notify.Notifier
import app.egpt.android.notify.NotifyPrefs
import app.egpt.android.notify.NotifyState
import app.egpt.android.target.EgptNodeTarget
import app.egpt.android.target.Recipient
import app.egpt.android.target.Target
import app.egpt.android.ui.WebHolder
import app.egpt.android.ui.isWindowUrl
import app.egpt.android.ui.originOf
import app.egpt.android.ui.webStartUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    /** The node currently selected in the Chats tab (home by default). */
    val pairing: StateFlow<Pairing?> = _pairing

    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val info = MutableStateFlow<String?>(null)
    val lastError = MutableStateFlow<String?>(null)
    /** The URL pairing actually used, after probing a bare host. */
    val usedUrl = MutableStateFlow<String?>(null)

    val status = MutableStateFlow<NodeStatus?>(null)
    val chats = MutableStateFlow<List<ChatInfo>>(emptyList())
    val openChat = MutableStateFlow<ChatInfo?>(null)
    val messages = MutableStateFlow<List<Message>>(emptyList())
    val recipients = MutableStateFlow<List<Recipient>>(emptyList())

    private var chatJob: Job? = null

    private val reachPrefs by lazy { getApplication<Application>().getSharedPreferences("reach", android.content.Context.MODE_PRIVATE) }

    /** up is null until the first probe; lastSeen is persisted. */
    val reach = MutableStateFlow(emptyMap<String, Reach>())

    init { seed() }

    private fun seed() {
        reach.value = _nodes.value.associate { it.id to Reach(reach.value[it.id]?.up, reachPrefs.getLong("seen.${it.id}", 0)) }
    }

    /** Quick /app/status probe of every node in parallel; 401 counts as reachable. */
    fun probeNodes() {
        viewModelScope.launch {
            _nodes.value.forEach { n ->
                launch {
                    val up = NodeApi(n.url, null).probe()
                    val now = System.currentTimeMillis()
                    if (up) {
                        if (n.role.isBlank() || (n.guest && n.you.isBlank())) refreshIdentity(n)
                        if (!n.guest && (n.home || n.role.equals("operator", true)) && System.currentTimeMillis() - NotesSync.lastOkAt > 60_000) scheduleNotesSync(300)
                        reachPrefs.edit().putLong("seen.${n.id}", now).apply()
                        launch {
                            try { ChatCache.save(ctx, n.id, NodeApi(n.url, n.token).chats()) } catch (_: Exception) {}
                            try { OutboxSender.flush(ctx, n) } catch (_: Exception) {}
                            if (PhoneNode.isTarget(ctx, n)) try { PhoneUpload.flush(ctx) } catch (_: Exception) {}
                        }
                    }
                    reach.value = reach.value + (n.id to Reach(up, if (up) now else reachPrefs.getLong("seen.${n.id}", 0)))
                }
            }
        }
    }

    private fun nodeById(id: String?): Pairing? = if (id == null) _pairing.value else _nodes.value.firstOrNull { it.id == id }
    private fun apiFor(id: String?): NodeApi? = nodeById(id)?.let { NodeApi(it.url, it.token) }
    private fun api(): NodeApi? = apiFor(null)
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
        if (_pairing.value?.id == id) return
        closeChat()
        status.value = null
        chats.value = emptyList()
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
        info.value = "Saved to Notes. It is sent to $label when ${node.nodeName.ifBlank { "the node" }} answers."
        probeNodes()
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
                val s = NodeApi(n.url, n.token).status()
                val role = s.youRole.ifBlank { n.role.ifBlank { "operator" } }
                val you = s.youName.ifBlank { n.you }
                if (role != n.role || you != n.you) {
                    pairingStore.save(n.copy(role = role, you = you))
                    reload()
                }
            } catch (_: Exception) {
            }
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

    private val holders = HashMap<String, WebHolder>()

    /** One WebView per paired node, kept across tab switches; each is bound to its node's origin and token. */
    fun webHolder(node: Pairing): WebHolder {
        val url = webStartUrl(node.url)
        holders[node.id]?.takeIf { it.startUrl == url }?.let { return it }
        holders.remove(node.id)?.destroy()
        return WebHolder(getApplication(), this, viewModelScope, url, node.id).also { holders[node.id] = it }
    }

    private var window: WebHolder? = null

    /** The holder for a document window; kept here so rotation or resizing never reloads the page. */
    fun windowHolder(nodeId: String, url: String): WebHolder {
        window?.takeIf { it.startUrl == url }?.let { return it }
        window?.destroy()
        return WebHolder(getApplication(), this, viewModelScope, url, nodeId, exchangeFirst = false, allowOpenWindow = false)
            .also { window = it }
    }

    /** (node id, chat id) to show in the Chats tab, set by a notification tap or a share. */
    val pendingChat = MutableStateFlow<Pair<String, String>?>(null)

    /** Set by the hosting activity, which registers its result launcher before it is STARTED. */
    @Volatile var chooserLauncher: ((Intent) -> Unit)? = null
    @Volatile var chooserOwner: WebHolder? = null

    fun chooserResult(resultCode: Int, data: Intent?) {
        (chooserOwner ?: window)?.deliverChooserResult(resultCode, data)
    }

    fun openChatFromNotification(nodeId: String, chatId: String) {
        pendingChat.value = nodeId to chatId
        Notifier.cancelChat(ctx, "$nodeId|$chatId")
    }

    fun setViewing(nodeId: String, chatId: String?) {
        val id = chatId?.takeIf { it.isNotBlank() && it != "null" }
        NotifyState.viewing = id?.let { "$nodeId|$it" }
        if (id != null) Notifier.cancelChat(ctx, "$nodeId|$id")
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
        holders.values.forEach { it.destroy() }
        holders.clear()
    }

    fun unpair(id: String) {
        val p = node(id) ?: return
        closeChat()
        holders.remove(id)?.destroy()
        try {
            val cm = CookieManager.getInstance()
            cm.setCookie(webStartUrl(p.url), "egpt_app=; Max-Age=0; Path=/app")
            cm.flush()
        } catch (_: Exception) {
        }
        NotifyPrefs(ctx).clearNode(id)
        Diag.resetNode(ctx, id)
        pairingStore.remove(id)
        reload()
        status.value = null
        chats.value = emptyList()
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

    fun refreshStatus() = run {
        val api = api() ?: return@run
        status.value = api.status()
    }

    fun refreshChats() = run {
        val api = api() ?: return@run
        chats.value = api.chats().sortedByDescending { it.lastTs }
    }

    fun startChat(being: String, conversation: String? = null) = run {
        val api = api() ?: return@run
        enter(api, api.openChat(being, conversation))
    }

    val conversations = MutableStateFlow<List<Conversation>>(emptyList())

    fun loadConversations(nodeId: String?, being: String) = run {
        conversations.value = emptyList()
        val api = apiFor(nodeId) ?: return@run
        conversations.value = api.conversations(being)
    }

    fun enterChat(chat: ChatInfo) = run {
        val api = api() ?: return@run
        enter(api, chat)
    }

    private suspend fun enter(api: NodeApi, chat: ChatInfo) {
        chatJob?.cancel()
        messages.value = emptyList()
        openChat.value = chat
        val page = api.messages(chat.id, 0)
        merge(page.messages)
        chatJob = viewModelScope.launch {
            api.events(chat.id) { messages.value.maxOfOrNull { it.seq } ?: 0L }
                .catch { describeError(it).let { m -> error.value = m; lastError.value = m } }
                .collect { merge(listOf(it)) }
        }
    }

    private fun merge(incoming: List<Message>) {
        val byId = LinkedHashMap<String, Message>()
        (messages.value + incoming).forEach { byId[it.id.ifBlank { "seq-${it.seq}" }] = it }
        messages.value = byId.values.sortedBy { it.seq }
    }

    fun closeChat() {
        chatJob?.cancel()
        chatJob = null
        openChat.value = null
        messages.value = emptyList()
    }

    fun sendMessage(text: String) {
        val chat = openChat.value ?: return
        run {
            val api = api() ?: return@run
            merge(listOf(api.send(chat.id, text, UUID.randomUUID().toString())))
        }
    }

    fun loadRecipients(nodeId: String?) = run {
        recipients.value = emptyList()
        recipients.value = targetFor(nodeId)?.recipients() ?: emptyList()
    }

    fun sendNote(noteText: String, to: Recipient) = run {
        val t = targetFor(to.nodeId) ?: return@run
        t.sendNote(to, noteText)
        info.value = "Sent to ${to.label}"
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

    private suspend fun uploadUri(api: NodeApi, chatId: String, uri: Uri, caption: String) {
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
        if (size < 0) size = withContext(Dispatchers.IO) {
            cr.openInputStream(uri)?.use { s ->
                var n = 0L
                val b = ByteArray(65536)
                while (true) { val r = s.read(b); if (r < 0) break; n += r }
                n
            } ?: -1L
        }
        if (size > MAX_UPLOAD) throw IOException("$name is ${size / 1048576} MB; the node accepts at most 50 MB")
        val mime = cr.getType(uri) ?: "application/octet-stream"
        val report = progress("Uploading $name")
        transfer.value = Transfer("Uploading $name", 0f)
        try {
            val m = api.upload(
                chatId, name, mime, size, caption, UUID.randomUUID().toString(),
                { cr.openInputStream(uri) ?: throw IOException("Cannot read $name") }
            ) { report(it, size) }
            if (openChat.value?.id == chatId) merge(listOf(m))
        } finally {
            transfer.value = null
        }
    }

    fun attach(uri: Uri, caption: String) = run {
        val api = api() ?: return@run
        val chat = openChat.value ?: return@run
        uploadUri(api, chat.id, uri, caption)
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
        if (!(f.size > 0 && dest.exists() && dest.length() == f.size)) fetch(api, f.id, dest, "Downloading ${f.name}")
        view(dest, f.mime)
    }

    private fun view(file: File, mime: String) {
        val isApk = file.name.endsWith(".apk", true) || mime == APK_MIME
        if (isApk && !ctx.packageManager.canRequestPackageInstalls()) {
            intents.tryEmit(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
            )
            info.value = "Allow installs from this app, then tap the file again"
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

    suspend fun thumbnail(f: FileInfo): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val api = api() ?: return@withContext null
            if (f.size > 20L * 1048576) return@withContext null
            val file = File(ctx.cacheDir, "thumbs/${safe(_pairing.value?.id.orEmpty())}-${safe(f.id)}")
            if (!file.exists()) api.download(f.id, file) { _, _ -> }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 800) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (e: Exception) {
            null
        }
    }

    /** The node the offered update came from; the download uses the same one. */
    private var updateNodeId: String? = null
    val updateFrom = MutableStateFlow("")

    /** A newer candidate build the node offers; installed only when the user asks for it. */
    val candidate = MutableStateFlow<UpdateInfo?>(null)

    fun tryCandidate() { candidate.value?.let { update.value = it } }

    /** Asks the home node first; if it does not answer, the other operator nodes. Installs stable only. */
    fun checkUpdate() = run {
        val eligible = _nodes.value.filter { !it.guest }
        val home = eligible.firstOrNull { it.home } ?: eligible.firstOrNull()
        if (home == null) { info.value = "Updates come from operator nodes only, and none is paired"; return@run }
        val candidates = listOf(home) + eligible.filter { it.id != home.id && it.role.equals("operator", ignoreCase = true) }
        var lastError: Exception? = null
        for (n in candidates) {
            try {
                val (stable, cand) = NodeApi(n.url, n.token).updates()
                updateNodeId = n.id
                updateFrom.value = n.nodeName
                candidate.value = cand?.takeIf { it.versionCode > installedCode }
                when {
                    stable == null -> info.value = "${n.nodeName.ifBlank { "The node" }} offers no stable update"
                    stable.versionCode <= installedCode -> info.value = "Up to date ($installedName)"
                    else -> update.value = stable
                }
                return@run
            } catch (e: Exception) {
                lastError = e
                Log.w("egpt", "update check failed on ${n.nodeName}", e)
            }
        }
        throw lastError ?: IOException("No node to ask")
    }

    fun installUpdate(u: UpdateInfo) = run {
        val source = node(updateNodeId) ?: homeNode() ?: return@run
        update.value = null
        val dest = File(ctx.cacheDir, "updates/egpt-android-${u.versionCode}.apk")
        fetch(NodeApi(source.url, source.token), u.fileId, dest, "Downloading ${u.versionName}")
        val problem = withContext(Dispatchers.IO) { ApkVerify.check(ctx, dest) }
        if (problem != null) {
            dest.delete()
            error.value = "Update refused: $problem"
            return@run
        }
        view(dest, APK_MIME)
    }

    fun dismissUpdate() { update.value = null }

    fun share(s: Shared?) { shared.value = s }

    /** Send shared text or files to a being on the chosen node, then show that chat in the Chats tab. */
    fun sendShared(to: Recipient, s: Shared) = run {
        shared.value = null
        val api = apiFor(to.nodeId) ?: return@run
        val chat = if (to.kind == "person") api.openPerson(to.id) else api.openChat(to.id, to.conversation)
        val text = s.text.orEmpty()
        if (s.uris.isEmpty()) {
            if (text.isNotBlank()) api.send(chat.id, text, UUID.randomUUID().toString())
        } else {
            s.uris.forEachIndexed { i, u -> uploadUri(api, chat.id, u, if (i == 0) text else "") }
        }
        to.nodeId?.let { selectNode(it); pendingChat.value = it to chat.id }
    }

    fun newNoteFromShare(text: String): String {
        shared.value = null
        return notes.save(null, text)
    }

    // ---- linking the operator nodes to each other ----

    data class PeersState(val peers: List<PeerRow>, val error: String? = null)

    val peers = MutableStateFlow<Map<String, PeersState>>(emptyMap())
    val meshReport = MutableStateFlow<List<String>>(emptyList())

    private fun operatorNodes() = _nodes.value.filter { !it.guest }
    private fun nodeLabel(n: Pairing) = n.nodeName.ifBlank { n.url }

    private fun sameNode(url: String, name: String, n: Pairing): Boolean = try {
        originOf(url) == originOf(n.url) || (n.nodeName.isNotBlank() && name.equals(n.nodeName, ignoreCase = true))
    } catch (_: Exception) {
        name.equals(n.nodeName, ignoreCase = true)
    }

    fun refreshPeers() {
        viewModelScope.launch {
            operatorNodes().forEach { n ->
                launch {
                    val st = try {
                        PeersState(NodeApi(n.url, n.token).peers())
                    } catch (e: Exception) {
                        PeersState(emptyList(), if (e is app.egpt.android.net.ApiException && e.code == 404) "this node has no peer links yet" else describeError(e))
                    }
                    peers.value = peers.value + (n.id to st)
                }
            }
        }
    }

    /** `inviter` issues a code; `linker` dials the inviter with it. Returns null on success, else the reason. */
    private suspend fun tryLink(inviter: Pairing, linker: Pairing): String? = try {
        val inv = NodeApi(inviter.url, inviter.token).peersInvite()
        NodeApi(linker.url, linker.token).peersLink(inv.url.ifBlank { inviter.url }, inv.code)
        null
    } catch (e: Exception) {
        describeError(e)
    }

    /** A full mesh over the paired operator nodes. A pair is tried in one direction, then the other. */
    fun linkAll() = run {
        val ops = operatorNodes()
        if (ops.size < 2) { meshReport.value = listOf("Pair at least two operator nodes first."); return@run }
        val lists = kotlinx.coroutines.coroutineScope {
            ops.map { n -> async { n.id to runCatching { NodeApi(n.url, n.token).peers() } } }
                .map { it.await() }.toMap()
        }
        val report = mutableListOf<String>()
        for (i in ops.indices) for (j in i + 1 until ops.size) {
            val a = ops[i]
            val b = ops[j]
            val pair = "${nodeLabel(a)} \u2194 ${nodeLabel(b)}"
            val la = lists[a.id]?.getOrNull()
            val lb = lists[b.id]?.getOrNull()
            when {
                la == null -> { report += "$pair: failed, ${nodeLabel(a)} did not answer: ${describeError(lists[a.id]?.exceptionOrNull() ?: IOException("no answer"))}"; continue }
                lb == null -> { report += "$pair: failed, ${nodeLabel(b)} did not answer: ${describeError(lists[b.id]?.exceptionOrNull() ?: IOException("no answer"))}"; continue }
                la.any { sameNode(it.url, it.name, b) } || lb.any { sameNode(it.url, it.name, a) } -> { report += "$pair: already linked"; continue }
            }
            val first = tryLink(inviter = b, linker = a)
            if (first == null) { report += "$pair: linked (${nodeLabel(a)} dialled ${nodeLabel(b)})"; continue }
            val second = tryLink(inviter = a, linker = b)
            report += if (second == null) "$pair: linked (${nodeLabel(b)} dialled ${nodeLabel(a)})"
            else "$pair: failed. ${nodeLabel(a)} to ${nodeLabel(b)}: $first. ${nodeLabel(b)} to ${nodeLabel(a)}: $second"
        }
        meshReport.value = report
        refreshPeers()
    }

    /** Remove the link on both sides; each side is reported on its own. */
    fun unlinkPeer(nodeId: String, peer: PeerRow) = run {
        val a = node(nodeId) ?: return@run
        val b = operatorNodes().firstOrNull { it.id != a.id && sameNode(peer.url, peer.name, it) }
        val report = mutableListOf<String>()
        report += try {
            NodeApi(a.url, a.token).peersDelete(peer.name)
            "${nodeLabel(a)}: unlinked ${peer.name}"
        } catch (e: Exception) {
            "${nodeLabel(a)}: could not unlink: ${describeError(e)}"
        }
        if (b == null) {
            report += "${peer.name} is not one of your paired nodes; its side was not touched"
        } else {
            report += try {
                val api = NodeApi(b.url, b.token)
                val mine = api.peers().firstOrNull { sameNode(it.url, it.name, a) }
                if (mine == null) "${nodeLabel(b)}: no link to ${nodeLabel(a)} left"
                else { api.peersDelete(mine.name); "${nodeLabel(b)}: unlinked ${mine.name}" }
            } catch (e: Exception) {
                "${nodeLabel(b)}: could not unlink: ${describeError(e)}"
            }
        }
        meshReport.value = report
        refreshPeers()
    }

    private var syncJob: Job? = null

    /** Debounced sync of the notes with the home node. */
    fun scheduleNotesSync(afterMs: Long = 2000) {
        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            delay(afterMs)
            NotesSync.syncAll(ctx)
        }
    }

    init {
        viewModelScope.launch { notes.changes.collect { scheduleNotesSync() } }
        scheduleNotesSync(0)
    }

    private companion object {
        const val MAX_UPLOAD = 50L * 1048576
        const val APK_MIME = "application/vnd.android.package-archive"
    }
}

data class Transfer(val label: String, val fraction: Float)
data class Shared(val text: String?, val uris: List<Uri>)

const val EXTRA_WINDOW = "egpt_window"
const val EXTRA_WINDOW_NODE = "egpt_window_node"

data class Reach(val up: Boolean?, val lastSeen: Long)
