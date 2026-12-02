package app.egpt.android.notify

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.egpt.android.data.PairingStore

object Notifications {
    /** Starts the service; returns the exception if the system refused, after recording it. */
    fun start(ctx: Context): Throwable? = try {
        Diag.log(ctx, "startForegroundService requested")
        ContextCompat.startForegroundService(ctx, Intent(ctx, EventsService::class.java))
        null
    } catch (t: Throwable) {
        Diag.error(ctx, "startForegroundService", t)
        Diag.setState(ctx, "stopped: start refused (${t.javaClass.simpleName})")
        t
    }

    fun stop(ctx: Context) {
        ctx.stopService(Intent(ctx, EventsService::class.java))
        Diag.setState(ctx, "stopped: switched off")
    }

    fun setEnabled(ctx: Context, on: Boolean): Throwable? {
        NotifyPrefs(ctx).enabled = on
        return if (on) start(ctx) else { stop(ctx); null }
    }

    /** Starts the service if the user enabled it and a node is paired. */
    fun ensureRunning(ctx: Context) {
        if (NotifyPrefs(ctx).enabled && PairingStore(ctx).all().any { it.notify } && !EventsService.running) start(ctx)
    }
}
