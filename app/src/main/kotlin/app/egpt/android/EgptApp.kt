package app.egpt.android

import android.app.Application
import app.egpt.android.data.CrashLog

class EgptApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
    }
}
