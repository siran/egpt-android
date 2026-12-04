package app.egpt.android.phone

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.egpt.android.net.ApiException
import app.egpt.android.net.NodeApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest

/** What may never leave the phone: finance, wallets, authenticators, password managers, one-time codes. */
object MirrorFilter {
    private val deniedWords = listOf(
        "bank", "banco", "wallet", "authenticator", "authy", "otp", "finance", "paypal", "venmo", "cashapp", "squareup",
        "coinbase", "binance", "crypto", "revolut", "nubank", "zelle", "wise", "spay", "samsungpay", "paisa", "bbva",
        "santander", "banesco", "mercantil", "provincial", "bancamiga", "itau", "citi", "chase", "wellsfargo", "bofa",
        "capitalone", "amex", "discover", "fidelity", "schwab", "robinhood", "keepass", "bitwarden", "lastpass",
        "1password", "dashlane", "password"
    )

    private val skippedCategories = setOf(
        Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SERVICE, Notification.CATEGORY_SYSTEM,
        Notification.CATEGORY_STATUS, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_CALL, Notification.CATEGORY_NAVIGATION
    )

    private val otp = Regex(
        "(?is)(\\b\\d{4,8}\\b|\\b\\d{3}[- ]\\d{3}\\b).{0,60}\\b(code|c[oó]digo|otp|verification|verificaci[oó]n|passcode|pin)\\b" +
            "|\\b(code|c[oó]digo|otp|verification|verificaci[oó]n|passcode|pin)\\b.{0,60}(\\b\\d{4,8}\\b|\\b\\d{3}[- ]\\d{3}\\b)"
    )

    fun deniedPackage(pkg: String): Boolean {
        val p = pkg.lowercase()
        return deniedWords.any { it in p }
    }

    fun looksLikeCode(text: String) = otp.containsMatchIn(text)

    fun skipped(n: Notification, sbnOngoing: Boolean): Boolean {
        if (sbnOngoing) return true
        if (n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_GROUP_SUMMARY) != 0) return true
        if (n.category in skippedCategories) return true
        if (n.visibility == Notification.VISIBILITY_SECRET) return true
        val x = n.extras
        if (x.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0 || x.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)) return true
        return false
    }
}

/** Sends the queued mirrored notifications to the phone node; failures stay queued and are logged once. */
object PhoneUpload {
    private val lock = Mutex()

    suspend fun flush(ctx: Context): Boolean = lock.withLock {
        val node = PhoneNode.target(ctx) ?: return@withLock false
        val api = NodeApi(node.url, node.token)
        val name = node.nodeName.ifBlank { "node" }
        while (PhoneQueue.size(ctx) > 0) {
            val items = PhoneQueue.peek(ctx, 50)
            try {
                api.postPhoneNotifications(items)
                PhoneQueue.drop(ctx, items.length())
                PhoneLog.add(ctx, "mirror", true, "${items.length()} notifications uploaded", name)
            } catch (e: ApiException) {
                PhoneLog.add(ctx, "mirror", false, "upload refused: ${e.message}", name)
                return@withLock false
            } catch (e: IOException) {
                PhoneLog.add(ctx, "mirror", false, "node not reachable, ${PhoneQueue.size(ctx)} queued", name)
                return@withLock false
            }
        }
        true
    }
}

/** Mirrors posted notifications from the apps the user allowed to the home operator node. */
class MirrorService : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var retry: Job? = null
    private val seen = LinkedHashSet<String>()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            handle(sbn)
        } catch (_: Throwable) {
        }
    }

    private fun handle(sbn: StatusBarNotification) {
        val ctx = applicationContext
        if (!PhonePrefs.mirror(ctx)) return
        val pkg = sbn.packageName
        if (pkg == ctx.packageName || pkg !in PhonePrefs.allowed(ctx) || MirrorFilter.deniedPackage(pkg)) return
        if (PhoneNode.target(ctx) == null) return
        val n = sbn.notification
        if (MirrorFilter.skipped(n, sbn.isOngoing)) return
        val x = n.extras
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = (x.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: x.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty().trim()
        if (title.isEmpty() && text.isEmpty()) return
        if (MirrorFilter.looksLikeCode("$title $text")) return
        val dedupe = sbn.key + ":" + MessageDigest.getInstance("SHA-1").digest("$title\u0000$text".toByteArray()).take(6).joinToString("") { "%02x".format(it) }
        synchronized(seen) {
            if (!seen.add(dedupe)) return
            if (seen.size > 500) seen.remove(seen.first())
        }
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg
        }
        PhoneQueue.add(
            ctx, JSONObject().put("key", sbn.key).put("app", pkg).put("app_label", label).put("title", title.take(200))
                .put("text", text.take(500)).put("ts", sbn.postTime).put("category", n.category.orEmpty())
        )
        kick()
    }

    /** Upload soon; if the node is unreachable keep retrying once a minute while the listener is alive. */
    private fun kick() {
        if (retry?.isActive == true) return
        retry = scope.launch {
            delay(2000)
            while (PhoneQueue.size(applicationContext) > 0 && PhonePrefs.mirror(applicationContext)) {
                if (PhoneUpload.flush(applicationContext)) break
                delay(60_000)
            }
        }
    }

    override fun onListenerConnected() {
        if (PhoneQueue.size(applicationContext) > 0) kick()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
