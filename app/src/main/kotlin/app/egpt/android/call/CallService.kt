package app.egpt.android.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import app.egpt.android.R
import app.egpt.android.data.NotesStore
import app.egpt.android.data.Outbox
import app.egpt.android.data.OutboxSender
import app.egpt.android.data.Pairing
import app.egpt.android.data.PairingStore
import app.egpt.android.data.VoiceItem
import app.egpt.android.data.VoiceQueue
import app.egpt.android.data.VoiceStore
import app.egpt.android.net.ApiException
import app.egpt.android.net.NodeApi
import app.egpt.android.notify.Diag
import app.egpt.android.notify.Notifier
import app.egpt.android.ui.Lang
import app.egpt.android.ui.cleanBeingText
import app.egpt.android.ui.detectTextLocale
import app.egpt.android.voice.VoiceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

const val CH_CALL = "call"

/**
 * The call: one foreground service (types microphone and mediaPlayback) that listens, sends what he says as a voice note
 * of the chat, reads the being's answer aloud and listens again, until he hangs up. Everything but the microphone's own
 * thread and the uploads runs on the main thread. States: see [CallPhase]; the screen and the notification read [CallHub].
 */
class CallService : Service() {
    private enum class Why { None, Transient, Lost, Device }

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var audio: AudioManager
    private var target: CallTarget? = null
    private var node: Pairing? = null
    private var api: NodeApi? = null
    private var feed: ChatFeed? = null
    private var mic: MicCapture? = null
    private var speaker: CallSpeaker? = null
    private var session: MediaSession? = null
    private var focus: AudioFocusRequest? = null
    private var hold: AudioTrack? = null
    // The output last asked for: the device's id (Android 12 up), else its type.
    private var routed: Int? = null
    private var modeCb: AudioManager.OnModeChangedListener? = null
    private var commCb: AudioManager.OnCommunicationDeviceChangedListener? = null
    private var ticker: Job? = null
    private var watcher: Job? = null
    private var speakJob: Job? = null
    private var deviceCb: AudioDeviceCallback? = null
    private var netCb: ConnectivityManager.NetworkCallback? = null
    // Sentences to read, with the whole answer they belong to.
    private val speakQueue = Channel<Pair<List<String>, String>>(Channel.UNLIMITED)

    private var ended = false
    private var muted = false
    private var paused = false
    private var why = Why.None
    private var speakerOn = true
    private var hearing = false
    private var inflight = 0
    private val queued = LinkedHashSet<String>()
    private var awaiting = 0
    private var offline = false
    private var epoch = 0
    private var micFails = 0
    private var micBlockedUntil = 0L
    private val focusJudge = FocusJudge()
    private val focusTick: Runnable = Runnable { if (!ended && !paused) judgeFocus(FocusEvent.Tick) }
    // When the recognizer last had an utterance of ours.
    @Volatile private var recognizedAt = 0L
    private var shown: Triple<Phase, Boolean, Int>? = null

    private val turns = HashMap<String, CallTimings>()
    private val planners = HashMap<String, SpeechPlanner>()
    private val drawn = HashMap<String, String>()
    private val silenced = HashSet<String>()
    @Volatile private var lastLang = "en"
    private var waitBase = 0L
    private var toned = false
    private var says = 0
    private var lastSay = 0L
    private var gaveUp = false

    // The phone's own recognizer, when this call started with it: fixed for the call.
    private var phoneWanted = false
    @Volatile private var phoneOn = false
    private var phoneLang = SttLang.Auto
    @Volatile private var phoneSupport: SttSupport? = null
    private var askedAgain = false
    private val runs = HashSet<PhoneRun>()
    private val queuedText = LinkedHashSet<String>()
    private val queuedTurns = HashMap<String, CallTimings>()
    @Volatile private var openRun: PhoneRun? = null
    // What the app read aloud last (for the echo guard), and what he said that waits for its answer.
    private val recentRead = ArrayDeque<String>()
    private val said = ArrayList<Pair<String, String>>()
    private var saidCount = 0

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            ACTION_START -> begin(i)
            ACTION_HANGUP -> endCall()
            ACTION_MUTE -> toggleMute()
            ACTION_SPEAKER -> toggleSpeaker()
            ACTION_INTERRUPT -> interrupt()
            ACTION_RESUME -> resume()
            else -> if (!CallHub.active) stopSelf()
        }
        return START_NOT_STICKY
    }

    // ---- start and end ----

    private fun begin(i: Intent) {
        if (CallHub.active) return
        val t = CallTarget.from(i)
        val pairing = t?.let { PairingStore(this).get(it.nodeId) }
        try {
            // May be refused (ForegroundServiceStartNotAllowedException, SecurityException): handled here, no crash.
            enterForeground(notification(t?.let { who(it) }.orEmpty(), Phase.Listening, false, System.currentTimeMillis()))
        } catch (e: Exception) {
            CallTurnLog.clear(this)
            log("call: could not start: ${e.javaClass.simpleName}", ": ${e.message}")
            toast(R.string.call_start_failed)
            stopSelf()
            return
        }
        if (t == null || pairing == null || t.being.isBlank()) return refuse(R.string.call_start_failed)
        if (VoiceState.recording) return refuse(R.string.call_busy_recording)
        target = t
        node = pairing
        api = NodeApi(pairing.url, pairing.token)
        audio = getSystemService(AudioManager::class.java)
        lastLang = Lang.current(this)
        speakerOn = CallPrefs.speaker(this)
        waitBase = SystemClock.elapsedRealtime()
        CallHub.ui.value = CallUi(true, Phase.Listening, t.being, t.emoji, t.label, speaker = speakerOn, startedAt = System.currentTimeMillis())
        CallTurnLog.clear(this)
        Diag.log(this, "call: started with ${t.being} in ${t.label}")
        log("call: started (${if (t.door) "group" else "own chat"}), speech to text: ${CallPrefs.stt(this).name.lowercase()}")
        app.egpt.android.ui.PageSpeech.haltAll()
        startPhone()
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        watchRoute()
        holdCallAudio()
        val got = requestFocus()
        route()
        watchDevices()
        watchNetwork()
        startSession()
        speaker = CallSpeaker(this, object : CallSpeaker.Events {
            override fun spokeFirst() = answerStarted()
            override fun spokeAll() { micBlockedUntil = SystemClock.elapsedRealtime() + 400; main.postDelayed({ sync() }, 450); refresh() }
            override fun engineFailed() { this@CallService.log("call: no speech engine"); toast(R.string.call_no_engine); endCall() }
            override fun log(what: String) { this@CallService.log("call: $what") }
            override fun output() = audioState()
        })
        speakJob = scope.launch {
            for ((batch, whole) in speakQueue) {
                val mine = epoch
                val answer = langOf(whole)
                val tagged = batch.map { it to SpeakText.voice(it, answer) }
                if (mine == epoch) {
                    for ((text, _) in tagged) { recentRead.addLast(text); while (recentRead.size > 8) recentRead.removeFirst() }
                    speaker?.say(tagged)
                }
                sync()
            }
        }
        scope.launch {
            try {
                val f = ChatFeed(api!!, t.chatId, scope, { l -> onLine(l) }) { up -> linked(up) }
                feed = f
                f.begin()
            } catch (e: Exception) {
                log("call: chat not followed: ${e.javaClass.simpleName}", ": ${e.message}")
                note(getString(R.string.call_offline_note))
            }
        }
        ticker = scope.launch { while (true) { delay(1000); tick() } }
        if (!got) pause(Why.Transient) else { tone(ToneGenerator.TONE_PROP_ACK, 150); sync() }
        refresh()
    }

    private fun refuse(res: Int) {
        toast(res)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Hanging up: the microphone first, at once; then everything else. */
    private fun endCall() {
        if (ended) return
        ended = true
        mic?.stop(); mic = null
        ticker?.cancel(); watcher?.cancel(); speakJob?.cancel()
        speaker?.shutdown(); speaker = null
        feed?.close(); feed = null
        main.removeCallbacksAndMessages(null)
        try { deviceCb?.let { audio.unregisterAudioDeviceCallback(it) } } catch (_: Exception) {}
        try { netCb?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } } catch (_: Exception) {}
        try { session?.isActive = false; session?.release() } catch (_: Exception) {}
        session = null
        if (this::audio.isInitialized) {
            try { focus?.let { audio.abandonAudioFocusRequest(it) } } catch (_: Exception) {}
            unwatchRoute()
            releaseCallAudio()
            leaveRoute()
            audio.mode = AudioManager.MODE_NORMAL
        }
        keepWaitingRuns()
        for (t in turns.values) if (t.sent > 0) CallTurnLog.add(this, t.line())
        File(cacheDir, "call").deleteRecursively()
        val pairing = node
        if (pairing != null && pending() > 0) {
            // What he said while offline stays in the outbox, as every voice note: it is told, and one more try goes out now.
            for (id in queued) if (VoiceStore.isPending(this, id)) Notifier.voiceSaved(applicationContext, id, pairing.nodeName)
            val app = applicationContext
            CoroutineScope(Dispatchers.IO).launch { try { OutboxSender.flush(app, pairing) } catch (_: Exception) {} }
        }
        if (target != null) log("call: ended")
        CallHub.update { it.copy(active = false, phase = Phase.Ended, level = 0f) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        endCall()
        scope.cancel()
        super.onDestroy()
    }

    // ---- what he says ----

    private fun micEvents() = object : MicCapture.Events {
        override fun level(db: Float, floorDb: Float, speaking: Boolean) {
            // An event still on its way from a microphone that was closed says nothing about now.
            if (ended || mic == null) return
            val l = ((db + 70f) / 55f).coerceIn(0f, 1f)
            CallHub.update { it.copy(level = l) }
            if (speaking != hearing) {
                hearing = speaking
                speaker?.hold(speaking)
                // Letting the app speak again may start a sentence now: the microphone closes in the same turn, not at the next tick.
                if (!speaking) sync()
                refresh()
            }
        }

        override fun started() {
            if (ended || mic == null) return
            hearing = true
            speaker?.hold(true)
            if (speaker?.talking == true) log("call: speech heard while the app was speaking (${appSpeech()})")
            if (speaker?.talking == true && bargeInNow()) interrupt()
            refresh()
        }

        override fun utterance(pcm: ShortArray, speechMs: Int, peakDb: Float, floorDb: Float, endedAtMs: Long, cut: Boolean, token: Any?) {
            if (ended) return
            hearing = false
            speaker?.hold(false)
            micFails = 0
            log("call: heard ${speechMs} ms of speech, peak ${peakDb.toInt()} dB, floor ${floorDb.toInt()} dB${if (cut) ", cut at the limit" else ""}; ${appSpeech()}")
            sync()
            val run = token as? PhoneRun
            if (run != null) phoneUtterance(run, pcm, speechMs, endedAtMs) else send(pcm, speechMs, endedAtMs)
        }

        override fun dead() { micLost("silent capture") }

        override fun failed(why: String) { micLost(why) }
    }

    private fun micLost(why: String) {
        if (ended) return
        log("call: microphone lost ($why)")
        mic?.stop(); mic = null
        hearing = false
        speaker?.hold(false)
        micFails++
        if (micFails == 3) say(R.string.call_mic_busy_say)
        main.postDelayed({ sync() }, if (micFails < 3) 800L else 5000L)
    }

    /** Cutting in on the answer: the setting, and only with a headset (a loudspeaker's sound reaches the microphone whatever the canceller does). */
    private fun bargeInNow(): Boolean {
        if (!CallPrefs.bargeIn(this) || !this::audio.isInitialized) return false
        val headset = try { audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { Route.isHeadset(it.type) || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP } } catch (_: Exception) { false }
        return MicRule.bargeInAllowed(true, headset)
    }

    /** For the log: was the app speaking, or how long ago it stopped, and which engine reads. */
    private fun appSpeech(): String {
        val sp = speaker ?: return "no speaker"
        val what = when {
            sp.talking -> "app speaking"
            sp.active -> "app between sentences"
            sp.lastEndAt > 0 -> "app stopped ${"%.1f".format(java.util.Locale.ROOT, (SystemClock.elapsedRealtime() - sp.lastEndAt) / 1000.0)} s ago"
            else -> "app had not spoken yet"
        }
        return "$what, reading engine ${sp.engine.ifBlank { "unknown" }}"
    }

    /** The microphone is open exactly when it should be: not muted, not paused, not while the app speaks (unless he may cut in). */
    private fun sync() {
        if (ended) return
        val talking = speaker?.active == true
        val bargeIn = bargeInNow()
        val want = MicRule.open(muted, paused, sounding = speaker?.talking == true, waiting = talking, hearing = hearing, bargeIn = bargeIn)
        val open = mic?.isRunning == true
        if (!want && open) { mic?.stop(); mic = null; hearing = false; speaker?.hold(false) }
        if (want && !open && SystemClock.elapsedRealtime() >= micBlockedUntil) {
            val m = MicCapture(this, EndpointConfig(silenceMs = CallPrefs.silenceMs(this)), bargeIn, micEvents(), if (phoneWanted) tap else null)
            if (m.start()) mic = m else { micLost("could not open"); return }
        }
        mic?.setExtraMargin(if (talking && bargeIn) 8f else 0f)
        refresh()
    }

    /** [counted]: the utterance is already counted as being sent (the phone way fell back to this). */
    private fun send(pcm: ShortArray, speechMs: Int, endedAt: Long, how: String = "voice note", detected: Long = SystemClock.elapsedRealtime(), counted: Boolean = false) {
        val t = CallTimings()
        t.endOfSpeech = endedAt; t.detected = detected; t.audioMs = speechMs; t.how = how
        val tgt = target ?: return
        val pairing = node ?: return
        if (!counted) {
            if (!paused) tone(ToneGenerator.TONE_PROP_BEEP, 80)
            inflight++
            waitBase = SystemClock.elapsedRealtime(); toned = false; says = 0; lastSay = 0; gaveUp = false
            refresh()
        }
        scope.launch {
            val stamp = System.currentTimeMillis()
            val dir = File(cacheDir, "call").apply { mkdirs() }
            val f = File(dir, "voice-$stamp.wav")
            withContext(Dispatchers.IO) { WavFile.write(f, pcm) }
            t.bytes = f.length()
            val item = VoiceItem(pairing.id, tgt.chatId, tgt.label, UUID.randomUUID().toString(), "audio/wav", stamp, pairing.nodeName)
            turns[item.fileName] = t
            said.add(item.fileName to ""); publishSaid()
            deliver(f, item, t)
        }
    }

    private suspend fun deliver(f: File, item: VoiceItem, t: CallTimings) {
        val a = api ?: return
        if (!offline) {
            try {
                a.upload(item.chatId, item.fileName, item.mime, f.length(), "", item.clientId, { f.inputStream() }, voice = true) {}
                t.sent = SystemClock.elapsedRealtime()
                f.delete()
                inflight--
                if (t.firstWords == 0L) awaiting++
                refresh()
                return
            } catch (e: ApiException) {
                if (VoiceQueue.isPermanent(e.code)) {
                    f.delete(); turns.remove(item.fileName); inflight--
                    log("call: voice note refused (HTTP ${e.code})", ": ${VoiceQueue.reason(e)}")
                    note(getString(R.string.call_not_sent, VoiceQueue.reason(e)))
                    say(R.string.call_not_sent_say)
                    refresh()
                    return
                }
            } catch (e: IOException) {
                // kept below
            }
        }
        // He is not lost: the same outbox as every voice note keeps it and sends it when the node answers.
        VoiceStore.enqueue(this, f, item)
        inflight--
        queued.add(item.clientId)
        goOffline()
        refresh()
    }

    private fun goOffline() {
        if (!offline) {
            offline = true
            log("call: offline, what he says is kept in the outbox")
            note(getString(R.string.call_offline_note))
            say(R.string.call_offline_say)
        }
        if (watcher?.isActive != true) watcher = scope.launch {
            while (pending() > 0) {
                delay(4000)
                flushQueued()
            }
        }
    }

    private suspend fun flushQueued() {
        val pairing = node ?: return
        if (pending() == 0) return
        try { OutboxSender.flush(applicationContext, pairing) } catch (e: Exception) { log("call: outbox failed: ${e.javaClass.simpleName}", ": ${e.message}") }
        val gone = queued.filter { !VoiceStore.isPending(this, it) }
        for (id in gone) {
            queued.remove(id)
            if (VoiceStore.find(this, id) != null) { note(getString(R.string.call_not_sent, "")); say(R.string.call_not_sent_say) } else awaiting++
        }
        val store = NotesStore.get(this)
        for (id in queuedText.toList()) {
            val n = store.getRaw(id)
            if (n != null && !n.deleted && n.outbox?.sent != true) continue
            queuedText.remove(id)
            if (n?.outbox?.sent == true) {
                queuedTurns.remove(id)?.let { it.sent = SystemClock.elapsedRealtime(); turns["text-ob-$id"] = it; if (it.firstWords == 0L) awaiting++ }
            } else {
                queuedTurns.remove(id)
                note(getString(R.string.call_not_sent, "")); say(R.string.call_not_sent_say)
            }
        }
        if (pending() == 0 && offline) {
            offline = false
            note("")
            log("call: back online, the outbox is empty")
            say(R.string.call_online_say)
        }
        refresh()
    }

    // ---- the phone's own recognizer ----

    /** One utterance on the phone way: its passes over the recognizer and what they add up to. */
    private inner class PhoneRun {
        lateinit var pass: PhonePass
        lateinit var tries: PhoneTries
        var passes = 1
        var pcm: ShortArray? = null
        var speechMs = 0
        var endedAt = 0L
        var detectedAt = 0L
        /** Taken from the microphone by a pause: he cannot be asked to say it again. */
        var kept = false
    }

    /** One session of the recognizer: the one that listens live, or one over the same samples again. */
    private inner class PhonePass(val run: PhoneRun, val plan: SttPlan, waitMs: Long) : PhoneSession.Callback {
        var session: PhoneSession? = null
        val turn = PhoneTurn(waitMs = waitMs, primary = SttLangs.lang(plan.primary))
        var readyAt = 0L

        override fun partial(text: String) {
            if (!ended && !turn.isDecided) CallHub.update { it.copy(heard = text.take(600)) }
        }

        override fun done(f: SttFinal) {
            readyAt = SystemClock.elapsedRealtime()
            phonePassDone(this, turn.gotFinal(f))
        }

        override fun failed(reason: String) { phonePassDone(this, turn.failed(reason)) }
    }

    private val tap = object : SpeechTap {
        override fun begin(preRoll: ShortArray) {
            if (!phoneOn || Build.VERSION.SDK_INT < 33) return
            val run = PhoneRun()
            val pass = PhonePass(run, SttPlanner.plan(phoneLang, lastLang, phoneSupport), PhoneTries.LIVE_MS)
            val s = try { PhoneSession(this@CallService, pass.plan, pass) } catch (_: Exception) { return }
            pass.session = s
            run.pass = pass
            openRun = run
            s.begin(preRoll)
        }

        override fun frame(pcm: ShortArray, n: Int) { openRun?.pass?.session?.frame(pcm, n) }

        override fun end(): Any? {
            val r = openRun
            if (r != null) recognizedAt = SystemClock.elapsedRealtime()
            openRun = null
            r?.pass?.session?.end()
            return r
        }

        override fun drop() {
            if (openRun != null) recognizedAt = SystemClock.elapsedRealtime()
            openRun?.pass?.session?.abort()
            openRun = null
        }
    }

    private fun pending() = queued.size + queuedText.size

    /** Reads the way this call starts with: it keeps it until it ends. */
    private fun startPhone() {
        if (CallPrefs.stt(this) != SttWay.Phone) return
        phoneLang = CallPrefs.sttLang(this)
        phoneWanted = true
        if (Build.VERSION.SDK_INT < 33 || !PhoneRecognizers.available(this)) { phoneUnavailable("no on-device recognizer"); return }
        // What is said while the models are being checked is the phone's too.
        phoneOn = true
        PhoneSupportCheck.check(this) { s ->
            if (ended) return@check
            val st = SttLangs.status(Build.VERSION.SDK_INT, true, s, s == null, phoneLang, false)
            if (st.state == SttState.Available) {
                phoneSupport = s
                log("call: speech to text on the phone (${phoneLang.name}), models ready")
            } else phoneUnavailable("${st.state} ${st.reason} ${st.missing}")
        }
    }

    private fun phoneUnavailable(why: String) {
        phoneOn = false
        log("call: speech to text on the phone not available ($why): using the node")
        note(Lang.str(this, R.string.call_phone_stt_unavailable))
    }

    /** The utterance has ended and its audio is all in the recognizer; its text goes out when a pass gives one. */
    private fun phoneUtterance(run: PhoneRun, pcm: ShortArray, speechMs: Int, endedAt: Long) {
        val now = SystemClock.elapsedRealtime()
        run.pcm = pcm; run.speechMs = speechMs; run.endedAt = endedAt; run.detectedAt = now
        run.kept = paused
        run.tries = PhoneTries(phoneLang, SttLangs.lang(run.pass.plan.primary), speechMs.toLong(), now)
        runs.add(run)
        if (!paused) tone(ToneGenerator.TONE_PROP_BEEP, 80)
        inflight++
        waitBase = now; toned = false; says = 0; lastSay = 0; gaveUp = false
        refresh()
        awaitPass(run.pass, PhoneTries.LIVE_MS, run.pass.session?.fedMs ?: 0L)
    }

    /** The pass has all its audio: it answers now, when the recognizer does, or when [waitMs] is up. */
    private fun awaitPass(pass: PhonePass, waitMs: Long, fedMs: Long) {
        main.postDelayed({ phonePassDone(pass, pass.turn.tick(SystemClock.elapsedRealtime())) }, waitMs + 50)
        phonePassDone(pass, pass.turn.audioEnded(SystemClock.elapsedRealtime(), pass.run.speechMs.toLong(), fedMs))
    }

    /** The same samples again, in one language. */
    private fun phoneAgain(run: PhoneRun, lang: String, waitMs: Long) {
        val pcm = run.pcm ?: return
        if (Build.VERSION.SDK_INT < 33) return
        val pass = PhonePass(run, SttPlan(SttLangs.tagFor(lang, phoneSupport), emptyList(), false), waitMs)
        run.pass = pass
        run.passes++
        var fed = 0L
        try {
            val s = PhoneSession(this, pass.plan, pass)
            pass.session = s
            s.begin(pcm)
            s.end()
            fed = s.fedMs
        } catch (e: Exception) {
            pass.turn.failed("start: ${e.javaClass.simpleName}: ${e.message}")
        }
        awaitPass(pass, waitMs, fed)
    }

    private fun phonePassDone(pass: PhonePass, d: PhoneDecision?) {
        val run = pass.run
        if (d == null || ended || run.pass !== pass || run !in runs) return
        pass.session?.abort()
        val now = SystemClock.elapsedRealtime()
        fun sec(ms: Long) = "%.1f".format(java.util.Locale.ROOT, ms / 1000.0)
        // A "start:" reason carries the exception's message.
        val reason = (d as? PhoneDecision.Fallback)?.reason.orEmpty()
        val why = if (d is PhoneDecision.Send) "an answer" else if (reason.startsWith("start:")) "the recognizer did not start" else reason
        val score = pass.turn.answer?.confidence?.let { ", confidence ${"%.2f".format(java.util.Locale.ROOT, it)}" }.orEmpty()
        log(
            "call: phone pass ${run.passes} (${SttLangs.lang(pass.plan.primary)}${if (pass.plan.switch) ", may switch" else ""}): $why$score, ${sec(now - run.detectedAt)} s after the end",
            if (reason.startsWith("start:")) " ($reason)" else ""
        )
        val next = run.tries.after(d, pass.turn.answer, now)
        if (next is PhoneTries.Next.Again) {
            main.postDelayed({ if (!ended && run in runs) phoneAgain(run, next.lang, next.waitMs) }, PhoneTries.GAP_MS)
            return
        }
        runs.remove(run)
        recognizedAt = now
        val pcm = run.pcm ?: return
        val after = "after ${run.passes} pass(es), ${sec(now - run.detectedAt)} s"
        when (next) {
            is PhoneTries.Next.Send -> {
                if (EchoGuard.isEcho(next.text, recentRead.toList())) {
                    // What the app itself read: neither a text nor a voice note of it goes out.
                    inflight--
                    log("call: dropped an utterance that is what the app read aloud (${appSpeech()})")
                    refresh()
                    return
                }
                if (next.lang == "es" || next.lang == "en") lastLang = next.lang
                log("call: phone transcription: text in ${next.lang.ifBlank { "?" }} $after")
                askedAgain = false
                if (CallHub.ui.value.note == Lang.str(this, R.string.call_not_caught)) note("")
                val t = CallTimings()
                t.endOfSpeech = run.endedAt; t.detected = run.detectedAt; t.audioMs = run.speechMs
                t.transcribed = pass.readyAt; t.how = "on the phone, ${next.lang.ifBlank { "?" }}"
                CallHub.update { it.copy(heard = next.text.take(600)) }
                said.add("t#${++saidCount}" to next.text.take(200)); publishSaid()
                scope.launch { deliverText(next.text, t) }
            }
            is PhoneTries.Next.GiveUp -> {
                if (next.cannotStart) phoneUnavailable("the recognizer cannot start")
                if (next.cannotStart || run.kept) {
                    log("call: phone transcription: nothing $after, it goes as a voice note")
                    send(pcm, run.speechMs, run.endedAt, "voice note, phone fell back", run.detectedAt, counted = true)
                    return
                }
                inflight--
                // The partial words of a pass are not what goes out.
                CallHub.update { it.copy(heard = "") }
                if (next.askAgain) {
                    note(Lang.str(this, R.string.call_not_caught))
                    // Once until something gets through: a noisy place must not make the app repeat itself.
                    if (!askedAgain && !paused) { askedAgain = true; say(R.string.call_not_caught) }
                }
                log("call: phone transcription: nothing $after, nothing sent${if (next.askAgain) "" else " (taken for a noise)"}")
                refresh()
            }
            is PhoneTries.Next.Again -> {}
        }
    }

    /** The text goes as a typed message of the chat; offline, or when the node does not answer, the text outbox keeps it (the same client id, so a retry is safe). */
    private suspend fun deliverText(text: String, t: CallTimings) {
        val a = api ?: return
        val tgt = target ?: return
        val pairing = node ?: return
        val nid = UUID.randomUUID().toString()
        val cid = "ob-$nid"
        fun keep() {
            NotesStore.get(this).saveOutbox(text, Outbox(pairing.id, pairing.nodeName, tgt.chatId, tgt.label, ""), nid)
            queuedText.add(nid)
            queuedTurns[nid] = t
        }
        if (!offline) {
            try {
                a.send(tgt.chatId, text, cid)
                t.sent = SystemClock.elapsedRealtime()
                turns["text-$cid"] = t
                inflight--
                if (t.firstWords == 0L) awaiting++
                refresh()
                return
            } catch (e: ApiException) {
                if (VoiceQueue.isPermanent(e.code)) {
                    inflight--
                    log("call: text refused (HTTP ${e.code})", ": ${VoiceQueue.reason(e)}")
                    note(getString(R.string.call_not_sent, VoiceQueue.reason(e)))
                    say(R.string.call_not_sent_say)
                    refresh()
                    return
                }
            } catch (e: IOException) {
                // kept below
            } catch (e: CancellationException) {
                keep()
                throw e
            }
        }
        keep()
        inflight--
        goOffline()
        refresh()
    }

    /** Hanging up while a phone utterance waits for its text: it goes to the voice outbox, as it would have gone. */
    private fun keepWaitingRuns() {
        val tgt = target
        val pairing = node
        for ((i, run) in runs.toList().withIndex()) {
            run.pass.session?.abort()
            val pcm = run.pcm
            if (tgt == null || pairing == null || pcm == null) continue
            try {
                val stamp = System.currentTimeMillis() + i
                val dir = File(cacheDir, "call").apply { mkdirs() }
                val f = File(dir, "voice-$stamp.wav")
                WavFile.write(f, pcm)
                val item = VoiceItem(pairing.id, tgt.chatId, tgt.label, UUID.randomUUID().toString(), "audio/wav", stamp, pairing.nodeName)
                VoiceStore.enqueue(this, f, item)
                queued.add(item.clientId)
                log("call: phone transcription cut short by the hang up: kept as a voice note")
            } catch (e: Exception) {
                log("call: could not keep an utterance: ${e.javaClass.simpleName}", ": ${e.message}")
            }
        }
        runs.clear()
    }

    // ---- what the chat says ----

    private fun linked(up: Boolean) {
        if (!up) log("call: chat stream down, reconnecting")
        if (!up && !offline) note(getString(R.string.call_offline_note)) else if (up && !offline) note("")
    }

    private fun onLine(l: ChatLine) {
        if (ended) return
        val tgt = target ?: return
        val now = SystemClock.elapsedRealtime()
        val mine = l.fileName?.let { turns[it] }
        if (mine != null && l.from != tgt.being) {
            if (mine.sent == 0L) mine.sent = now
            if (l.transcript && l.text.isNotBlank() && mine.transcribed == 0L) {
                mine.transcribed = now
                CallHub.update { it.copy(heard = l.text.trim().take(600)) }
                val at = said.indexOfFirst { it.first == l.fileName }
                if (at >= 0) { said[at] = said[at].first to l.text.trim().take(200); publishSaid() }
            }
            return
        }
        if (l.from != tgt.being || l.kind == "work" || l.id in (feed?.before ?: emptySet<String>()) || l.id in silenced) return
        val planner = planners.getOrPut(l.id) { SpeechPlanner(tgt.being) }
        val out = planner.update(l.text, l.done)
        // A drawing is never spoken, but it is shown, and it is an answer.
        if (out.isEmpty() && ("```" !in l.text || drawn[l.id] == l.text)) return
        drawn[l.id] = l.text
        for (t in turns.values) if (t.sent > 0 && t.firstWords == 0L) t.firstWords = now
        awaiting = 0
        if (said.isNotEmpty()) { said.clear(); publishSaid() }
        val whole = SpeakText.clean(l.text, tgt.being, l.done)
        val shownText = cleanBeingText(l.text, tgt.being).take(4000)
        CallHub.update { it.copy(answer = shownText, answerId = l.id) }
        if (out.isNotEmpty()) speakQueue.trySend(out to whole)
        // Nothing to say: no speech will start to close the turn's timing.
        else if (l.done && whole.isEmpty()) closeTimings()
        refresh()
    }

    private fun answerStarted() {
        closeTimings(SystemClock.elapsedRealtime())
        sync()
    }

    private fun closeTimings(spokeAt: Long = 0L) {
        val done = turns.entries.filter { it.value.firstWords > 0 && it.value.speechStart == 0L }
        for ((name, t) in done) {
            t.speechStart = spokeAt
            log(t.line())
            turns.remove(name)
        }
    }

    private suspend fun langOf(s: String): String {
        SpeakText.lang(s)?.let { lastLang = it; return it }
        if (s.length >= 20) {
            val l = withContext(Dispatchers.IO) { detectTextLocale(this@CallService, s) }?.language
            if (l == "es" || l == "en") { lastLang = l; return l }
        }
        return lastLang
    }

    /** The Diag log gets [detail] too; the call's own ring only [line], which holds nothing said and no name. */
    private fun log(line: String, detail: String = "") {
        Diag.log(this, line + detail)
        CallTurnLog.add(this, line)
    }

    /** One of the app's own short phrases, in the app's language: the being's words are never made up. */
    private fun say(res: Int) {
        if (paused) return
        val lang = Lang.current(this)
        speaker?.say(listOf(Lang.str(this, res) to lang))
        sync()
    }

    // ---- buttons ----

    private fun toggleMute() {
        muted = !muted
        CallHub.update { it.copy(muted = muted) }
        sync()
    }

    private fun toggleSpeaker() {
        speakerOn = !speakerOn
        CallPrefs.setSpeaker(this, speakerOn)
        CallHub.update { it.copy(speaker = speakerOn) }
        route()
    }

    /** Stops what is being said and what is queued, and what is still coming of those messages. */
    private fun interrupt() {
        log("call: interrupt")
        epoch++
        while (speakQueue.tryReceive().isSuccess) { /* drained */ }
        silenced.addAll(planners.keys)
        planners.clear()
        speaker?.stop()
        micBlockedUntil = SystemClock.elapsedRealtime() + 300
        main.postDelayed({ sync() }, 350)
        refresh()
    }

    /** Nothing is lost: what he was saying goes out, and what was being read waits for the call to go on. */
    private fun pause(reason: Why) {
        if (ended) return
        // A headset gone while paused for the sound: what waits must not come out of the loudspeaker by itself.
        if (paused && reason != Why.Device) return
        paused = true
        why = reason
        log("call: paused ($reason)")
        main.removeCallbacks(focusTick)
        focusJudge.reset()
        speaker?.pause(true)
        speaker?.hold(false)
        mic?.stop(keep = true); mic = null; hearing = false
        // The other app gets the output.
        releaseCallAudio()
        CallHub.update { it.copy(pauseLine = if (reason == Why.Device) R.string.call_paused_headset else R.string.call_paused_audio, level = 0f) }
        refresh()
    }

    private fun resume(regained: Boolean = false) {
        if (!paused || ended) return
        if (!regained && !requestFocus()) { note(getString(R.string.call_paused_note)); return }
        paused = false
        log("call: resumed (${if (regained) "the sound came back" else "Resume"}, was $why)")
        why = Why.None
        focusJudge.reset()
        // The wait for an answer is counted from now.
        waitBase = SystemClock.elapsedRealtime(); toned = false; says = 0; lastSay = 0
        CallHub.update { it.copy(pauseLine = 0) }
        if (CallHub.ui.value.note == getString(R.string.call_paused_note)) note("")
        holdCallAudio()
        route()
        speaker?.pause(false)
        sync()
    }

    // ---- audio ----

    private fun callAttributes() =
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    /**
     * Plays silence on the call's usage until released. Android honours an app's call mode and output only while that app itself
     * plays, or records for a call; the speech engine is another app, so without this the output changes under the call.
     */
    private fun holdCallAudio() {
        if (hold != null) return
        try {
            val frames = WavFile.SAMPLE_RATE / 10
            val track = AudioTrack.Builder()
                .setAudioAttributes(callAttributes())
                .setAudioFormat(
                    AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(WavFile.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(frames * 2)
                .build()
            hold = track
            track.write(ShortArray(frames), 0, frames)
            track.setLoopPoints(0, frames, -1)
            track.play()
        } catch (e: Exception) {
            log("call: could not hold the call audio: ${e.javaClass.simpleName}", ": ${e.message}")
            releaseCallAudio()
        }
    }

    private fun releaseCallAudio() {
        try { hold?.release() } catch (_: Exception) {}
        hold = null
    }

    private fun watchRoute() {
        if (Build.VERSION.SDK_INT < 31) return
        try {
            val m = AudioManager.OnModeChangedListener { mode -> if (!ended) log("call: audio mode is now ${Route.modeName(mode)}") }
            audio.addOnModeChangedListener(mainExecutor, m)
            modeCb = m
            val c = AudioManager.OnCommunicationDeviceChangedListener { d -> if (!ended) log("call: output device is now ${Route.name(d?.type)}") }
            audio.addOnCommunicationDeviceChangedListener(mainExecutor, c)
            commCb = c
        } catch (e: Exception) {
            log("call: route not watched: ${e.javaClass.simpleName}", ": ${e.message}")
        }
    }

    private fun unwatchRoute() {
        if (Build.VERSION.SDK_INT < 31) return
        try {
            modeCb?.let { audio.removeOnModeChangedListener(it) }
            commCb?.let { audio.removeOnCommunicationDeviceChangedListener(it) }
        } catch (_: Exception) {}
        modeCb = null; commCb = null
    }

    private fun audioState(): String = try {
        val device = if (Build.VERSION.SDK_INT >= 31) ", device ${Route.name(audio.communicationDevice?.type)}" else ", asked ${Route.name(routed)}"
        val plays = if (Build.VERSION.SDK_INT >= 33) ", call sound to ${audio.getAudioDevicesForAttributes(callAttributes()).joinToString("+") { Route.name(it.type) }}" else ""
        "mode ${Route.modeName(audio.mode)}$device$plays, volume ${audio.getStreamVolume(AudioManager.STREAM_VOICE_CALL)}/${audio.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)}"
    } catch (e: Exception) {
        "output unknown"
    }

    private fun requestFocus(): Boolean {
        val attrs = callAttributes()
        try { focus?.let { audio.abandonAudioFocusRequest(it) } } catch (_: Exception) {}
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener({ change -> main.post { focusChanged(change) } }, main).build()
        focus = req
        return audio.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun focusChanged(change: Int) {
        if (ended) return
        val e = when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> FocusEvent.Gain
            AudioManager.AUDIOFOCUS_LOSS -> FocusEvent.Loss
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> FocusEvent.LossTransient
            else -> return
        }
        if (!paused) return judgeFocus(e)
        log("call: focus $e while paused")
        if (e == FocusEvent.Gain && why == Why.Transient) resume(regained = true)
    }

    private fun judgeFocus(e: FocusEvent) {
        main.removeCallbacks(focusTick)
        val s = focusScene()
        val v = focusJudge.judge(e, s)
        if (e != FocusEvent.Tick || v != FocusVerdict.Wait) {
            log("call: focus $e: $v (ours ${s.own}, phone call ${s.phoneCall}, other sound ${s.otherPlaying})")
        }
        val lost = if (focusJudge.transient) Why.Transient else Why.Lost
        when (v) {
            FocusVerdict.Keep -> {}
            FocusVerdict.Wait -> main.postDelayed(focusTick, 500)
            FocusVerdict.Pause -> pause(lost)
            FocusVerdict.AskAgain -> if (requestFocus()) log("call: focus asked for again") else { log("call: focus refused"); pause(lost) }
        }
    }

    /**
     * A phone call shows in the audio mode (another app's internet call has the same mode as ours and does not). Other sound
     * is the music stream: our speech and tones use the call stream.
     */
    private fun focusScene(): FocusScene {
        val own = speaker?.talking == true || openRun != null || runs.isNotEmpty()
        val mode = audio.mode
        return FocusScene(
            SystemClock.elapsedRealtime(), own, maxOf(speaker?.lastEndAt ?: 0L, recognizedAt),
            phoneCall = mode != AudioManager.MODE_NORMAL && mode != AudioManager.MODE_IN_COMMUNICATION,
            otherPlaying = audio.isMusicActive
        )
    }

    @Suppress("DEPRECATION")
    private fun route() {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val devs = audio.availableCommunicationDevices
                val want = Route.choose(devs.map { it.type }, speakerOn)
                val dev = devs.firstOrNull { it.type == want }
                if (dev == null) {
                    audio.clearCommunicationDevice()
                    routed = null
                } else if (dev.id != routed || audio.communicationDevice?.id != dev.id) {
                    // Only a change is asked for: asking again for the same one may reconnect a headset.
                    val ok = audio.setCommunicationDevice(dev)
                    routed = if (ok) dev.id else null
                    log("call: route: asked for ${Route.name(dev.type)}${if (ok) "" else ", refused"}")
                }
            } else {
                var outs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
                if (8 in outs) outs = outs + Route.BLUETOOTH_SCO
                val want = Route.choose(outs, speakerOn)
                if (want != routed) log("call: route: asked for ${Route.name(want)}")
                routed = want
                if (want == Route.BLUETOOTH_SCO) { audio.startBluetoothSco(); audio.isBluetoothScoOn = true }
                else { audio.stopBluetoothSco(); audio.isBluetoothScoOn = false }
                audio.isSpeakerphoneOn = want == Route.SPEAKER
            }
        } catch (e: Exception) {
            log("call: routing failed: ${e.javaClass.simpleName}", ": ${e.message}")
        }
    }

    @Suppress("DEPRECATION")
    private fun leaveRoute() {
        try {
            if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice()
            else { audio.stopBluetoothSco(); audio.isBluetoothScoOn = false; audio.isSpeakerphoneOn = false }
        } catch (_: Exception) {}
    }

    /** A headset that goes away must not send what is private to the loudspeaker: the call pauses. */
    private fun watchDevices() {
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) { if (!ended) route() }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                if (ended) return
                if (removed.any { Route.isHeadset(it.type) }) pause(Why.Device)
                route()
            }
        }
        deviceCb = cb
        audio.registerAudioDeviceCallback(cb, main)
    }

    private fun watchNetwork() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { scope.launch { flushQueued() } }
        }
        netCb = cb
        try { cm.registerDefaultNetworkCallback(cb) } catch (e: Exception) { netCb = null }
    }

    /** The headset's button: while the app speaks it stops; otherwise it mutes or unmutes. */
    private fun startSession() {
        try {
            val s = MediaSession(this, "egpt-call")
            s.setCallback(object : MediaSession.Callback() {
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    val k = IntentCompat.getParcelableExtra(mediaButtonIntent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                    val hit = k != null && k.action == KeyEvent.ACTION_DOWN && k.repeatCount == 0 && k.keyCode in buttons
                    if (hit) { if (speaker?.active == true && !paused) interrupt() else toggleMute() }
                    return hit || super.onMediaButtonEvent(mediaButtonIntent)
                }
            }, main)
            s.setPlaybackState(
                PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP)
                    .setState(PlaybackState.STATE_PLAYING, 0, 1f).build()
            )
            s.isActive = true
            session = s
        } catch (e: Exception) {
            log("call: headset button not available: ${e.javaClass.simpleName}", ": ${e.message}")
        }
    }

    private fun tone(kind: Int, ms: Int) {
        try {
            val g = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 35)
            g.startTone(kind, ms)
            main.postDelayed({ try { g.release() } catch (_: Exception) {} }, ms + 250L)
        } catch (_: Exception) {}
    }

    // ---- time ----

    private fun tick() {
        if (ended) return
        val now = SystemClock.elapsedRealtime()
        sync()
        if (!paused && awaiting > 0 && inflight == 0 && pending() == 0 && speaker?.active != true && !hearing) {
            when (StillWorking.next(now - waitBase, toned, says, lastSay, gaveUp)) {
                StillWorking.Act.Tone -> { toned = true; tone(ToneGenerator.TONE_PROP_ACK, 120) }
                StillWorking.Act.Say -> { says++; lastSay = now - waitBase; say(R.string.call_still_say) }
                StillWorking.Act.GiveUp -> { gaveUp = true; awaiting = 0; say(R.string.call_giveup_say); refresh() }
                StillWorking.Act.None -> {}
            }
        }
    }

    // ---- what is shown ----

    /** What he said that has no answer yet, as the screen shows it ("…" until its text is known). */
    private fun publishSaid() { CallHub.update { it.copy(waiting = said.map { s -> s.second.ifBlank { "\u2026" } }) } }

    private fun note(text: String) { CallHub.update { it.copy(note = text) } }

    private fun refresh() {
        if (ended) return
        val phase = CallPhase.of(false, paused, speaker?.active == true, hearing, inflight + pending(), awaiting)
        CallHub.update { it.copy(phase = phase, muted = muted, speaker = speakerOn) }
        val key = Triple(phase, muted, CallHub.ui.value.pauseLine)
        if (key == shown) return
        shown = key
        val t = target ?: return
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(who(t), phase, muted, CallHub.ui.value.startedAt))
    }

    private fun who(t: CallTarget) = "${t.emoji} ${t.being}".trim()

    private fun phaseText(p: Phase): Int = when (p) {
        Phase.Listening -> R.string.call_listening
        Phase.Hearing -> R.string.call_hearing
        Phase.Sending -> R.string.call_sending
        Phase.Thinking -> R.string.call_thinking
        Phase.Speaking -> R.string.call_speaking
        Phase.Paused -> R.string.call_paused
        Phase.Ended -> R.string.call_ended
    }

    private fun action(act: String, label: String, req: Int) = NotificationCompat.Action.Builder(
        0, label, PendingIntent.getService(this, req, Intent(this, CallService::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    ).build()

    private fun notification(who: String, phase: Phase, muted: Boolean, wall: Long): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_CALL, Lang.str(this, R.string.call_channel), NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null) })
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, CallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val line = if (phase == Phase.Paused) CallHub.ui.value.pauseLine else 0
        val text = Lang.str(this, if (line != 0) line else if (muted && phase == Phase.Listening) R.string.call_muted else phaseText(phase))
        return NotificationCompat.Builder(this, CH_CALL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(Lang.str(this, R.string.call_with, who))
            .setContentText(text)
            .setStyle(if (line != 0) NotificationCompat.BigTextStyle().bigText(text) else null)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setWhen(wall).setUsesChronometer(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(action(ACTION_HANGUP, Lang.str(this, R.string.call_hangup), 1))
            .addAction(action(ACTION_MUTE, Lang.str(this, if (muted) R.string.call_unmute else R.string.call_mute), 2))
            .build()
    }

    private fun enterForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= 30) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(NOTIF_ID, n)
    }

    private fun toast(res: Int) { Toast.makeText(applicationContext, Lang.str(this, res), Toast.LENGTH_LONG).show() }

    companion object {
        const val ACTION_START = "app.egpt.android.call.START"
        const val ACTION_HANGUP = "app.egpt.android.call.HANGUP"
        const val ACTION_MUTE = "app.egpt.android.call.MUTE"
        const val ACTION_SPEAKER = "app.egpt.android.call.SPEAKER"
        const val ACTION_INTERRUPT = "app.egpt.android.call.INTERRUPT"
        const val ACTION_RESUME = "app.egpt.android.call.RESUME"
        private const val NOTIF_ID = 0x43414C4C
        private val buttons = setOf(KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP)

        /** From the call screen, while it is in front: the microphone service may start only now (Android 14's while-in-use rule). */
        fun start(ctx: Context, t: CallTarget) {
            ctx.startForegroundService(t.into(Intent(ctx, CallService::class.java).setAction(ACTION_START)))
        }

        /** A button of the screen or the notification, for a call that is running; a no-op when none is. */
        fun command(ctx: Context, action: String) {
            if (!CallHub.active) return
            ctx.startService(Intent(ctx, CallService::class.java).setAction(action))
        }
    }
}
