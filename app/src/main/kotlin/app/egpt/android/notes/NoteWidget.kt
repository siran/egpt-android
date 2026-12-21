package app.egpt.android.notes

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.egpt.android.R
import app.egpt.android.ui.Lang

/** Home-screen shortcut: one tap opens [NoteQuickActivity] on a new blank note. No per-widget state. */
class NoteWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { mgr.updateAppWidget(it, render(context)) }
    }

    private fun render(ctx: Context): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.note_widget)
        v.setTextViewText(R.id.nw_title, Lang.str(ctx, R.string.note_widget_title))
        v.setTextViewText(R.id.nw_sub, Lang.str(ctx, R.string.note_widget_sub))
        // New task, cleared: each tap starts a blank note, never resumes an old one (it saved itself on stop).
        val i = Intent(ctx, NoteQuickActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        v.setOnClickPendingIntent(
            R.id.nw_root,
            PendingIntent.getActivity(ctx, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        )
        return v
    }
}
