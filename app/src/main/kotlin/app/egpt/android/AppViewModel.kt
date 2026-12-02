package app.egpt.android

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import app.egpt.android.net.FileInfo
import app.egpt.android.net.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import java.io.IOException
import android.util.Log
import app.egpt.android.net.describeError
import app.egpt.android.net.normalizeUrl
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.egpt.android.data.NotesStore
import app.egpt.android.data.Pairing
import app.egpt.android.data.PairingStore
import app.egpt.android.net.ChatInfo
import app.egpt.android.notify.Diag
import app.egpt.android.notify.Notifications
import app.egpt.android.notify.Notifier
import app.egpt.android.notify.NotifyPrefs
import app.egpt.android.notify.NotifyState
import app.egpt.android.ui.WebHolder
import app.egpt.android.ui.isWindowUrl
import app.egpt.android.ui.originOf
import app.egpt.android.ui.webStartUrl
import app.egpt.android.net.Conversation
import app.egpt.android.net.Message
import app.egpt.android.net.NodeApi
import app.egpt.android.net.NodeStatus
import app.egpt.android.target.EgptNodeTarget
import app.egpt.android.target.Recipient
import app.egpt.android.target.Target
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val notes = NotesStore(File(app.filesDir, "notes.json"))
    private val pairingStore = PairingStore(app)

    private val _pairing = MutableStateFlow(pairingStore.load())
    val pairing: StateFlow<Pairing?> = _pairing

    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val info = MutableStateFlow<String?>(null)
    val lastError = MutableStateFlow<String?>(null)

    val status = MutableStateFlow<NodeStatus?>(null)
    val chats = MutableStateFlow<List<ChatInfo>>(emptyList())
    val openChat = MutableStateFlow<ChatInfo?>(null)
    val messages = MutableStateFlow<List<Message>>(emptyList())
    val recipients = MutableStateFlow<List<Recipient>>(emptyList())

    private var chatJob: Job? = null

    private fun api(): NodeApi? = _pairing.value?.let { NodeApi(it.url, it.token) }

    /** The only target in v0.1; others (web SI, local SI, peer node) would be added here. */
    fun target(): Target? = api()?.let { EgptNodeTarget(it, _pairing.value?.nodeName.orEmpty()) }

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

    fun clearMessages() { error.value = null; info.value = null }

    fun pair(url: String, code: String) = run {
        val clean = normalizeUrl(url)
        Log.i("egpt", "pairing with $clean")
        val device = Build.MODEL ?: "android"
        val r = NodeApi(clean, null).pair(code.trim(), device)
        val p = Pairing(clean, r.token, r.nodeName, r.nodeVersion, device)
        pairingStore.save(p)
        NotifyPrefs(ctx).reset()
        _pairing.value = p
    }

    private var web: WebHolder? = null

    /** One WebView per paired node, kept across tab switches. */
    fun webHolder(nodeUrl: String): WebHolder {
        val url = webStartUrl(nodeUrl)
        web?.takeIf { it.startUrl == url }?.let { return it }
        web?.destroy()
        return WebHolder(getApplication(), this, viewModelScope, url).also { web = it }
    }

    private var window: WebHolder? = null

    /** The holder for a document window; kept here so rotation or resizing never reloads the page. */
    fun windowHolder(url: String): WebHolder {
        window?.takeIf { it.startUrl == url }?.let { return it }
        window?.destroy()
        return WebHolder(getApplication(), this, viewModelScope, url, exchangeFirst = false, allowOpenWindow = false)
            .also { window = it }
    }

    val pendingChat = MutableStateFlow<String?>(null)

    /** Set by the hosting activity, which registers its result launcher before it is STARTED. */
    @Volatile var chooserLauncher: ((Intent) -> Unit)? = null

    fun chooserResult(resultCode: Int, data: Intent?) {
        (web ?: window)?.deliverChooserResult(resultCode, data)
    }

    fun openChatFromNotification(id: String) {
        pendingChat.value = id
        Notifier.cancelChat(ctx, id)
    }

    fun setViewing(chatId: String?) {
        val id = chatId?.takeIf { it.isNotBlank() && it != "null" }
        NotifyState.viewing = id
        if (id != null) Notifier.cancelChat(ctx, id)
    }

    fun openWindow(url: String) {
        val p = _pairing.value ?: return
        if (!isWindowUrl(url, originOf(p.url))) { error.value = "Blocked window URL"; return }
        intents.tryEmit(
            Intent(ctx, WindowActivity::class.java).setData(Uri.parse(url)).putExtra(EXTRA_WINDOW, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        )
    }

    override fun onCleared() {
        window?.destroy()
        web?.destroy()
        web = null
    }

    fun unpair() {
        closeChat()
        Notifications.setEnabled(ctx, false)
        NotifyPrefs(ctx).reset()
        Diag.resetCounters(ctx)
        web?.destroy()
        web = null
        android.webkit.CookieManager.getInstance().removeAllCookies(null)
        pairingStore.clear()
        File(ctx.cacheDir, "downloads").deleteRecursively()
        File(ctx.cacheDir, "thumbs").deleteRecursively()
        _pairing.value = null
        status.value = null
        chats.value = emptyList()
        recipients.value = emptyList()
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

    fun loadConversations(being: String) = run {
        conversations.value = emptyList()
        val api = api() ?: return@run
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

    fun loadRecipients() = run {
        recipients.value = target()?.recipients() ?: emptyList()
    }

    fun sendNote(noteText: String, to: Recipient) = run {
        val t = target() ?: return@run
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

    suspend fun uiSession(): List<String> = (api() ?: throw IOException("Not paired")).uiSession()

    fun openFileById(id: String, name: String, mime: String) = openFile(FileInfo(id, name, 0, mime))

    fun openFile(f: FileInfo) = run {
        val api = api() ?: return@run
        val dest = File(ctx.cacheDir, "downloads/${safe(f.id)}/${safe(f.name)}")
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
            val file = File(ctx.cacheDir, "thumbs/${safe(f.id)}")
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

    fun checkUpdate() = run {
        val api = api() ?: return@run
        val u = api.update()
        when {
            u == null -> info.value = "The node offers no update"
            u.versionCode <= installedCode -> info.value = "Up to date ($installedName)"
            else -> update.value = u
        }
    }

    fun installUpdate(u: UpdateInfo) = run {
        val api = api() ?: return@run
        update.value = null
        val dest = File(ctx.cacheDir, "updates/egpt-android-${u.versionCode}.apk")
        fetch(api, u.fileId, dest, "Downloading ${u.versionName}")
        view(dest, APK_MIME)
    }

    fun dismissUpdate() { update.value = null }

    fun share(s: Shared?) { shared.value = s }

    fun sendShared(to: Recipient, s: Shared) = run {
        shared.value = null
        val api = api() ?: return@run
        enter(api, api.openChat(to.id, to.conversation))
        val chatId = openChat.value?.id ?: return@run
        val text = s.text.orEmpty()
        if (s.uris.isEmpty()) {
            if (text.isNotBlank()) merge(listOf(api.send(chatId, text, UUID.randomUUID().toString())))
        } else {
            s.uris.forEachIndexed { i, u -> uploadUri(api, chatId, u, if (i == 0) text else "") }
        }
    }

    fun newNoteFromShare(text: String): String {
        shared.value = null
        return notes.save(null, text)
    }

    private companion object {
        const val MAX_UPLOAD = 50L * 1048576
        const val APK_MIME = "application/vnd.android.package-archive"
    }
}

data class Transfer(val label: String, val fraction: Float)
data class Shared(val text: String?, val uris: List<Uri>)

const val EXTRA_WINDOW = "egpt_window"
