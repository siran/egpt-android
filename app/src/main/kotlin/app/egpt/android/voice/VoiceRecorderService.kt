package app.egpt.android.voice

import app.egpt.android.ui.Lang
import app.egpt.android.R
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.NotificationCompat
import app.egpt.android.data.OutboxSender
import app.egpt.android.data.PairingStore
import app.egpt.android.data.VoiceItem
import app.egpt.android.data.VoiceQueue
import app.egpt.android.data.VoiceStore
import app.egpt.android.notify.CH_VOICE
import app.egpt.android.notify.Diag
import app.egpt.android.notify.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/**
 * The one recorder. START opens the mic (foreground service, type microphone), STOP queues the note and flushes
 * the outbox, CANCEL throws it away. One recording at a time: a START while recording is ignored.
 */
class VoiceRecorderService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var rec: MediaRecorder? = null
    private var file: File? = null
    private var target: VoiceTarget? = null
    private var mime = ""
    private var sending = 0
    private val autoStop = Runnable { finish(send = true, held = true) }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            ACTION_START -> start(i)
            ACTION_STOP -> finish(send = true)
            ACTION_CANCEL -> finish(send = false)
            else -> if (rec == null) stopSelfIfIdle()
        }
        return START_NOT_STICKY
    }

    private fun start(i: Intent) {
        val widget = i.getIntExtra(EXTRA_WIDGET, -1)
        val t = VoiceTarget(i.getStringExtra("node") ?: "", i.getStringExtra("chat") ?: "", i.getStringExtra("label") ?: "", i.getStringExtra("nodeName") ?: "")
        if (rec != null) return // one recorder: the widget/activity already refuse this, keep the running note
        Notifier.ensureChannels(this)
        val ogg = Build.VERSION.SDK_INT >= 29
        mime = if (ogg) "audio/ogg" else "audio/mp4"
        val f = File(cacheDir, "voice-rec-${System.currentTimeMillis()}." + if (ogg) "ogg" else "m4a")
        var r: MediaRecorder? = null
        try {
            // May be refused (ForegroundServiceStartNotAllowedException, SecurityException): handled below, no crash.
            enterForeground(notification(t.label.ifBlank { "chat" }, SystemClock.elapsedRealtime(), recording = true))
            @Suppress("DEPRECATION")
            r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            if (ogg) {
                r.setOutputFormat(MediaRecorder.OutputFormat.OGG)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
                r.setAudioSamplingRate(48000)
                r.setAudioEncodingBitRate(32000)
            } else {
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioSamplingRate(44100)
                r.setAudioEncodingBitRate(64000)
            }
            r.setAudioChannels(1)
            r.setOutputFile(f.path)
            r.prepare()
            r.start()
            rec = r
        } catch (e: Exception) {
            Diag.log(this, "voice: could not start recording: ${e.javaClass.simpleName}: ${e.message}")
            try { r?.release() } catch (_: Exception) {}
            f.delete()
            main.post { Toast.makeText(applicationContext, Lang.str(this, R.string.rec_start_failed), Toast.LENGTH_SHORT).show() }
            stopSelfIfIdle(force = true)
            return
        }
        file = f
        target = t
        VoiceState.startedAt = SystemClock.elapsedRealtime()
        VoiceState.widgetId = widget
        VoiceWidgetProvider.refreshAll(this)
        main.postDelayed(autoStop, VoiceQueue.MAX_MS)
    }

    private fun finish(send: Boolean, held: Boolean = false) {
        val r = rec
        val f = file
        val t = target
        if (r == null || f == null || t == null) {
            // Not recording (process died and restarted): make sure no widget stays red.
            VoiceWidgetProvider.refreshAll(this)
            stopSelfIfIdle(); return
        }
        main.removeCallbacks(autoStop)
        val ms = SystemClock.elapsedRealtime() - VoiceState.startedAt
        var ok = true
        try { r.stop() } catch (e: RuntimeException) { ok = false } // stop() throws when no audio was captured
        try { r.release() } catch (_: Exception) {}
        rec = null; file = null; target = null
        VoiceState.widgetId = -1
        VoiceWidgetProvider.refreshAll(this)
        if (!send || !ok || VoiceQueue.tooShort(ms)) {
            f.delete()
            Diag.log(this, "voice: discarded (${if (!send) "cancelled" else if (!ok) "no audio" else "too short, ${ms}ms"})")
            stopSelfIfIdle()
            return
        }
        val item = VoiceItem(t.nodeId, t.chatId, t.label, UUID.randomUUID().toString(), mime, System.currentTimeMillis(), t.nodeName, held = held)
        VoiceStore.enqueue(this, f, item)
        if (held) {
            // The 10 minute limit: nothing goes out until the user says so.
            Notifier.ensureChannels(this)
            Notifier.voiceHeld(this, item.clientId, t.label)
            Diag.log(this, "voice: stopped at 10 min, held for ${t.label}")
            stopSelfIfIdle()
            return
        }
        val node = PairingStore(this).get(t.nodeId)
        sending++
        // Only the notification changes: a second startForeground(type microphone) can be refused in the background (API 34+).
        getSystemService(android.app.NotificationManager::class.java).notify(NOTIF_ID, sendingNotification(t.label))
        scope.launch {
            try {
                // The same flush as everything else in the outbox: sent now if the node answers, else it waits.
                if (node != null) OutboxSender.flush(applicationContext, node)
            } catch (e: Exception) {
                Diag.log(applicationContext, "voice: flush failed: ${e.message}")
            }
            // Only a note that is still waiting and retryable gets "saved"; a refused one already has its own notification.
            if (VoiceStore.isPending(applicationContext, item.clientId)) Notifier.voiceSaved(applicationContext, item.clientId, t.nodeName)
            main.post { sending--; stopSelfIfIdle() }
        }
    }

    private fun stopSelfIfIdle(force: Boolean = false) {
        if (force || (rec == null && sending == 0)) {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
            stopSelf()
        }
    }

    private fun enterForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(NOTIF_ID, n)
    }

    private fun action(act: String, label: String, req: Int) = NotificationCompat.Action.Builder(
        0, label, PendingIntent.getService(this, req, Intent(this, VoiceRecorderService::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    ).build()

    private fun notification(label: String, startedAtElapsed: Long, recording: Boolean): Notification {
        Notifier.ensureChannels(this)
        val wall = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - startedAtElapsed)
        return NotificationCompat.Builder(this, CH_VOICE)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(Lang.str(this, R.string.recording_note))
            .setContentText(Lang.str(this, R.string.to_label, label))
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setWhen(wall).setUsesChronometer(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(action(ACTION_STOP, Lang.str(this, R.string.stop_send), 1))
            .addAction(action(ACTION_CANCEL, Lang.str(this, R.string.cancel), 2))
            .build()
    }

    private fun sendingNotification(label: String): Notification =
        NotificationCompat.Builder(this, CH_VOICE)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(Lang.str(this, R.string.sending_note)).setContentText(Lang.str(this, R.string.to_label, label))
            .setOngoing(true).setSilent(true).build()

    override fun onDestroy() {
        main.removeCallbacks(autoStop)
        // Killed mid-recording: nothing half-written is kept or sent.
        try { rec?.release() } catch (_: Exception) {}
        file?.delete()
        rec = null
        VoiceState.widgetId = -1
        VoiceWidgetProvider.refreshAll(this)
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "app.egpt.android.voice.START"
        const val ACTION_STOP = "app.egpt.android.voice.STOP"
        const val ACTION_CANCEL = "app.egpt.android.voice.CANCEL"
        const val EXTRA_WIDGET = "widget"
        private const val NOTIF_ID = 0x564F4943

        /** Called from VoiceStartActivity, while it is visible. */
        fun start(ctx: Context, widgetId: Int, t: VoiceTarget) {
            val i = Intent(ctx, VoiceRecorderService::class.java).setAction(ACTION_START)
                .putExtra(EXTRA_WIDGET, widgetId).putExtra("node", t.nodeId).putExtra("chat", t.chatId)
                .putExtra("label", t.label).putExtra("nodeName", t.nodeName)
            ctx.startForegroundService(i)
        }

        /** STOP or CANCEL for a service that is already running; a no-op if it is not. */
        fun command(ctx: Context, action: String) {
            if (!VoiceState.recording) return
            ctx.startService(Intent(ctx, VoiceRecorderService::class.java).setAction(action))
        }
    }
}
