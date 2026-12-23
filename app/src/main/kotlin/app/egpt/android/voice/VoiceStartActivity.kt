package app.egpt.android.voice

import app.egpt.android.ui.Lang
import android.content.Context
import app.egpt.android.R
import android.Manifest
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/**
 * Translucent hop between the widget tap and the recorder. An activity the user just tapped into counts as
 * "visible", which is what lets a foreground service of type microphone start (Android 11+ refuses it from the
 * background). It asks for the microphone if needed, starts the service and finishes at once.
 */
class VoiceStartActivity : Activity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(Lang.wrap(base))
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (app.egpt.android.call.CallHub.active) {
            Toast.makeText(this, getString(R.string.call_active_no_record), Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        if (VoiceState.recording) {
            Toast.makeText(this, getString(R.string.already_recording), Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            go()
        } else {
            val perms = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
            else arrayOf(Manifest.permission.RECORD_AUDIO)
            requestPermissions(perms, 1)
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        val mic = perms.indexOf(Manifest.permission.RECORD_AUDIO)
        if (mic >= 0 && res.getOrNull(mic) == PackageManager.PERMISSION_GRANTED) go()
        else {
            Toast.makeText(this, getString(R.string.mic_needed), Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun go() {
        val t = VoiceWidgetPrefs.get(this, widgetId)
        if (t == null) Toast.makeText(this, getString(R.string.choose_chat_first), Toast.LENGTH_SHORT).show()
        else VoiceRecorderService.start(this, widgetId, t)
        finish()
    }
}
