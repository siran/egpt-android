package app.egpt.android.voice

import app.egpt.android.ui.Lang
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import app.egpt.android.R

/** The chat one widget is bound to. */
data class VoiceTarget(val nodeId: String, val chatId: String, val label: String, val nodeName: String)

/** Per-widget choice, keyed by appWidgetId. */
object VoiceWidgetPrefs {
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("voice-widgets", Context.MODE_PRIVATE)

    fun save(c: Context, id: Int, t: VoiceTarget) {
        p(c).edit().putString("n$id", t.nodeId).putString("c$id", t.chatId).putString("l$id", t.label)
            .putString("m$id", t.nodeName).apply()
    }

    fun get(c: Context, id: Int): VoiceTarget? {
        val pr = p(c)
        val n = pr.getString("n$id", null) ?: return null
        val chat = pr.getString("c$id", null) ?: return null
        return VoiceTarget(n, chat, pr.getString("l$id", "") ?: "", pr.getString("m$id", "") ?: "")
    }

    fun remove(c: Context, id: Int) {
        p(c).edit().remove("n$id").remove("c$id").remove("l$id").remove("m$id").apply()
    }
}

/** What the single recorder is doing, so every widget can draw it. Only the service writes it. */
object VoiceState {
    @Volatile var widgetId: Int = -1
    @Volatile var startedAt: Long = 0L // SystemClock.elapsedRealtime()
    val recording: Boolean get() = widgetId != -1
}

class VoiceWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { mgr.updateAppWidget(it, render(context, it)) }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        // Deleting the widget that is recording ends the recording without sending: the user removed its target.
        ids.forEach {
            if (VoiceState.widgetId == it) VoiceRecorderService.command(context, VoiceRecorderService.ACTION_CANCEL)
            VoiceWidgetPrefs.remove(context, it)
        }
    }

    companion object {
        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            mgr.getAppWidgetIds(ComponentName(ctx, VoiceWidgetProvider::class.java)).forEach {
                mgr.updateAppWidget(it, render(ctx, it))
            }
        }

        fun render(ctx: Context, id: Int): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.voice_widget)
            val t = VoiceWidgetPrefs.get(ctx, id)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val mine = VoiceState.widgetId == id
            v.setViewVisibility(R.id.vw_timer, View.GONE)
            v.setViewVisibility(R.id.vw_cancel, View.GONE)
            v.setTextViewText(R.id.vw_cancel, Lang.str(ctx, R.string.cancel))
            v.setInt(R.id.vw_root, "setBackgroundResource", R.drawable.voice_widget_bg)
            when {
                t == null -> {
                    v.setTextViewText(R.id.vw_title, Lang.str(ctx, R.string.widget_choose))
                    v.setTextViewText(R.id.vw_sub, Lang.str(ctx, R.string.widget_setup))
                    val i = Intent(ctx, VoiceWidgetConfigActivity::class.java)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).setData(Uri.parse("egpt://voice-config/$id"))
                    v.setOnClickPendingIntent(R.id.vw_root, PendingIntent.getActivity(ctx, id, i, flags))
                }
                mine -> {
                    v.setInt(R.id.vw_root, "setBackgroundResource", R.drawable.voice_widget_bg_rec)
                    v.setTextViewText(R.id.vw_title, Lang.str(ctx, R.string.widget_recording))
                    v.setTextViewText(R.id.vw_sub, Lang.str(ctx, R.string.widget_tap_send, t.label))
                    v.setViewVisibility(R.id.vw_timer, View.VISIBLE)
                    v.setChronometer(R.id.vw_timer, VoiceState.startedAt, null, true)
                    v.setViewVisibility(R.id.vw_cancel, View.VISIBLE)
                    v.setOnClickPendingIntent(R.id.vw_root, serviceIntent(ctx, id, VoiceRecorderService.ACTION_STOP))
                    v.setOnClickPendingIntent(R.id.vw_cancel, serviceIntent(ctx, id + 100000, VoiceRecorderService.ACTION_CANCEL))
                }
                else -> {
                    v.setTextViewText(R.id.vw_title, t.label)
                    v.setTextViewText(R.id.vw_sub, Lang.str(ctx, if (VoiceState.recording) R.string.widget_busy else R.string.widget_tap_record))
                    // Another widget while recording is never a stop: the activity just says so and finishes.
                    val i = Intent(ctx, VoiceStartActivity::class.java)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).setData(Uri.parse("egpt://voice-start/$id"))
                    v.setOnClickPendingIntent(R.id.vw_root, PendingIntent.getActivity(ctx, id, i, flags))
                }
            }
            return v
        }

        /** Via the receiver, not the service: a not-running service cannot always be started from a widget tap. */
        private fun serviceIntent(ctx: Context, req: Int, action: String): PendingIntent =
            PendingIntent.getBroadcast(
                ctx, req, Intent(ctx, VoiceActionReceiver::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
    }
}
