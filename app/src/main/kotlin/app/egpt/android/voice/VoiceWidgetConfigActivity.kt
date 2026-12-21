package app.egpt.android.voice

import app.egpt.android.ui.Lang
import android.content.Context
import app.egpt.android.R
import androidx.compose.ui.res.stringResource
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.egpt.android.data.ChatCache
import app.egpt.android.data.NOTES_CHAT
import app.egpt.android.data.NotesSync
import app.egpt.android.data.PairingStore
import app.egpt.android.net.display

/** Lists the known chats of every paired node (as OfflineChats does) and binds the widget to the one picked. */
class VoiceWidgetConfigActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(Lang.wrap(base))
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        setResult(Activity.RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        val nodes = PairingStore(this).all()
        val rows = nodes.flatMap { n -> ChatCache.load(this, n.id).map { n to it } }.sortedByDescending { it.second.lastTs }
        // Notes: saved on the node the notes sync with first (the home node), so only offered when there is one.
        val notesNode = NotesSync.syncNodes(this).firstOrNull()
        val pick = { target: VoiceTarget ->
            VoiceWidgetPrefs.save(this, id, target)
            AppWidgetManager.getInstance(this).updateAppWidget(id, VoiceWidgetProvider.render(this, id))
            setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
            finish()
        }
        setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    Text(stringResource(R.string.widget_which), style = MaterialTheme.typography.titleMedium)
                    if (notesNode != null) {
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                pick(VoiceTarget(notesNode.id, NOTES_CHAT, Lang.str(this@VoiceWidgetConfigActivity, R.string.widget_notes), notesNode.nodeName))
                            }.padding(vertical = 12.dp)
                        ) {
                            Text(stringResource(R.string.widget_notes), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.widget_notes_sub), style = MaterialTheme.typography.bodySmall)
                        }
                        HorizontalDivider()
                    }
                    if (rows.isEmpty() && notesNode == null) {
                        Text(
                            stringResource(R.string.widget_open_once),
                            Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyMedium
                        )
                    } else LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        items(rows) { (n, chat) ->
                            Column(
                                Modifier.fillMaxWidth().clickable {
                                    VoiceWidgetPrefs.save(this@VoiceWidgetConfigActivity, id, VoiceTarget(n.id, chat.id, chat.display(), n.nodeName))
                                    val mgr = AppWidgetManager.getInstance(this@VoiceWidgetConfigActivity)
                                    mgr.updateAppWidget(id, VoiceWidgetProvider.render(this@VoiceWidgetConfigActivity, id))
                                    setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                                    finish()
                                }.padding(vertical = 12.dp)
                            ) {
                                Text(chat.display(), style = MaterialTheme.typography.bodyLarge)
                                Text(n.nodeName, style = MaterialTheme.typography.bodySmall)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}
