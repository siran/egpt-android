package app.egpt.android

import android.app.Application
import app.egpt.android.data.CrashLog

class EgptApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        // A process that died mid-recording leaves a red widget behind; redraw from the (reset) state.
        try { app.egpt.android.voice.VoiceWidgetProvider.refreshAll(this) } catch (_: Exception) {}
    }
}
