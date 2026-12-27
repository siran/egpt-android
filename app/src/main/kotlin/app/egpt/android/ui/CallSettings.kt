package app.egpt.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import app.egpt.android.call.CallTurnLog
import app.egpt.android.call.PhoneRecognizers
import app.egpt.android.call.PhoneSupportCheck
import app.egpt.android.call.SttLang
import app.egpt.android.call.SttLangs
import app.egpt.android.call.SttReason
import app.egpt.android.call.SttState
import app.egpt.android.call.SttSupport
import app.egpt.android.call.SttWay
import kotlinx.coroutines.delay
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.egpt.android.R
import app.egpt.android.call.CallPrefs

/** Where the call sounds and where speech is written down, for the main screen. */
@Composable
internal fun callSummary(): String {
    val ctx = LocalContext.current
    val sound = stringResource(if (CallPrefs.speaker(ctx)) R.string.call_speaker else R.string.call_earpiece)
    val words = if (CallPrefs.stt(ctx) == SttWay.Phone) stringResource(langName(CallPrefs.sttLang(ctx))) else stringResource(R.string.call_summary_node)
    return "$sound, $words"
}

/** The rows of the call's settings: how long a silence ends what he says, and hearing him while the app speaks. */
@Composable
internal fun CallSettingsRows() {
    val ctx = LocalContext.current
    var silence by remember { mutableStateOf(CallPrefs.silenceMs(ctx)) }
    var bargeIn by remember { mutableStateOf(CallPrefs.bargeIn(ctx)) }
    var pick by remember { mutableStateOf(false) }
    NavRow(stringResource(R.string.call_silence), stringResource(R.string.call_seconds, silence / 1000.0)) { pick = true }
    Text(stringResource(R.string.call_silence_text), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
    val echo = try { AcousticEchoCanceler.isAvailable() } catch (e: Exception) { false }
    LabelSwitch(stringResource(R.string.call_barge_in), bargeIn && echo) {
        bargeIn = it
        CallPrefs.setBargeIn(ctx, it)
    }
    Text(
        stringResource(if (echo) R.string.call_barge_in_text else R.string.call_barge_in_unavailable),
        style = androidx.compose.material3.MaterialTheme.typography.bodySmall
    )
    SpeechToTextRows()
    TurnsRow()
    if (pick) AlertDialog(
        onDismissRequest = { pick = false },
        title = { Text(stringResource(R.string.call_silence)) },
        text = {
            Column {
                CallPrefs.silenceChoices.forEach { ms ->
                    val choose = { silence = ms; CallPrefs.setSilenceMs(ctx, ms); pick = false }
                    Row(Modifier.fillMaxWidth().clickable { choose() }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = ms == silence, onClick = { choose() })
                        Text(stringResource(R.string.call_seconds, ms / 1000.0))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { pick = false }) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun SpeechToTextRows() {
    val ctx = LocalContext.current
    var way by remember { mutableStateOf(CallPrefs.stt(ctx)) }
    var lang by remember { mutableStateOf(CallPrefs.sttLang(ctx)) }
    var pickWay by remember { mutableStateOf(false) }
    var pickLang by remember { mutableStateOf(false) }
    val small = MaterialTheme.typography.bodySmall
    NavRow(stringResource(R.string.call_stt), stringResource(if (way == SttWay.Phone) R.string.call_stt_phone else R.string.call_stt_node)) { pickWay = true }
    Text(stringResource(if (way == SttWay.Phone) R.string.call_stt_phone_text else R.string.call_stt_node_text), style = small)
    if (way == SttWay.Phone) {
        NavRow(stringResource(R.string.call_stt_lang), stringResource(langName(lang))) { pickLang = true }
        Text(stringResource(R.string.call_stt_lang_text), style = small)
        PhoneSttStatus(lang)
    }
    if (pickWay) AlertDialog(
        onDismissRequest = { pickWay = false },
        title = { Text(stringResource(R.string.call_stt)) },
        text = {
            Column {
                listOf(SttWay.Node to R.string.call_stt_node, SttWay.Phone to R.string.call_stt_phone).forEach { (w, label) ->
                    val choose = { way = w; CallPrefs.setStt(ctx, w); pickWay = false }
                    Row(Modifier.fillMaxWidth().clickable { choose() }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = w == way, onClick = { choose() })
                        Text(stringResource(label))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { pickWay = false }) { Text(stringResource(R.string.cancel)) } }
    )
    if (pickLang) AlertDialog(
        onDismissRequest = { pickLang = false },
        title = { Text(stringResource(R.string.call_stt_lang)) },
        text = {
            Column {
                SttLang.entries.forEach { l ->
                    val choose = { lang = l; CallPrefs.setSttLang(ctx, l); pickLang = false }
                    Row(Modifier.fillMaxWidth().clickable { choose() }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = l == lang, onClick = { choose() })
                        Text(stringResource(langName(l)))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { pickLang = false }) { Text(stringResource(R.string.cancel)) } }
    )
}

private fun langName(l: SttLang) = when (l) {
    SttLang.Auto -> R.string.call_lang_auto
    SttLang.Es -> R.string.call_lang_es
    SttLang.En -> R.string.call_lang_en
}

/** The state of the phone's language models for [lang], with the button that downloads what is missing. */
@Composable
private fun PhoneSttStatus(lang: SttLang) {
    val ctx = LocalContext.current
    val sdk = Build.VERSION.SDK_INT
    val recognizer = remember { sdk >= 33 && PhoneRecognizers.available(ctx) }
    var support by remember { mutableStateOf<SttSupport?>(null) }
    var failed by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var pct by remember { mutableIntStateOf(-1) }
    var nonce by remember { mutableIntStateOf(0) }
    LaunchedEffect(nonce) {
        if (sdk >= 33 && recognizer) PhoneSupportCheck.check(ctx) { s -> support = s; failed = s == null }
    }
    val st = SttLangs.status(sdk, recognizer, support, failed, lang, downloading)
    // A download the recognizer only scheduled gives no news: look again now and then.
    LaunchedEffect(st.state, nonce) { if (st.state == SttState.Downloading) { delay(5000); nonce++ } }
    val names = st.missing.map { stringResource(if (it == "es") R.string.call_lang_es else R.string.call_lang_en) }.joinToString(", ")
    val text = when (st.state) {
        SttState.Checking -> stringResource(R.string.call_stt_checking)
        SttState.Available -> stringResource(R.string.call_stt_available)
        SttState.Downloading -> if (pct >= 0) stringResource(R.string.call_stt_downloading_pct, pct) else stringResource(R.string.call_stt_downloading)
        SttState.Missing -> stringResource(R.string.call_stt_missing, names)
        SttState.NotSupported -> when (st.reason) {
            SttReason.OldAndroid -> stringResource(R.string.call_stt_old)
            SttReason.NoRecognizer -> stringResource(R.string.call_stt_none)
            SttReason.LanguageNotOffered -> stringResource(R.string.call_stt_no_lang, names)
            else -> stringResource(R.string.call_stt_check_failed)
        }
    }
    Text(text, style = MaterialTheme.typography.bodySmall)
    if (st.state == SttState.Missing && sdk >= 33) {
        Button(onClick = {
            downloading = true; pct = -1
            PhoneSupportCheck.download(ctx, st.missing.map { SttLangs.tagFor(it, support) }, { pct = it }, { downloading = false; nonce++ })
        }) { Text(stringResource(R.string.call_stt_download)) }
    }
}

/** The last call's turn lines: stages and the way used, never what was said. */
@Composable
private fun TurnsRow() {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var lines by remember { mutableStateOf(emptyList<String>()) }
    NavRow(stringResource(R.string.call_turns), stringResource(R.string.call_turns_count, CallTurnLog.lines(ctx).size)) { lines = CallTurnLog.lines(ctx); open = true }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.call_turns)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.call_turns_text), style = MaterialTheme.typography.bodySmall)
                if (lines.isEmpty()) Text(stringResource(R.string.call_turns_none))
                SelectionContainer { Text(lines.joinToString("\n\n"), fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
            }
        },
        dismissButton = {
            TextButton(onClick = {
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("call turns", lines.joinToString("\n")))
            }) { Text(stringResource(R.string.call_copy)) }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.call_close)) } }
    )
}
