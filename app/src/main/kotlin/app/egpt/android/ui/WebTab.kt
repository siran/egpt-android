package app.egpt.android.ui

import app.egpt.android.R
import androidx.compose.ui.res.stringResource
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import android.speech.tts.TextToSpeech
import java.util.Locale
import android.speech.tts.UtteranceProgressListener
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.compose.ui.layout.onSizeChanged
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import app.egpt.android.media.PhotoOriginal
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.egpt.android.AppViewModel
import app.egpt.android.net.ApiException
import app.egpt.android.net.NodeBeings
import app.egpt.android.net.NodeReads
import app.egpt.android.net.ReadSlots
import app.egpt.android.notify.Diag
import app.egpt.android.notify.NotifyState
import app.egpt.android.share.ShareHandover
import app.egpt.android.net.describeError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import kotlin.coroutines.resume

private fun portOf(u: URI) = if (u.port != -1) u.port else if (u.scheme.equals("https", true)) 443 else 80

fun originOf(url: String): String {
    val u = URI(url.trim())
    return "${u.scheme}://${u.host}" + if (u.port != -1) ":${u.port}" else ""
}

/** Same scheme, host and port (default ports equal). */
fun sameOrigin(a: String, b: String): Boolean = try {
    val x = URI(a)
    val y = URI(b)
    x.scheme.equals(y.scheme, true) && x.host.equals(y.host, true) && portOf(x) == portOf(y)
} catch (e: Exception) {
    false
}

fun webStartUrl(nodeUrl: String) = nodeUrl.trim().trimEnd('/') + "/app/ui/"

/** True only for URLs on the node's origin under /app/. */
fun insideNode(url: String, origin: String): Boolean = try {
    val u = URI(url)
    val o = URI(origin)
    val path = u.path.orEmpty()
    u.scheme.equals(o.scheme, true) && u.host.equals(o.host, true) && portOf(u) == portOf(o) &&
        (path == "/app" || path.startsWith("/app/"))
} catch (e: Exception) {
    false
}

/** The pages' own reading aloud and audio: a call stops them and none starts while it lasts (the app's voice is the call's). */
object PageSpeech {
    private val bridges: MutableSet<NativeBridge> = java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(java.util.WeakHashMap<NativeBridge, Boolean>()))

    fun add(b: NativeBridge) { bridges.add(b) }

    fun haltAll() { synchronized(bridges) { bridges.toList() }.forEach { it.haltForCall() } }
}

/** The only object exposed to page JS; every call re-checks the page's origin. */
open class NativeBridge(
    protected val vm: AppViewModel,
    protected val nodeId: String,
    protected val origin: String,
    private val renew: () -> Unit,
    private val appContext: Context,
    protected val evalJs: (String) -> Unit
) {
    @Volatile var pageUrl: String = ""
    /** The page shows an open chat: its address and what it last said ([viewing]) must agree, so a missed one shows the tab bar. */
    val chatOpen = MutableStateFlow(false)
    private val open = ChatOnPage()
    fun addressed(url: String) { chatOpen.value = open.addressed(url) }
    fun loading(url: String) { chatOpen.value = open.loading(url); barSaid.value = false; barShown.value = false }
    /** The app's tab bar for this page to draw ([pageBarJson]); "" on a page that is not offered it. */
    @Volatile var bar: String = ""
    /** The page draws the bar ([barInPage]), and it is on screen ([barShown]): until it loads again. */
    val barSaid = MutableStateFlow(false)
    val barShown = MutableStateFlow(false)
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pending: Triple<String, String, Locale?>? = null
    private var current: String? = null   // token of the speech now going
    private var lastId: String? = null    // utterance id of its last chunk

    init { PageSpeech.add(this) }

    protected fun onNode() = insideNode(pageUrl, origin)

    /** The share this page is being offered (WebHolder.handOver): only its files can be read, only here. */
    @Volatile var handover: ShareHandover? = null

    /** The next bytes of a shared file, base64; "" when there are no more. */
    @JavascriptInterface
    fun sharedChunk(key: String): String = if (onNode()) handover?.chunk(key).orEmpty() else ""

    /** The page has read and stored share [id]. True: it is the page's to send now, and the app will not. */
    @JavascriptInterface
    fun sharedClaim(id: String): Boolean = onNode() && handover?.takeIf { it.id == id }?.claim() == true

    /** The page cannot take share [id]: the app sends it. */
    @JavascriptInterface
    fun sharedRefused(id: String) {
        if (onNode()) handover?.takeIf { it.id == id }?.refuse()
    }

    /** A call starts: what the page reads or plays stops. */
    @Synchronized
    fun haltForCall() {
        pending = null
        current = null
        try { tts?.stop() } catch (_: Exception) {}
        evalJs("try{window.speechSynthesis&&window.speechSynthesis.cancel();document.querySelectorAll('audio,video').forEach(function(e){e.pause()})}catch(e){}")
    }

    @JavascriptInterface
    fun download(fileId: String, name: String, mime: String) {
        if (onNode()) vm.openFileById(nodeId, fileId, name, mime)
    }

    @JavascriptInterface
    fun renewSession() {
        if (onNode()) renew()
    }

    @JavascriptInterface
    fun viewing(chatId: String?) {
        if (!onNode()) return
        // A page hidden with the app says null too: not a chat closed.
        if (!chatId.isNullOrBlank() && chatId != "null") chatOpen.value = open.said(true)
        else if (NotifyState.foreground) chatOpen.value = open.said(false)
        vm.setViewing(nodeId, chatId)
    }

    /** The page's offline copy is in place (its service worker is active): from now on this node's page opens with no node. */
    @JavascriptInterface
    fun offlineReady() {
        if (onNode()) UiPrefs.setWebReady(appContext, nodeId)
    }

    /**
     * A line the page could not send: held in the outbox (sent once the node answers). Returns the client id it will be
     * sent under (the page sends under the same one, so either way it arrives once), or "" when it was not queued.
     */
    @JavascriptInterface
    fun queueSend(chatId: String, text: String): String = if (onNode()) vm.queueWebSend(nodeId, chatId, text) else ""

    @JavascriptInterface
    fun version(): String = if (onNode()) vm.installedName else ""

    /** The phone's switch for the number on new chats (Settings): "on", "off", or "" while never set. */
    @JavascriptInterface
    fun chatsCount(): String = if (onNode()) UiPrefs.chatsCount(appContext) else ""

    /** The language of the app, "es" or "en": the choice in Settings, else the phone's. The page reads it before its own. */
    @JavascriptInterface
    fun lang(): String = if (onNode()) Lang.current(appContext) else ""

    /** Settings, Photos: how a photo is sent, "standard", "hd" or "original". */
    @JavascriptInterface
    fun photoQuality(): String = if (onNode()) UiPrefs.photoQuality(appContext) else ""

    /** The theme chosen in Settings, as JSON with only the non-default keys: mode ("light"/"dark"), accent, accent2 ("#rrggbb"). */
    @JavascriptInterface
    fun theme(): String = if (onNode()) {
        val c = ThemeState.choice(appContext)
        ThemeLogic.json(c.mode, c.accent, c.accent2)
    } else ""

    /**
     * Reads [text] aloud, replacing what is being read. The text's language is detected (API 29+, else the device's);
     * text longer than the engine accepts is queued in chunks. The page hears window.egptSpoken(token) when it all
     * ended, or egptSpoken(token, false) when the voice failed.
     */
    @JavascriptInterface
    fun speak(text: String, token: String) {
        if (!onNode()) return
        if (app.egpt.android.call.CallHub.active) return spoken(token, false)
        val locale = detectLocale(text)   // off the main thread (a binder thread), before the lock
        synchronized(this) {
            current = token
            val t = tts
            if (t == null) {
                pending = Triple(text, token, locale)
                var dead = false   // with no engine it fails inside the constructor, before it is assigned
                val made = TextToSpeech(appContext) { status ->
                    synchronized(this) {
                        val p = pending
                        pending = null
                        if (status == TextToSpeech.SUCCESS) {
                            ttsReady = true
                            if (p != null) say(p.first, p.second, p.third)
                        } else {
                            dead = true
                            tts?.shutdown(); tts = null; ttsReady = false   // a later speak tries again
                            if (p != null) failed(p.second)
                        }
                    }
                }
                made.setOnUtteranceProgressListener(listener)
                if (dead) made.shutdown() else tts = made
            } else if (ttsReady) say(text, token, locale) else pending = Triple(text, token, locale)
        }
    }

    @JavascriptInterface
    @Synchronized
    fun stopSpeaking() {
        if (!onNode()) return
        pending = null
        current = null
        tts?.stop()
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {}
        override fun onDone(utteranceId: String?) {
            synchronized(this@NativeBridge) {
                if (utteranceId != null && utteranceId == lastId) { lastId = null; current = null; spoken(utteranceId.substringBeforeLast('#'), true) }
            }
        }
        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            synchronized(this@NativeBridge) {
                val token = utteranceId?.substringBeforeLast('#')
                if (token != null && token == current) { tts?.stop(); failed(token) }
            }
        }
    }

    private fun say(text: String, token: String, locale: Locale?) {
        val t = tts ?: return failed(token)
        if (token != current) return
        val wanted = locale ?: Locale.getDefault()
        val r = t.setLanguage(wanted)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) t.setLanguage(Locale.getDefault())
        applyVoice(appContext, t)
        val chunks = chunk(text, TextToSpeech.getMaxSpeechInputLength() - 1)
        if (chunks.isEmpty()) return failed(token)
        lastId = "$token#${chunks.size - 1}"
        chunks.forEachIndexed { i, c ->
            val mode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            if (t.speak(c, mode, null, "$token#$i") == TextToSpeech.ERROR) { t.stop(); return failed(token) }
        }
    }

    private fun failed(token: String) {
        if (current == token) { current = null; lastId = null }
        spoken(token, false)
    }

    private fun detectLocale(text: String): Locale? = detectTextLocale(appContext, text)

    private fun spoken(token: String, ok: Boolean) =
        evalJs("window.egptSpoken && window.egptSpoken(" + org.json.JSONObject.quote(token) + (if (ok) "" else ", false") + ")")

    @Synchronized
    open fun shutdown() {
        tts?.shutdown(); tts = null; ttsReady = false; pending = null; current = null; lastId = null
    }
}

/** [text] cut into pieces of at most [max] characters, at a sentence end or whitespace when there is one. */
internal fun chunk(text: String, max: Int): List<String> {
    val out = ArrayList<String>()
    var rest = text.trim()
    val limit = max.coerceAtLeast(1)
    while (rest.length > limit) {
        val window = rest.substring(0, limit)
        var cut = window.lastIndexOfAny(charArrayOf('.', '!', '?', '\n')).let { if (it > limit / 2) it + 1 else -1 }
        if (cut < 0) cut = window.lastIndexOfAny(charArrayOf(' ', '\t')).let { if (it > 0) it + 1 else limit }
        out.add(rest.substring(0, cut).trim())
        rest = rest.substring(cut).trim()
    }
    if (rest.isNotEmpty()) out.add(rest)
    return out.filter { it.isNotEmpty() }
}

/**
 * Main window only: also lets the page open a document window and draw the node selector in its own header
 * (nodeName, nodeCount, pickNode), and gives the page that draws the one Chats list what it needs of the other nodes.
 */
class MainBridge(
    vm: AppViewModel, nodeId: String, origin: String, renew: () -> Unit, appContext: Context, evalJs: (String) -> Unit,
    private val nameOf: () -> String, private val countOf: () -> Int, private val onPick: () -> Unit,
    private val settingsOpen: () -> Boolean, private val onClosePage: () -> Unit
) : NativeBridge(vm, nodeId, origin, renew, appContext, evalJs) {
    private val reads = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = ReadSlots()

    private companion object {
        const val MAX_HIT = 8000
    }

    override fun shutdown() {
        reads.cancel()
        super.shutdown()
    }

    /** A GET of /app/[path] on a linked node; the answer is the window event egpt-node-read. */
    @JavascriptInterface
    fun nodeRead(node: String, path: String, id: String) {
        if (!onNode()) return
        evalJs(NodeReads.mark(id))
        reads.launch {
            val (status, body) = slots.run { vm.readNode(nodeId, node, path) }
            evalJs(NodeReads.answer(id, status, body))
        }
    }

    @JavascriptInterface
    fun openChat(node: String, chatId: String, conversation: String) {
        if (onNode()) vm.openChat(nodeId, node, chatId, conversation)
    }

    @JavascriptInterface
    fun listNode(): String = if (onNode()) vm.listNode(nodeId) else ""

    @JavascriptInterface
    fun toList() {
        if (onNode()) vm.toList(nodeId)
    }

    /** [openChat] at a message: [hit] is the page's JSON text, for the route that shows it. */
    @JavascriptInterface
    fun openHit(node: String, chatId: String, conversation: String, hit: String) {
        if (onNode() && hit.length <= MAX_HIT) vm.openChat(nodeId, node, chatId, conversation, hit)
    }

    @JavascriptInterface
    fun openWindow(url: String) {
        if (onNode()) vm.openWindow(nodeId, url)
    }

    /** A call with the chat's being: the call screen opens (the page shows its button only where this exists). */
    @JavascriptInterface
    fun startCall(chatId: String, label: String, being: String, emoji: String, door: Boolean) {
        if (onNode()) vm.startCall(nodeId, chatId, label, being, emoji, door)
    }

    /** Every linked node's beings as JSON; "" unless this device is an operator on this page's node. */
    @JavascriptInterface
    fun nodeBeings(): String = if (onNode()) vm.nodeBeings(nodeId) else ""

    /** The own chat with a being of any linked node: switches to that node. */
    @JavascriptInterface
    fun openBeing(node: String, handle: String) {
        if (onNode()) vm.openBeing(nodeId, node, handle)
    }

    @JavascriptInterface
    fun nodeName(): String = if (onNode()) nameOf() else ""

    @JavascriptInterface
    fun nodeCount(): Int = if (onNode()) countOf() else 0

    @JavascriptInterface
    fun pickNode() {
        if (onNode() && countOf() > 1) onPick()
    }

    /** The Chats page's copy of the tab bar; a change is the window event egpt-tabs. */
    @JavascriptInterface
    fun tabs(): String = if (onNode()) bar else ""

    @JavascriptInterface
    fun openTab(key: String) {
        if (onNode() && bar.isNotEmpty()) vm.tappedTab.value = key
    }

    /** The page draws the bar under everything but an open chat: its WebView then reaches the window's bottom. */
    @JavascriptInterface
    fun barInPage(on: Boolean) {
        if (onNode() && bar.isNotEmpty()) barSaid.value = on
    }

    /** The page's bar is painted in the grown WebView: the app's own goes. */
    @JavascriptInterface
    fun drewBar() {
        if (onNode() && bar.isNotEmpty()) barShown.value = true
    }

    /** Pages call it; the app draws no row over a page that is shown, whatever they say. */
    @JavascriptInterface
    fun headerHasNode(on: Boolean) {}

    /** True while the app's Settings shows this page: its Back is the app's (closePage). */
    @JavascriptInterface
    fun inSettings(): Boolean = onNode() && settingsOpen()

    @JavascriptInterface
    fun closePage() {
        if (onNode() && settingsOpen()) onClosePage()
    }
}

/** A URL a document window may show: node origin, under /app/ui/. */
fun isWindowUrl(url: String, origin: String): Boolean =
    insideNode(url, origin) && try { URI(url).path.orEmpty().startsWith("/app/ui/") } catch (e: Exception) { false }

sealed interface WebState {
    data object Loading : WebState
    data object Ready : WebState
    data object Revoked : WebState
    data class Failed(val message: String, val network: Boolean = true) : WebState
}

/** The app's own node row shows only when there is no page to choose from: it failed or was revoked. */
internal fun nodeRowShown(state: WebState): Boolean = state is WebState.Failed || state is WebState.Revoked

/** Pages that mean the same on any node; a chat, folder or file is named by ids of its own node. */
private val NODE_PAGES = setOf("#/work", "#/today", "#/pending", "#/status", "#/heartbeats", "#/scripts", "#/devices", "#/saved")

/** The hash to show on the node picked from the page at [url]; null: just that node's page. */
internal fun carriedHash(url: String?): String? = url?.let { "#" + it.substringAfter('#', "") }?.takeIf { it in NODE_PAGES }

internal fun encodedHashPart(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

/** The chat's route; with [hit] (the page's JSON, unread), the chat at that message. */
internal fun chatHash(chatId: String, hit: String? = null): String =
    if (hit == null) "#/chat/" + encodedHashPart(chatId) else "#/goto/" + encodedHashPart(chatId) + "/" + encodedHashPart(hit)

/** Whether the page at [url] shows chat [chatId]: its route, or the goto on the way to it. */
internal fun onChat(url: String?, chatId: String): Boolean {
    val route = url?.substringAfter('#', "")?.split('/') ?: return false
    if (route.getOrNull(1) != "chat" && route.getOrNull(1) != "goto") return false
    val id = route.getOrNull(2)?.substringBefore('?') ?: return false
    return runCatching { java.net.URLDecoder.decode(id, "UTF-8") }.getOrNull() == chatId
}

internal enum class BackAction { NOTHING, LIST, HISTORY, DIARY }

/** Android's Back in the Chats tab, once the page has said whether it [handled] it itself. */
internal fun backAction(handled: Boolean, onList: Boolean, canBack: Boolean, toDiary: Boolean = false): BackAction = when {
    handled -> BackAction.NOTHING
    toDiary -> BackAction.DIARY
    !onList -> BackAction.LIST
    canBack -> BackAction.HISTORY
    else -> BackAction.NOTHING
}

/** A chat's own page. */
internal fun showsChat(url: String): Boolean = url.substringAfter('#', "").startsWith("/chat/")

/** Is a chat open on the page? Only when its address and its own word both say so; until it has spoken, its address. */
internal class ChatOnPage {
    private var address = false
    private var word: Boolean? = null

    @Synchronized fun loading(url: String): Boolean { word = null; return addressed(url) }
    @Synchronized fun addressed(url: String): Boolean { address = showsChat(url); return both() }
    @Synchronized fun said(chat: Boolean): Boolean { word = chat; return both() }
    private fun both() = address && word != false
}

/**
 * The app draws no tab bar while the Chats page on screen is up and either draws the bar itself ([pageBar]) or, not doing
 * so, shows an open chat.
 */
internal fun tabBarHidden(chatsUp: Boolean, state: WebState, chatOpen: Boolean, pageBar: Boolean = false): Boolean =
    chatsUp && state is WebState.Ready && (chatOpen || pageBar)

private const val LOAD_MS = 15_000L

/** Owns the single WebView so it survives tab switches; lives in the ViewModel. */
class WebHolder(
    private val appContext: Context,
    private val vm: AppViewModel,
    private val scope: CoroutineScope,
    val startUrl: String,
    val nodeId: String,
    private val exchangeFirst: Boolean = true,
    allowOpenWindow: Boolean = true
) {
    private val origin = originOf(startUrl)
    private val contextWrapper = MutableContextWrapper(appContext)
    /** The page asked for the node list (egptNative.pickNode). */
    val nodeMenu = MutableStateFlow(false)
    /** Set while the app's Settings shows one of this node's pages: what its Back (egptNative.closePage) does. */
    @Volatile var onSettingsClose: (() -> Unit)? = null
    private val bridge: NativeBridge =
        if (allowOpenWindow) MainBridge(
            vm, nodeId, origin, { scope.launch { renew() } }, appContext, ::evalJs,
            nameOf = { vm.node(nodeId)?.nodeName.orEmpty().ifBlank { "node" } },
            countOf = { vm.nodes.value.size },
            onPick = { nodeMenu.value = true },
            settingsOpen = { onSettingsClose != null },
            onClosePage = { scope.launch(Dispatchers.Main) { onSettingsClose?.invoke() } }
        )
        else NativeBridge(vm, nodeId, origin, { scope.launch { renew() } }, appContext, ::evalJs)
    val chatOpen: StateFlow<Boolean> get() = bridge.chatOpen
    val barSaid: StateFlow<Boolean> get() = bridge.barSaid
    val barShown: StateFlow<Boolean> get() = bridge.barShown

    /** The page's text is scaled by this much (percent): the system's font size. */
    val textZoom: Int get() = web?.settings?.textZoom ?: 100

    fun offerBar(json: String) {
        if (json == bridge.bar) return
        bridge.bar = json
        evalJs("window.dispatchEvent(new Event('egpt-tabs'))")
    }
    private var web: WebView? = null
    private var retried = false
    private var started = false
    private var pageLoaded = false
    private var pendingHash: String? = null
    private var renewal: Job? = null
    private var retryLoadAfterRenew = false
    private var chooserCb: ValueCallback<Array<Uri>>? = null
    private var captureFile: File? = null   // where the camera was asked to write
    private var micRequest: PermissionRequest? = null

    val state = MutableStateFlow<WebState>(WebState.Loading)
    val title = MutableStateFlow("")
    private val _canBack = MutableStateFlow(false)
    val canBack: StateFlow<Boolean> = _canBack

    /** The bridge knows the address first: the page asks for its theme and language before onPageStarted comes. */
    private fun load(w: WebView, url: String) {
        bridge.pageUrl = url
        w.loadUrl(url)
    }

    fun begin() {
        if (started) return
        started = true
        if (exchangeFirst) exchange() else { load(webView(), startUrl); state.value = WebState.Ready }
    }

    @Volatile private var autoAttempts = 0

    /** The node answers again: the next try is a quick one. */
    fun nodeIsBack() { autoAttempts = 0 }

    /** The next automatic try after its wait (3, 6, 12, 24, 30 s...); the count starts again once a page has loaded. */
    suspend fun autoRetry() {
        kotlinx.coroutines.delay(WebRetry.delayMs(autoAttempts++))
        retry()
    }

    fun retry() {
        retried = false
        pageLoaded = false
        exchange()
    }

    private suspend fun fetchSession() {
        val cookies = vm.uiSession(nodeId)
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cookies.forEach { cm.setCookie(startUrl, it) }
        cm.flush()
    }

    /** Renew the session cookie without touching the page; at most one renewal in flight. */
    fun renew() {
        if (renewal?.isActive == true) return
        renewal = scope.launch {
            try {
                fetchSession()
                if (retryLoadAfterRenew && !pageLoaded) web?.let { load(it, startUrl) }
                web?.evaluateJavascript("window.dispatchEvent(new Event('egpt-session'))", null)
            } catch (e: Exception) {
                if (e is ApiException && e.code == 401) state.value = WebState.Revoked
                else if (retryLoadAfterRenew && !pageLoaded) state.value = failState(describeError(e), isNetwork(e))
                else vm.error.value = describeError(e)
            } finally {
                retryLoadAfterRenew = false
            }
        }
    }

    /** Re-run the cookie exchange, then (re)load the UI. */
    private fun exchange() {
        state.value = WebState.Loading
        scope.launch {
            try {
                note("session exchange")
                fetchSession()
                note("loading $startUrl")
                load(webView(), startUrl + pendingHash.orEmpty())
                pendingHash = null
                state.value = WebState.Ready
            } catch (e: Exception) {
                if (e is ApiException && e.code == 401) state.value = WebState.Revoked
                else if (UiPrefs.webReady(appContext, nodeId)) {
                    // The node does not answer, but the page has its own copy (service worker): load it as usual.
                    note("node not answering, loading its offline copy")
                    load(webView(), startUrl + pendingHash.orEmpty())
                    pendingHash = null
                    state.value = WebState.Ready
                } else state.value = WebState.Failed(describeError(e))
            }
        }
    }

    /** Called from the activity's launcher. The pending callback is answered exactly once. */
    fun deliverChooserResult(resultCode: Int, data: Intent?) {
        val cb = chooserCb
        chooserCb = null
        val shot = captureFile
        captureFile = null
        if (cb == null) { Diag.log(appContext, "file chooser: result with no pending callback"); return }
        if (shot != null) { deliverCapture(cb, resultCode, shot); return }
        try {
            val files = if (resultCode == Activity.RESULT_OK) pickedFiles(resultCode, data) else null
            if (files == null || files.isEmpty()) {
                Diag.log(appContext, "file chooser: cancelled (resultCode=$resultCode)")
                cb.onReceiveValue(null)
            } else {
                Diag.log(appContext, "file chooser: ${files.size} files")
                if (PhotoOriginal.active(appContext)) {
                    // The page opens these itself, so it gets copies of the originals; any failure keeps the Uri as picked.
                    scope.launch {
                        val out = try {
                            withContext(Dispatchers.IO) { files.map { PhotoOriginal.forChooser(appContext, it) }.toTypedArray() }
                        } catch (e: Exception) { files }
                        try { cb.onReceiveValue(out) } catch (_: Throwable) {}
                    }
                } else cb.onReceiveValue(files)
            }
        } catch (t: Throwable) {
            Diag.log(appContext, "file chooser: error ${t.javaClass.simpleName}: ${t.message}")
            try { cb.onReceiveValue(null) } catch (_: Throwable) {}
        }
    }

    /** The camera's photo, its location removed unless "Keep photo location" is on; if that fails, nothing is attached. */
    private fun deliverCapture(cb: ValueCallback<Array<Uri>>, resultCode: Int, shot: File) {
        if (resultCode != Activity.RESULT_OK || shot.length() == 0L) {
            shot.delete()
            cb.onReceiveValue(null)
            return
        }
        scope.launch {
            val out: Array<Uri>? = try {
                if (!UiPrefs.keepPhotoLocation(appContext)) withContext(Dispatchers.IO) { PhotoOriginal.stripLocation(shot) }
                arrayOf(captureUri(shot))
            } catch (e: Exception) {
                Diag.log(appContext, "camera: ${e.javaClass.simpleName}: ${e.message}")
                shot.delete()
                vm.error.value = Lang.wrap(appContext).getString(R.string.camera_attach_failed)
                null
            }
            try { cb.onReceiveValue(out) } catch (_: Throwable) {}
        }
    }

    private fun captureUri(file: File): Uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.files", file)

    /** Android's photo picker, or what stands in for it on an older phone; no permission needed. */
    private fun galleryIntent(many: Boolean): Intent {
        val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
        return if (many) ActivityResultContracts.PickMultipleVisualMedia().createIntent(appContext, request)
        else ActivityResultContracts.PickVisualMedia().createIntent(appContext, request)
    }

    /** The phone's camera app, writing to our cache; the app holds no CAMERA permission, so none is asked. */
    private fun cameraIntent(): Intent {
        val dir = File(appContext.cacheDir, "camera").apply { mkdirs() }
        val old = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        dir.listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
        val file = File(dir, "IMG_${System.currentTimeMillis()}.jpg")
        val uri = captureUri(file)
        captureFile = file
        return Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            .apply { clipData = ClipData.newRawUri("", uri) }
    }

    /** Every file picked: several come in the clip data, which parseResult does not read. */
    private fun pickedFiles(resultCode: Int, data: Intent?): Array<Uri>? {
        val clip = data?.clipData
        val many = (0 until (clip?.itemCount ?: 0)).mapNotNull { clip?.getItemAt(it)?.uri }
        val one = WebChromeClient.FileChooserParams.parseResult(resultCode, data)?.toList().orEmpty()
        return PickedFiles.all(many, one).toTypedArray()
    }

    /** Answer the pending microphone request once the Android prompt returns. */
    fun deliverMicResult(granted: Boolean) {
        val r = micRequest ?: return
        micRequest = null
        if (granted) r.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) else r.deny()
    }

    /** Microphone only, only for this node's own origin; anything else is denied. */
    private fun onMicRequest(r: PermissionRequest) {
        val micOnly = r.resources.size == 1 && r.resources[0] == PermissionRequest.RESOURCE_AUDIO_CAPTURE
        if (!micOnly || !sameOrigin(r.origin.toString(), origin)) { r.deny(); return }
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            r.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
            return
        }
        val launch = vm.micLauncher
        if (launch == null) { r.deny(); return }
        micRequest?.deny()
        micRequest = r
        vm.micOwner = this
        try { launch(Manifest.permission.RECORD_AUDIO) } catch (e: Exception) { micRequest = null; r.deny() }
    }

    private fun chooserIntent(params: WebChromeClient.FileChooserParams): Intent {
        val types = params.acceptTypes.orEmpty().flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull {
            if (it.startsWith(".")) android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(it.removePrefix(".").lowercase()) else it
        }.distinct()
        val many = params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        captureFile = null
        when (PickedFiles.pick(types, params.isCaptureEnabled)) {
            PickedFiles.Pick.GALLERY -> return galleryIntent(many)
            PickedFiles.Pick.CAMERA -> return cameraIntent()
            PickedFiles.Pick.FILE -> {}
        }
        return Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).apply {
            type = if (types.size == 1) types[0] else "*/*"
            if (types.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
            if (many) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
    }

    fun goBack() { web?.goBack() }

    private var askingBack = false

    /** Asks the page to handle Back (window.egptBack); a page with none, or silent for 300 ms, did not. Main thread; one question at a time. */
    fun askBack(then: (handled: Boolean) -> Unit) {
        if (askingBack) return
        val w = web
        if (w == null || !pageLoaded) return then(false)
        askingBack = true
        var done = false
        fun answer(handled: Boolean) {
            if (done) return
            done = true
            askingBack = false
            then(handled)
        }
        val late = scope.launch(Dispatchers.Main) { delay(300); answer(false) }
        w.evaluateJavascript("!!(window.egptBack&&window.egptBack())") { late.cancel(); answer(it == "true") }
    }

    private var shown = true

    /** Hide the page while another tab is up, keeping its layout and state (INVISIBLE, not detached). */
    fun setShown(on: Boolean) {
        shown = on
        web?.visibility = if (on) android.view.View.VISIBLE else android.view.View.INVISIBLE
    }

    /** Show a chat in the web UI: set the hash if the page is up, else load with it. */
    fun navigateChat(chatId: String, hit: String? = null) = navigate(chatHash(chatId, hit))

    /**
     * Offers [share] for chat [chatId] to the page once it is up (window.egptShared(chatId, [manifest])). False: the page
     * did not load, is an older one, or did not take it, and the share is still the app's. Main thread.
     */
    suspend fun handOver(chatId: String, manifest: String, share: ShareHandover): Boolean {
        begin()
        val page = withTimeoutOrNull(LOAD_MS) {
            while (web == null || !pageLoaded) {
                if (state.value is WebState.Failed || state.value == WebState.Revoked) return@withTimeoutOrNull null
                delay(100)
            }
            web
        } ?: return false
        val takes = withTimeoutOrNull(2000L) {
            suspendCancellableCoroutine<Boolean> { c -> page.evaluateJavascript("typeof window.egptShared==='function'") { c.resume(it == "true") } }
        } == true
        if (!takes) return false
        bridge.handover = share
        try {
            page.evaluateJavascript("window.egptShared(${org.json.JSONObject.quote(chatId)},$manifest)", null)
            return share.settled()
        } finally {
            bridge.handover = null
            share.close()
        }
    }

    /** The address the page is at, hash included. */
    val pageUrl: String? get() = web?.url

    /** The page is on screen again (no visibilitychange tells it: its WebView was only hidden). Silent before the first load. */
    fun tellShown() { if (pageLoaded) web?.evaluateJavascript("window.dispatchEvent(new Event('egpt-shown'))", null) }

    /** Show a page of the web UI by its hash; [replace]: in place of the current history entry. */
    fun navigate(hash: String, replace: Boolean = false) {
        val w = web
        val q = org.json.JSONObject.quote(hash)
        if (w != null && pageLoaded) w.evaluateJavascript(if (replace) "location.replace($q)" else "location.hash=$q", null)
        else pendingHash = hash
    }

    /** The Chats list: a page already on it is left as it is. */
    fun showList() {
        val w = web
        if (w != null && pageLoaded) w.evaluateJavascript("if(location.hash&&location.hash!=='#/')location.replace('#/')", null)
        else pendingHash = "#/"
    }

    /** Load the page again, so it asks the app for its language anew. */
    fun reload() { if (pageLoaded) web?.reload() }

    /** Tell the page the phone's counter switch changed. */
    fun countChanged() = evalJs("window.dispatchEvent(new Event('egpt-count'))")

    /** Tell the page what egptNative.nodeBeings() answers has changed. */
    fun beingsChanged() = evalJs("window.dispatchEvent(new Event('egpt-beings'))")

    /** Tell the open page the theme changed; it re-reads egptNative.theme() and applies it live. */
    fun themeChanged() = evalJs("window.egptThemeChanged && window.egptThemeChanged()")

    /** Called when the view enters/leaves composition. */
    private fun note(text: String) = Diag.setWeb(appContext, text, nodeId)

    /** Gives the retained WebView to a new container, taking it from any old parent first. */
    fun attach(activity: Context): WebView {
        contextWrapper.baseContext = activity
        val w = webView()
        (w.parent as? ViewGroup)?.removeView(w)
        w.visibility = if (shown) android.view.View.VISIBLE else android.view.View.INVISIBLE
        note("attached to view")
        return w
    }

    private fun failState(message: String, network: Boolean = true): WebState {
        note("failed: $message")
        return WebState.Failed(message, network)
    }

    private fun isNetwork(e: Throwable) = e is java.io.IOException && (e !is ApiException || WebRetry.retryable(e.code))

    fun noteSize(width: Int, height: Int) = note("view size ${width}x$height")

    fun detach() {
        contextWrapper.baseContext = appContext
    }

    private fun evalJs(js: String) {
        scope.launch(Dispatchers.Main) { web?.evaluateJavascript(js, null) }
    }

    fun destroy() {
        detach()
        bridge.shutdown()
        web?.destroy()
        web = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun webView(): WebView {
        web?.let { return it }
        val wv = WebView(contextWrapper)
        wv.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
        }
        wv.addJavascriptInterface(bridge, "egptNative")
        var failed = false
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (insideNode(request.url.toString(), origin)) return false
                try {
                    appContext.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {
                }
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                note("page started $url")
                failed = false
                bridge.pageUrl = url
                bridge.loading(url)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                bridge.pageUrl = url
                bridge.addressed(url)
                _canBack.value = view.canGoBack()
            }

            override fun onPageFinished(view: WebView, url: String) {
                note("page finished $url (view ${view.width}x${view.height})")
                bridge.pageUrl = url
                _canBack.value = view.canGoBack()
                if (!failed) { retried = false; pageLoaded = true; autoAttempts = 0 }
                if (pageLoaded) pendingHash?.let { pendingHash = null; navigate(it, replace = true) }   // asked for while it loaded
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, resp: WebResourceResponse) {
                if (!request.isForMainFrame || resp.statusCode < 400) return
                failed = true
                if (resp.statusCode == 401) {
                    if (pageLoaded) renew()
                    else if (!retried) { retried = true; retryLoadAfterRenew = true; renew() }
                    else state.value = failState("The node rejected the session (401) twice. Try unpairing and pairing again.", false)
                } else if (pageLoaded) {
                    vm.error.value = "HTTP ${resp.statusCode} from ${request.url}"
                } else {
                    state.value = failState("HTTP ${resp.statusCode} ${resp.reasonPhrase.orEmpty()} from ${request.url}", WebRetry.retryable(resp.statusCode))
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                failed = true
                state.value = failState("${error.description} (code ${error.errorCode}) for ${request.url}")
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                failed = true
                state.value = failState("TLS error: ${error.primaryError} for ${error.url}", false)
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView, t: String?) {
                title.value = t.orEmpty()
            }

            override fun onPermissionRequest(request: PermissionRequest) = onMicRequest(request)

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                if (micRequest === request) micRequest = null
            }

            override fun onShowFileChooser(
                webView: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams
            ): Boolean {
                chooserCb?.let { Diag.log(appContext, "file chooser: dropping previous pending callback"); it.onReceiveValue(null) }
                chooserCb = cb
                val launch = vm.chooserLauncher
                vm.chooserOwner = this@WebHolder
                if (launch == null) {
                    chooserCb = null
                    Diag.log(appContext, "file chooser: no launcher registered")
                    cb.onReceiveValue(null)
                    return true
                }
                return try {
                    Diag.log(appContext, "file chooser: opening accept=${params.acceptTypes.joinToString()} mode=${params.mode}")
                    launch(chooserIntent(params))
                    true
                } catch (e: Exception) {
                    chooserCb = null
                    Diag.log(appContext, "file chooser: error opening ${e.javaClass.simpleName}: ${e.message}")
                    cb.onReceiveValue(null)
                    true
                }
            }
        }
        web = wv
        return wv
    }
}

@Composable
fun WebTab(vm: AppViewModel, active: Boolean = true, bar: BarSpec? = null, onPageDraws: (Boolean) -> Unit = {}, onHideTabBar: (Boolean) -> Unit = {}) {
    val chosen by vm.chatNode.collectAsState()
    val nodes by vm.nodes.collectAsState()
    val reach by vm.reach.collectAsState()
    val draft by vm.offlineDraft.collectAsState()
    val offlineActive by vm.offlineActive.collectAsState()

    LaunchedEffect(Unit) {
        while (true) {
            vm.probeNodes()
            kotlinx.coroutines.delay(20000)
        }
    }
    LaunchedEffect(active) { if (active) vm.probeNodes() }
    val allDown = nodes.isEmpty() || nodes.all { reach[it.id]?.up == false }
    val appContext = LocalContext.current
    val list = NodeBeings.listNode(nodes)
    val p = nodes.firstOrNull { it.id == chosen } ?: list
    // A node whose page has its offline copy keeps showing it; the offline notes screen is for one it never loaded.
    val hasCopy = p?.let { UiPrefs.webReady(appContext, it.id) } == true
    LaunchedEffect(allDown, draft.isBlank()) {
        if (allDown) vm.offlineActive.value = true else if (draft.isBlank()) vm.offlineActive.value = false
    }
    val holder = p?.let { vm.webHolder(it) }
    val holderState = holder?.state?.collectAsState()?.value
    val up = p?.let { reach[it.id]?.up }
    // A node that came back gets its page again by itself, but never while the user is typing offline.
    // Never in a tight loop (a node that is up but still answering 502): each try waits longer, and none while the tab is hidden.
    LaunchedEffect(up) { if (up == true) holder?.nodeIsBack() }
    LaunchedEffect(up, holderState, active) {
        if (active && holderState is WebState.Failed && holderState.network && draft.isBlank()) holder?.autoRetry()
    }

    if (p == null || (allDown && !hasCopy) || (offlineActive && draft.isNotBlank())) {
        SideEffect { onPageDraws(false); onHideTabBar(false) }
        if (active) OfflineChats(vm, nodeBack = !allDown && p != null, onOpenChats = { vm.leaveOffline() })
        return
    }
    val web = vm.webHolder(p)
    val menu by web.nodeMenu.collectAsState()
    val webState by web.state.collectAsState()
    SideEffect { web.setShown(active) }
    val chatOpen by web.chatOpen.collectAsState()
    val barSaid by web.barSaid.collectAsState()
    val barShown by web.barShown.collectAsState()
    val json = bar?.let { pageBar(it, web.textZoom) }.orEmpty()
    SideEffect {
        web.offerBar(json)
        onPageDraws(barSaid && webState is WebState.Ready)
        onHideTabBar(tabBarHidden(active, webState, chatOpen, barShown))
    }
    // The tab selected, another node's page left or come to, the app resumed.
    LifecycleResumeEffect(web, active) {
        if (active) web.tellShown()
        onPauseOrDispose {}
    }
    // Back asks the page first; then another node's page leads to the list, and the list node's goes back in its history.
    // On the list node with no history it stays off, so Back leaves the app.
    val onList = p.id == list?.id
    val canBack by web.canBack.collectAsState()
    val diaryBack by vm.diaryBack.collectAsState()
    BackHandler(enabled = active && (diaryBack != null || !onList || (canBack && webState is WebState.Ready))) {
        web.askBack { handled ->
            val toDiary = vm.diaryBack.value?.let { onChat(web.pageUrl, it) } == true
            // Gone elsewhere from the diary's chat: Back is the usual one again.
            if (!handled && !toDiary) vm.diaryBack.value = null
            when (backAction(handled, onList, web.canBack.value, toDiary)) {
                BackAction.DIARY -> vm.returnToDiary()
                BackAction.LIST -> vm.toList()
                BackAction.HISTORY -> web.goBack()
                BackAction.NOTHING -> {}
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (nodeRowShown(webState)) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { if (nodes.size > 1) web.nodeMenu.value = true }) {
                Text(p.nodeName.ifBlank { stringResource(R.string.node_default) })
                if (nodes.size > 1) Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.switch_node))
            }
        }
        // The page sizes itself to the WebView, so it must get exactly the space left under the switcher.
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            androidx.compose.runtime.key(p.id) { WebContent(vm, web, pageBack = false) }
            // The node list, from the row's button or the page's own selector: anchored at the page's top left.
            Box(Modifier.size(1.dp)) {
                DropdownMenu(menu && nodes.size > 1, { web.nodeMenu.value = false }) {
                    // Picked from a page such as Work: the same page, of the node picked.
                    val pick = { id: String ->
                        val hash = carriedHash(web.pageUrl).takeIf { id != p.id }
                        vm.selectNode(id)
                        if (hash != null) vm.node(id)?.let { vm.webHolder(it).navigate(hash, replace = true) }
                    }
                    NodeMenuItems(vm, pick) { web.nodeMenu.value = false }
                }
            }
        }
    }
}

@Composable
fun WebContent(vm: AppViewModel, holder: WebHolder, allowSwitch: Boolean = true, pageBack: Boolean = true) {
    val state by holder.state.collectAsState()
    val canBack by holder.canBack.collectAsState()
    LaunchedEffect(holder) { holder.begin() }

    when (val s = state) {
        WebState.Loading -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            CircularProgressIndicator()
        }
        WebState.Revoked -> Column(
            Modifier.fillMaxSize().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally
        ) {
            Text(stringResource(R.string.pair_again), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.revoked_text),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp)
            )
            Button(onClick = { vm.unpair(holder.nodeId) }) { Text(stringResource(R.string.unpair_and_pair)) }
        }
        is WebState.Failed -> {
            val nodes by vm.nodes.collectAsState()
            val reach by vm.reach.collectAsState()
            val name = vm.node(holder.nodeId)?.nodeName.orEmpty().ifBlank { stringResource(R.string.node_default) }
            LaunchedEffect(s) { vm.probeNodes() }
            val next = if (allowSwitch) nodes.firstOrNull { it.id != holder.nodeId && reach[it.id]?.up == true } else null
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                val onColor = MaterialTheme.colorScheme.onErrorContainer
                Text(if (s.network) stringResource(R.string.not_reachable_named, name) else "$name: ${s.message}", color = onColor, style = MaterialTheme.typography.titleSmall)
                if (s.network) Text(s.message, color = onColor, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { vm.probeNodes(); holder.retry() }) { Text(stringResource(R.string.retry)) }
                    next?.let { n -> TextButton(onClick = { vm.selectNode(n.id) }) { Text(stringResource(R.string.open_named, n.nodeName.ifBlank { stringResource(R.string.next_node) })) } }
                }
            }
        }
        WebState.Ready -> {
            BackHandler(enabled = canBack && pageBack) { holder.goBack() }
            val activity = LocalContext.current
            AndroidView(
                modifier = Modifier.fillMaxSize().onSizeChanged { holder.noteSize(it.width, it.height) },
                factory = { ctx ->
                    FrameLayout(ctx).also {
                        it.addView(holder.attach(activity), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                    }
                },
                onRelease = { (it as FrameLayout).removeAllViews(); holder.detach() }
            )
        }
    }
}
