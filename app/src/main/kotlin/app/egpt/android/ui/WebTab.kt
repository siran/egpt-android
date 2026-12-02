package app.egpt.android.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import app.egpt.android.AppViewModel
import app.egpt.android.net.describeError
import java.net.URI

private fun portOf(u: URI) = if (u.port != -1) u.port else if (u.scheme.equals("https", true)) 443 else 80

fun originOf(url: String): String {
    val u = URI(url.trim())
    return "${u.scheme}://${u.host}" + if (u.port != -1) ":${u.port}" else ""
}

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

/** The only object exposed to page JS; every call re-checks the page's origin. */
private class NativeBridge(private val vm: AppViewModel, private val origin: String) {
    @Volatile var pageUrl: String = ""

    @JavascriptInterface
    fun download(fileId: String, name: String, mime: String) {
        if (insideNode(pageUrl, origin)) vm.openFileById(fileId, name, mime)
    }

    @JavascriptInterface
    fun version(): String = if (insideNode(pageUrl, origin)) vm.installedName else ""
}

private sealed interface WebState {
    data object Loading : WebState
    data object Ready : WebState
    data class Failed(val message: String) : WebState
}

@Composable
fun WebTab(vm: AppViewModel) {
    val pairing by vm.pairing.collectAsState()
    val p = pairing
    if (p == null) {
        Header("Chats")
        Text("Pair a node on the Node tab to chat with its beings.", modifier = Modifier.padding(16.dp))
        return
    }
    val origin = remember(p.url) { originOf(p.url) }
    val startUrl = remember(p.url) { p.url.trim().trimEnd('/') + "/app/ui/" }
    var attempt by remember { mutableIntStateOf(0) }
    var retried by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf<WebState>(WebState.Loading) }

    LaunchedEffect(p.url, attempt) {
        state = WebState.Loading
        try {
            val cookies = vm.uiSession()
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cookies.forEach { cm.setCookie(startUrl, it) }
            cm.flush()
            state = WebState.Ready
        } catch (e: Exception) {
            state = WebState.Failed(describeError(e))
        }
    }

    when (val s = state) {
        WebState.Loading -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) { CircularProgressIndicator() }
        is WebState.Failed -> Column(
            Modifier.fillMaxSize().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally
        ) {
            Text("Node unreachable", style = MaterialTheme.typography.titleLarge)
            Text(s.message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp))
            Button(onClick = { retried = false; attempt++ }) { Text("Retry") }
        }
        WebState.Ready -> NodeWebView(
            vm, origin, startUrl,
            onUnauthorized = { if (!retried) { retried = true; attempt++ } else state = WebState.Failed("The node rejected the session (401) twice. Try unpairing and pairing again.") },
            onFail = { state = WebState.Failed(it) },
            onLoaded = { retried = false }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun NodeWebView(
    vm: AppViewModel,
    origin: String,
    startUrl: String,
    onUnauthorized: () -> Unit,
    onFail: (String) -> Unit,
    onLoaded: () -> Unit
) {
    var canBack by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var chooserCb by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        chooserCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data))
        chooserCb = null
    }
    val bridge = remember(origin) { NativeBridge(vm, origin) }

    BackHandler(enabled = canBack) { web?.goBack() }
    DisposableEffect(Unit) { onDispose { web?.destroy(); web = null } }

    AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
        val swipe = SwipeRefreshLayout(ctx)
        val wv = WebView(ctx).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                allowFileAccess = false
                allowContentAccess = false
            }
            addJavascriptInterface(bridge, "egptNative")
            var failed = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (insideNode(url, origin)) return false
                    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url)) } catch (_: Exception) {}
                    return true
                }

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    failed = false
                    bridge.pageUrl = url
                }

                override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                    bridge.pageUrl = url
                    canBack = view.canGoBack()
                }

                override fun onPageFinished(view: WebView, url: String) {
                    bridge.pageUrl = url
                    swipe.isRefreshing = false
                    canBack = view.canGoBack()
                    if (!failed) onLoaded()
                }

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, resp: WebResourceResponse) {
                    if (!request.isForMainFrame || resp.statusCode < 400) return
                    failed = true
                    if (resp.statusCode == 401) onUnauthorized()
                    else onFail("HTTP ${resp.statusCode} ${resp.reasonPhrase.orEmpty()} from ${request.url}")
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (!request.isForMainFrame) return
                    failed = true
                    onFail("${error.description} (code ${error.errorCode}) for ${request.url}")
                }

                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                    handler.cancel()
                    failed = true
                    onFail("TLS error: ${error.primaryError} for ${error.url}")
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams
                ): Boolean {
                    chooserCb?.onReceiveValue(null)
                    chooserCb = cb
                    return try {
                        chooser.launch(params.createIntent())
                        true
                    } catch (e: Exception) {
                        chooserCb = null
                        cb.onReceiveValue(null)
                        false
                    }
                }
            }
            loadUrl(startUrl)
        }
        swipe.addView(wv)
        swipe.setOnChildScrollUpCallback { _, _ -> wv.scrollY > 0 }
        swipe.setOnRefreshListener { wv.reload() }
        web = wv
        swipe
    })
}
