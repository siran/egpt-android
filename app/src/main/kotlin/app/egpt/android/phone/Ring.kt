package app.egpt.android.phone

import android.app.AlarmManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper

/**
 * Finds the phone: the alarm sound loops on the alarm stream (it sounds with the ringer silent) at full volume for a while.
 * It plays inside the process that EventsService keeps alive, so no second foreground service is started. The volume before is
 * kept in preferences and put back by Stop, by the timer, or, after a process restart, at the next start of the app.
 */
object Ring {
    private const val PREFS = "phone_ring"
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var stopper: Runnable? = null

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val ringing: Boolean get() = player != null

    private fun volumeRange(am: AudioManager): Pair<Int, Int> =
        (if (android.os.Build.VERSION.SDK_INT >= 28) am.getStreamMinVolume(AudioManager.STREAM_ALARM) else 0) to am.getStreamMaxVolume(AudioManager.STREAM_ALARM)

    /** Starts at once and returns: the node's request is answered now, not when the ring ends. */
    fun start(ctx: Context, node: String, seconds: Int): Outcome {
        val app = ctx.applicationContext
        val am = app.getSystemService(AudioManager::class.java)
        val (min, max) = volumeRange(am)
        val prefs = p(app)
        val before = am.getStreamVolume(AudioManager.STREAM_ALARM)
        // A ring already running keeps the volume saved before the first one.
        val saved = if (prefs.contains("volume") && ringing) prefs.getInt("volume", before) else before
        stopSound()
        prefs.edit().putInt("volume", saved).putLong("until", System.currentTimeMillis() + seconds * 1000L).apply()
        try {
            am.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
        } catch (e: SecurityException) {
            prefs.edit().clear().apply()
            return Outcome.err("Android refused to raise the alarm volume: ${e.message}")
        }
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        try {
            val mp = MediaPlayer()
            player = mp
            mp.apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(app, uri)
                isLooping = true
                prepare()
                start()
            }
        } catch (e: Exception) {
            stop(app)
            return Outcome.err("could not play the alarm sound: ${e.message}")
        }
        val r = Runnable { stop(app) }
        stopper = r
        handler.postDelayed(r, seconds * 1000L)
        scheduleRestore(app, seconds)
        PhoneNotices.ring(app, node, seconds)
        val now = am.getStreamVolume(AudioManager.STREAM_ALARM)
        val data = mutableMapOf<String, Any?>(
            "ringing" to true, "seconds" to seconds,
            "alarm_volume_before_percent" to PhoneControls.percentOf(saved, min, max),
            "alarm_volume_now_percent" to PhoneControls.percentOf(now, min, max),
            "stop" to "the Stop button of the notification, or the end of the time; the volume is restored then"
        )
        if (now != max) data["note"] = "the alarm volume did not reach its maximum; it may be limited by the system"
        val dnd = PhoneControls.choiceOfFilter(app.getSystemService(android.app.NotificationManager::class.java).currentInterruptionFilter)
        if (dnd == "total") data["warning"] = "Do Not Disturb is on total silence: it may mute even the alarm stream"
        return Outcome.ok(data, log = "ring ${seconds}s", notice = "ring for ${seconds}s")
    }

    private fun scheduleRestore(ctx: Context, seconds: Int) {
        try {
            ctx.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + seconds * 1000L + 2000L,
                PhoneNotices.broadcast(ctx, PhoneReceiver.ACTION_RING_STOP, 1)
            )
        } catch (_: Exception) {}
    }

    private fun stopSound() {
        stopper?.let { handler.removeCallbacks(it) }
        stopper = null
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
    }

    /** Silence, the notification gone, the alarm volume back where it was. Safe to call when nothing rings. */
    fun stop(ctx: Context) {
        val app = ctx.applicationContext
        stopSound()
        PhoneNotices.cancel(app, PhoneNotices.ID_RING)
        restore(app)
        try { app.getSystemService(AlarmManager::class.java).cancel(PhoneNotices.broadcast(app, PhoneReceiver.ACTION_RING_STOP, 1)) } catch (_: Exception) {}
    }

    private fun restore(ctx: Context) {
        val prefs = p(ctx)
        if (!prefs.contains("volume")) return
        val v = prefs.getInt("volume", -1)
        prefs.edit().clear().apply()
        if (v < 0) return
        try { ctx.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, v, 0) } catch (_: Exception) {}
    }

    /** A process that died while ringing left the volume up and the sound gone: put the volume back. Call at app start. */
    fun restoreIfInterrupted(ctx: Context) {
        if (!ringing) restore(ctx.applicationContext)
    }
}
