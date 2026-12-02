package app.egpt.android.notify

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.egpt.android.data.PairingStore

object Notifications {
    fun start(ctx: Context) {
        try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, EventsService::class.java))
        } catch (_: Exception) {
        }
    }

    fun stop(ctx: Context) {
        ctx.stopService(Intent(ctx, EventsService::class.java))
    }

    fun setEnabled(ctx: Context, on: Boolean) {
        NotifyPrefs(ctx).enabled = on
        if (on) start(ctx) else stop(ctx)
    }

    /** Starts the service if the user enabled it and a node is paired. */
    fun ensureRunning(ctx: Context) {
        if (NotifyPrefs(ctx).enabled && PairingStore(ctx).load() != null) start(ctx)
    }
}
