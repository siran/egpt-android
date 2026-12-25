package app.egpt.android.phone

import android.content.Context
import android.os.Build
import app.egpt.android.call.CallPrefs
import app.egpt.android.call.PhoneRecognizers
import app.egpt.android.call.PhoneSupportCheck
import app.egpt.android.call.SttLang
import app.egpt.android.call.SttLangs
import app.egpt.android.call.SttState
import app.egpt.android.call.SttStatus
import app.egpt.android.call.SttSupport
import app.egpt.android.call.SttWay
import app.egpt.android.ui.UiPrefs
import app.egpt.android.ui.VoicePitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * This app's own settings that a chat may change ([PhoneControls.APP_SPECS]). The app's screens stay closed to `screen` and `act`,
 * and what a chat may do on the phone (the switches of Chat access) is never among these.
 */
object AppSettings {
    fun read(ctx: Context, id: String): Any? = when (id) {
        "call_speech" -> if (CallPrefs.stt(ctx) == SttWay.Phone) "phone" else "node"
        "call_language" -> CallPrefs.sttLang(ctx).name.lowercase()
        "call_interrupt_by_speaking" -> CallPrefs.bargeIn(ctx)
        "voice_pitch" -> VoicePitch.percent(UiPrefs.voicePitch(ctx))
        else -> null
    }

    fun apply(ctx: Context, id: String, t: PhoneControls.Target) {
        when (id) {
            "call_speech" -> CallPrefs.setStt(ctx, if ((t as PhoneControls.Target.Choice).v == "phone") SttWay.Phone else SttWay.Node)
            "call_language" -> CallPrefs.setSttLang(ctx, SttLang.entries.first { it.name.lowercase() == (t as PhoneControls.Target.Choice).v })
            "call_interrupt_by_speaking" -> CallPrefs.setBargeIn(ctx, (t as PhoneControls.Target.Flag).v)
            "voice_pitch" -> UiPrefs.setVoicePitch(ctx, VoicePitch.ofPercent((t as PhoneControls.Target.Pct).v))
        }
    }

    private suspend fun support(ctx: Context): SttSupport? = withTimeoutOrNull(8000) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<SttSupport?> { c -> if (Build.VERSION.SDK_INT >= 33) PhoneSupportCheck.check(ctx) { s -> if (c.isActive) c.resume(s) } else c.resume(null) }
        }
    }

    private fun words(st: SttStatus): Map<String, Any?> = buildMap<String, Any?> {
        put("state", st.state.name.lowercase())
        if (st.reason.name != "None") put("reason", st.reason.name)
        if (st.missing.isNotEmpty()) put("languages", st.missing)
    }

    /** The phone's speech models for the language chosen: ready, missing, downloading or not supported. */
    suspend fun models(ctx: Context): Map<String, Any?> {
        val has = PhoneRecognizers.available(ctx)
        val s = if (has) support(ctx) else null
        return words(SttLangs.status(Build.VERSION.SDK_INT, has, s, has && s == null, CallPrefs.sttLang(ctx), false))
    }

    /** `call_models` download: asks the phone for the missing models; how it goes is read again with `settings`. */
    suspend fun download(ctx: Context): Outcome {
        val has = PhoneRecognizers.available(ctx)
        val s = if (has) support(ctx) else null
        val st = SttLangs.status(Build.VERSION.SDK_INT, has, s, has && s == null, CallPrefs.sttLang(ctx), false)
        if (st.state != SttState.Missing || Build.VERSION.SDK_INT < 33) return Outcome.ok(mapOf("setting" to "call_models", "asked" to false, "models" to words(st)), log = "speech models: ${st.state.name.lowercase()}")
        withContext(Dispatchers.Main) { PhoneSupportCheck.download(ctx, st.missing.map { SttLangs.tagFor(it, s) }, {}, {}) }
        return Outcome.ok(
            mapOf("setting" to "call_models", "asked" to true, "models" to words(st), "note" to "the phone downloads them by itself; ask settings again to see when they are ready"),
            log = "speech models: download asked (${st.missing.joinToString()})", notice = "speech models: download"
        )
    }
}
