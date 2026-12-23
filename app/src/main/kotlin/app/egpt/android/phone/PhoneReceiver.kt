package app.egpt.android.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** The Stop buttons of the ring and of "is controlling the phone", and the ring's timed restore. Not exported: only this app's own PendingIntents reach it. */
class PhoneReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_RING_STOP -> Ring.stop(context)
            ACTION_CONTROL_STOP -> ScreenControl.stop(context)
        }
    }

    companion object {
        const val ACTION_RING_STOP = "app.egpt.android.phone.RING_STOP"
        const val ACTION_CONTROL_STOP = "app.egpt.android.phone.CONTROL_STOP"
    }
}
