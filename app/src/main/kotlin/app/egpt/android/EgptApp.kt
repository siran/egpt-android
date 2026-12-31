package app.egpt.android

import android.app.Application
import app.egpt.android.data.CrashLog

class EgptApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        // Existing installs: the window theme follows the app's Theme choice from the first frame (API 31+).
        app.egpt.android.ui.ThemeState.applyNightMode(this)
        // A process that died mid-recording leaves a red widget behind; redraw from the (reset) state.
        try { app.egpt.android.voice.VoiceWidgetProvider.refreshAll(this) } catch (_: Exception) {}
        // A process that died while the phone was ringing left the alarm volume up.
        try { app.egpt.android.phone.Ring.restoreIfInterrupted(this) } catch (_: Exception) {}
        // A held (10 min) or refused voice note whose notification was swiped away gets it back: Send/Delete live only there.
        try {
            val waiting = app.egpt.android.data.VoiceStore.pending(this).filter { !it.sendable }
            if (waiting.isNotEmpty()) app.egpt.android.notify.Notifier.ensureChannels(this)
            waiting.forEach {
                if (it.failed.isNotEmpty()) app.egpt.android.notify.Notifier.voiceFailed(this, it.clientId, it.label, it.failed, it.isNoteFile)
                else app.egpt.android.notify.Notifier.voiceHeld(this, it.clientId, it.label)
            }
        } catch (_: Exception) {}
    }
}
