package app.egpt.android.phone

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.egpt.android.MainActivity
import app.egpt.android.R
import app.egpt.android.ui.Lang

/** Every notification of the phone manager: what changed, a tap to open, the ring, the "being is controlling" line. */
object PhoneNotices {
    const val CH_CHANGES = "phone_changes"
    const val CH_RING = "phone_ring"
    const val CH_CONTROL = "phone_control"
    const val CH_OPEN = "phone_open"
    const val ID_RING = 7101
    const val ID_CONTROL = 7102
    const val ID_OPEN = 7103
    private const val ID_CHANGED_BASE = 7200
    private var changedSeq = 0

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_CHANGES, Lang.str(ctx, R.string.ch_phone_changes), NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null) })
        nm.createNotificationChannel(NotificationChannel(CH_RING, Lang.str(ctx, R.string.ch_phone_ring), NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) })
        nm.createNotificationChannel(NotificationChannel(CH_CONTROL, Lang.str(ctx, R.string.ch_phone_control), NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null) })
        nm.createNotificationChannel(NotificationChannel(CH_OPEN, Lang.str(ctx, R.string.ch_phone_open), NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun post(ctx: Context, id: Int, n: android.app.Notification) {
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (_: SecurityException) {}
    }

    fun cancel(ctx: Context, id: Int) {
        try { NotificationManagerCompat.from(ctx).cancel(id) } catch (_: Exception) {}
    }

    fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** An explicit broadcast to [PhoneReceiver]; immutable, as nothing fills it in later. */
    fun broadcast(ctx: Context, action: String, code: Int): PendingIntent = PendingIntent.getBroadcast(
        ctx, code, Intent(ctx, PhoneReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** "kg changed: media volume 40% → 10%": quiet, one per change, so nothing changes unseen. */
    fun changed(ctx: Context, node: String, what: String) {
        ensureChannels(ctx)
        val text = Lang.str(ctx, R.string.phone_changed, node, what)
        changedSeq = (changedSeq + 1) % 50
        post(ctx, ID_CHANGED_BASE + changedSeq, NotificationCompat.Builder(ctx, CH_CHANGES)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(text).setContentIntent(openApp(ctx)).setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW).setSilent(true).build())
    }

    /** The page or app cannot be opened from the background: this notification opens it when tapped. */
    fun tapToOpen(ctx: Context, node: String, what: String, target: Intent) {
        ensureChannels(ctx)
        val tap = PendingIntent.getActivity(ctx, ID_OPEN, target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        post(ctx, ID_OPEN, NotificationCompat.Builder(ctx, CH_OPEN)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(Lang.str(ctx, R.string.phone_open_title, node, what))
            .setContentText(Lang.str(ctx, R.string.phone_open_text))
            .setContentIntent(tap).setAutoCancel(true).build())
    }

    fun ring(ctx: Context, node: String, seconds: Int) {
        ensureChannels(ctx)
        val text = Lang.str(ctx, R.string.ring_text, node, seconds)
        post(ctx, ID_RING, NotificationCompat.Builder(ctx, CH_RING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(Lang.str(ctx, R.string.ring_title))
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_ALARM).setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(openApp(ctx))
            .addAction(0, Lang.str(ctx, R.string.stop), broadcast(ctx, PhoneReceiver.ACTION_RING_STOP, 1))
            .build())
    }

    fun controlling(ctx: Context, node: String) {
        ensureChannels(ctx)
        post(ctx, ID_CONTROL, NotificationCompat.Builder(ctx, CH_CONTROL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(Lang.str(ctx, R.string.control_notice, node))
            .setCategory(NotificationCompat.CATEGORY_SERVICE).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(openApp(ctx))
            .addAction(0, Lang.str(ctx, R.string.stop), broadcast(ctx, PhoneReceiver.ACTION_CONTROL_STOP, 2))
            .build())
    }
}
