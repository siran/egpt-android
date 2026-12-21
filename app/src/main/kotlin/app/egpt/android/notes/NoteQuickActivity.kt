package app.egpt.android.notes

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import app.egpt.android.AppViewModel
import app.egpt.android.data.NotesSync
import app.egpt.android.ui.EgptTheme
import app.egpt.android.ui.Lang
import app.egpt.android.ui.NoteEditScreen
import app.egpt.android.ui.ThemeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The note editor alone, in its own task: no tabs, no WebView, no node probes. Opened by [NoteWidgetProvider]. */
class NoteQuickActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(Lang.wrap(base))
    }

    override fun onCreate(b: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(b)
        ThemeState.paintWindow(this)
        setContent {
            EgptTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                        NoteEditScreen(vm, null, quick = true) { finish() }
                    }
                }
            }
        }
    }

    /** The note is saved by now (its ON_STOP effect runs inside super.onStop). The VM's own delayed sync dies with the activity, so push it here. */
    override fun onStop() {
        super.onStop()
        val app = applicationContext
        CoroutineScope(Dispatchers.IO).launch { try { NotesSync.syncAll(app) } catch (_: Exception) {} }
    }
}
