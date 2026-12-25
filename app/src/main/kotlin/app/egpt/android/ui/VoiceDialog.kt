package app.egpt.android.ui

import app.egpt.android.R
import androidx.compose.ui.res.stringResource
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.Locale

/** The language's name in the app's language, for "Voz en español". */
@Composable
fun voiceLangName(lang: String): String = stringResource(if (lang == "es") R.string.lang_name_es else R.string.lang_name_en)

/** One row of the list: null name is the engine's own voice. */
private data class Pick(val name: String?, val label: String)

private fun saySample(t: TextToSpeech, lang: String) {
    t.speak(if (lang == "es") "Hola, así suena esta voz." else "Hello, this is how this voice sounds.", TextToSpeech.QUEUE_FLUSH, null, "try")
}

/** The pitch of every voice; Try says the sample with the voice chosen for the app's language. */
@Composable
fun VoicePitchRow() {
    val ctx = LocalContext.current
    var pitch by remember { mutableStateOf(UiPrefs.voicePitch(ctx)) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val engine = remember { arrayOfNulls<TextToSpeech>(1) }
    DisposableEffect(Unit) {
        engine[0] = TextToSpeech(ctx.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) ready = true else failed = true
        }
        onDispose { engine[0]?.stop(); engine[0]?.shutdown(); engine[0] = null }
    }
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.voice_pitch, VoicePitch.percent(pitch)), style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = pitch,
                onValueChange = { pitch = it },
                onValueChangeFinished = { UiPrefs.setVoicePitch(ctx, pitch) },
                valueRange = VoicePitch.MIN..VoicePitch.MAX,
                steps = 19,   // every 5 %
                modifier = Modifier.weight(1f)
            )
            TextButton(enabled = ready, onClick = {
                engine[0]?.let { t ->
                    val lang = Lang.current(ctx)
                    t.setLanguage(Locale(lang))
                    applyVoice(ctx, t)
                    saySample(t, lang)
                }
            }) { Text(stringResource(R.string.try_voice)) }
        }
        if (failed) Text(stringResource(R.string.no_speech_engine), style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * The voice for reading [lang] aloud, from the voices the phone has installed (no download). A row picks it; Try says a
 * sentence with it. The engine is started here and shut down when the dialog closes.
 */
@Composable
fun VoiceDialog(lang: String, langName: String, onPicked: (String?) -> Unit, close: () -> Unit) {
    val ctx = LocalContext.current
    var saved by remember { mutableStateOf(UiPrefs.voice(ctx, lang)) }
    var voices by remember { mutableStateOf<List<Voice>?>(null) }   // null while the engine starts
    var failed by remember { mutableStateOf(false) }
    val engine = remember { arrayOfNulls<TextToSpeech>(1) }
    DisposableEffect(Unit) {
        engine[0] = TextToSpeech(ctx.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) voices = try { engine[0]?.voices?.toList().orEmpty() } catch (e: Exception) { emptyList() }
            else failed = true
        }
        onDispose { engine[0]?.stop(); engine[0]?.shutdown(); engine[0] = null }
    }
    val offered = VoiceChoice.offered(
        voices.orEmpty().map {
            VoiceOption(
                it.name, it.locale.language, it.locale.country, it.isNetworkConnectionRequired,
                it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true
            )
        },
        lang
    )
    val chosen = VoiceChoice.current(offered, saved)?.name
    val rows = listOf(Pick(null, stringResource(R.string.voice_auto))) + offered.map { Pick(it.name, VoiceChoice.label(it)) }

    fun tryVoice(name: String?) {
        val t = engine[0] ?: return
        val v = name?.let { n -> voices?.firstOrNull { it.name == n } }
        if (v == null) t.setLanguage(Locale(lang))
        applyVoice(ctx, t, v)
        saySample(t, lang)
    }

    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.voice_of, voiceLangName(lang))) },
        text = {
            when {
                failed -> Text(stringResource(R.string.no_speech_engine))
                voices == null -> Text(stringResource(R.string.loading_voices))
                else -> LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(rows, key = { it.name ?: "" }) { r ->
                        val pick = { saved = r.name; UiPrefs.setVoice(ctx, lang, r.name); onPicked(r.name) }
                        Row(Modifier.fillMaxWidth().clickable { pick() }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = r.name == chosen, onClick = { pick() })
                            Text(r.label, modifier = Modifier.weight(1f), maxLines = 2)
                            TextButton(onClick = { tryVoice(r.name) }) { Text(stringResource(R.string.try_voice)) }
                        }
                    }
                    if (offered.isEmpty()) item { Text(stringResource(R.string.no_voice_installed, voiceLangName(lang))) }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.done)) } }
    )
}
