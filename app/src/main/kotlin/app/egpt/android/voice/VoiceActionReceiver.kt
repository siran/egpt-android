package app.egpt.android.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.egpt.android.data.OutboxSender
import app.egpt.android.data.PairingStore
import app.egpt.android.data.VoiceStore
import app.egpt.android.notify.Diag
import app.egpt.android.notify.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The one entry for taps that must work without the recorder service running: the widget's Stop/Cancel and the
 * notification actions Send/Delete. Stop/Cancel reach the service only while recording; otherwise the widgets are
 * just redrawn (they may be stale after a process death).
 */
class VoiceActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val app = ctx.applicationContext
        when (val a = i.action) {
            VoiceRecorderService.ACTION_STOP, VoiceRecorderService.ACTION_CANCEL -> {
                if (VoiceState.recording) VoiceRecorderService.command(app, a!!) else VoiceWidgetProvider.refreshAll(app)
            }
            ACTION_DELETE -> {
                val id = i.getStringExtra(EXTRA_ID) ?: return
                VoiceStore.find(app, id)?.let { VoiceStore.delete(app, it) }
                Notifier.cancelVoice(app, id)
            }
            ACTION_SEND -> {
                val id = i.getStringExtra(EXTRA_ID) ?: return
                val item = VoiceStore.release(app, id)
                Notifier.cancelVoice(app, id)
                if (item == null) return
                val node = PairingStore(app).get(item.nodeId) ?: return
                val pr = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        // Best effort inside the receiver's window; if it does not finish, the normal outbox trigger sends it.
                        withTimeoutOrNull(8000) { OutboxSender.flush(app, node) }
                    } catch (e: Exception) {
                        Diag.log(app, "voice: send from notification failed: ${e.message}")
                    } finally {
                        pr.finish()
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_SEND = "app.egpt.android.voice.SEND_HELD"
        const val ACTION_DELETE = "app.egpt.android.voice.DELETE_ITEM"
        const val EXTRA_ID = "clientId"
    }
}
