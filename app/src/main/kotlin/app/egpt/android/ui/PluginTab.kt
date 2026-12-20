package app.egpt.android.ui

import app.egpt.android.R
import androidx.compose.ui.res.stringResource
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import app.egpt.android.AppViewModel
import app.egpt.android.net.describeError
import app.egpt.android.notify.NotifyState
import app.egpt.android.plugins.PluginLogic
import kotlinx.coroutines.CancellationException

private sealed interface PluginUi {
    data object Loading : PluginUi
    data object Ready : PluginUi
    data class Error(val message: String) : PluginUi
}

/** What one plugin tab remembers while it is on screen. */
private class PluginPage {
    var ui by mutableStateOf<PluginUi>(PluginUi.Loading)
    var attempt by mutableIntStateOf(0)
    var canBack by mutableStateOf(false)
    var retried = false
    var forceFresh = false
    var failedUrl: String? = null

    fun reload(fresh: Boolean) {
        forceFresh = fresh
        attempt++
    }
}

private fun openOutside(ctx: Context, url: Uri) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
    }
}

/**
 * A plugin's page in its own WebView, apart from Chats. The only credential is the temporary pass in the URL:
 * no bearer header, no JavaScript bridge, no file access. Other origins open in the phone's browser.
 */
@Composable
fun PluginTab(vm: AppViewModel, name: String) {
    val ctx = LocalContext.current
    val base = remember(name) { vm.pluginBase().orEmpty() }
    val page = remember(name) { PluginPage() }
    val web = remember(name) { newPluginWebView(ctx, base, page) }

    DisposableEffect(name) {
        NotifyState.pluginViewing = name
        onDispose { if (NotifyState.pluginViewing == name) NotifyState.pluginViewing = null }
    }

    LaunchedEffect(name, page.attempt) {
        page.ui = PluginUi.Loading
        try {
            val fresh = page.forceFresh
            page.forceFresh = false
            web.loadUrl(vm.pluginUrl(name, fresh))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            page.ui = PluginUi.Error(describeError(e))
        }
    }

    BackHandler(enabled = page.canBack) { web.goBack() }

    Box(Modifier.fillMaxSize()) {
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { web }, onRelease = { it.stopLoading(); it.destroy() })
        when (val s = page.ui) {
            PluginUi.Ready -> {}
            PluginUi.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            is PluginUi.Error -> Column(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
                Arrangement.Center, Alignment.CenterHorizontally
            ) {
                Text(stringResource(R.string.could_not_open), style = MaterialTheme.typography.titleLarge)
                Text(s.message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp))
                Button(onClick = { page.retried = false; page.reload(fresh = true) }) { Text(stringResource(R.string.retry)) }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun newPluginWebView(ctx: Context, base: String, page: PluginPage): WebView {
    val wv = WebView(ctx)
    wv.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    wv.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        allowFileAccess = false
        allowContentAccess = false
        setSupportMultipleWindows(false)
        javaScriptCanOpenWindowsAutomatically = false
    }
    // No addJavascriptInterface, no Authorization header, and no cookie of ours is ever set for this view.
    CookieManager.getInstance().setAcceptThirdPartyCookies(wv, false)
    wv.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            if (base.isNotEmpty() && PluginLogic.insidePlugin(url, base)) return false
            if (base.isNotEmpty() && sameOrigin(url, base)) return true   // the rest of the node: blocked
            if (PluginLogic.externalAllowed(url)) openOutside(view.context, request.url)
            return true
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            page.canBack = view.canGoBack()
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (url == page.failedUrl || url == "about:blank") return
            page.retried = false
            page.ui = PluginUi.Ready
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, resp: WebResourceResponse) {
            if (!request.isForMainFrame || resp.statusCode < 400) return
            page.failedUrl = request.url.toString()
            if (PluginLogic.passExpired(resp.statusCode) && !page.retried) {
                page.retried = true
                page.reload(fresh = true)
            } else {
                page.ui = PluginUi.Error(Lang.str(view.context, R.string.plugin_http, resp.statusCode))
            }
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            page.failedUrl = request.url.toString()
            page.ui = PluginUi.Error(Lang.str(view.context, R.string.plugin_no_conn, error.description.toString()))
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            page.failedUrl = error.url
            page.ui = PluginUi.Error(Lang.str(view.context, R.string.plugin_tls))
        }
    }
    return wv
}
