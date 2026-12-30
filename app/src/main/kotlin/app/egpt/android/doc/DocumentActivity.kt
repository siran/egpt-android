package app.egpt.android.doc

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import app.egpt.android.R
import app.egpt.android.ui.DocActions
import app.egpt.android.ui.DocContent
import app.egpt.android.ui.DocDialogs
import app.egpt.android.ui.EgptTheme
import app.egpt.android.ui.Lang
import app.egpt.android.ui.ThemeState

/** A text file another app asked to open. It reaches nothing of the app's own: no ViewModel, node or notes. */
class DocumentActivity : ComponentActivity() {
    private val vm: DocViewModel by viewModels()

    private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        vm.saveCopy(r.data?.data?.takeIf { r.resultCode == RESULT_OK && DocIo.allowed(this, it) })
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(Lang.wrap(base))
    }

    override fun onCreate(b: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(b)
        ThemeState.paintWindow(this)
        vm.start(intent, b)
        val actions = DocActions(
            back = vm::leave, edit = vm::edit, view = vm::view, source = vm::source, save = ::save, copy = ::saveCopy,
            saveAndClose = { vm.thenClose(); save() }, discard = vm::discard, utf8 = vm::saveAsUtf8, dismiss = vm::dismiss
        )
        setContent {
            EgptTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                        val ui = vm.ui
                        BackHandler { vm.leave() }
                        LaunchedEffect(ui.done) { if (ui.done) finish() }
                        DocContent(ui, vm.editor, vm.dirty, vm.canEdit, actions)
                        DocDialogs(ui, actions)
                    }
                }
            }
        }
    }

    private fun save() {
        if (vm.ui.writable) vm.save() else saveCopy()
    }

    private fun saveCopy() {
        val name = vm.ui.name
        // A type that does not match the name makes the picker add a second extension.
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(DocLogic.extension(name)) ?: "application/octet-stream"
        try {
            picker.launch(
                Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type).putExtra(Intent.EXTRA_TITLE, name)
            )
        } catch (_: Exception) {
            vm.saveCopy(null)
            vm.say(R.string.doc_save_failed)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        vm.again(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        vm.saveState(outState)
    }

    override fun onDestroy() {
        if (isFinishing) vm.closed()
        super.onDestroy()
    }
}
