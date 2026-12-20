package app.egpt.android.notify

import app.egpt.android.ui.Lang
import app.egpt.android.R
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import app.egpt.android.data.PairingStore
import app.egpt.android.net.NodeApi
import app.egpt.android.net.describeError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID

/** Handles the Reply and Mute actions on message notifications. */
class NotifyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val chat = ChatRef(
            intent.getStringExtra(EXTRA_CHAT) ?: return,
            intent.getStringExtra("title").orEmpty(),
            intent.getStringExtra("being").orEmpty(),
            intent.getStringExtra("emoji").orEmpty(),
            intent.getStringExtra(EXTRA_NODE).orEmpty(),
            intent.getStringExtra("nodeName").orEmpty()
        )
        when (intent.action) {
            ACTION_MUTE -> {
                NotifyPrefs(context).setMuted(chat.key, true)
                Notifier.cancelChat(context, chat.key)
            }
            ACTION_REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()?.trim()
                if (text.isNullOrBlank()) return
                val nid = intent.getIntExtra("nid", 0)
                val summary = intent.getBooleanExtra("summary", false)
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    val body = try {
                        val p = PairingStore(context).get(chat.nodeId) ?: throw IllegalStateException("Node no longer paired")
                        NodeApi(p.url, p.token).send(chat.id, text, UUID.randomUUID().toString())
                        Lang.str(context, R.string.you_said, text)
                    } catch (e: Exception) {
                        Lang.str(context, R.string.reply_failed, describeError(e))
                    }
                    Notifier.showReply(context, chat, nid, summary, body)
                    pending.finish()
                }
            }
        }
    }
}

/** Restarts the connection after boot and after the app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Notifications.ensureRunning(context)
        }
    }
}
