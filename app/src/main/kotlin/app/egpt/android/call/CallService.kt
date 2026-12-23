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
import android.media.AudioManager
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
import app.egpt.android.ui.detectTextLocale
import app.egpt.android.voice.VoiceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
    private var ticker: Job? = null
    private var watcher: Job? = null
    private var speakJob: Job? = null
    private var deviceCb: AudioDeviceCallback? = null
    private var netCb: ConnectivityManager.NetworkCallback? = null
    private val speakQueue = Channel<List<String>>(Channel.UNLIMITED)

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
    private var lostAt = 0L
    private var shown: Pair<Phase, Boolean>? = null

    private val turns = HashMap<String, CallTimings>()
    private val planners = HashMap<String, SpeechPlanner>()
    private val silenced = HashSet<String>()
    private var lastLang = "en"
    private var waitBase = 0L
    private var toned = false
    private var says = 0
    private var lastSay = 0L
    private var gaveUp = false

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
            Diag.log(this, "call: could not start: ${e.javaClass.simpleName}: ${e.message}")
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
        Diag.log(this, "call: started with ${t.being} in ${t.label} (${if (t.door) "group" else "own chat"})")
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        val got = requestFocus()
        route()
        watchDevices()
        watchNetwork()
        startSession()
        speaker = CallSpeaker(this, object : CallSpeaker.Events {
            override fun spokeFirst() = answerStarted()
            override fun spokeAll() { micBlockedUntil = SystemClock.elapsedRealtime() + 400; main.postDelayed({ sync() }, 450); refresh() }
            override fun engineFailed() { toast(R.string.call_no_engine); endCall() }
        })
        speakJob = scope.launch {
            for (batch in speakQueue) {
                val mine = epoch
                val tagged = batch.map { it to langOf(it) }
                if (mine == epoch) speaker?.say(tagged)
                sync()
            }
        }
        scope.launch {
            try {
                val f = ChatFeed(api!!, t.chatId, scope, { l -> onLine(l) }) { up -> linked(up) }
                feed = f
                f.begin()
            } catch (e: Exception) {
                Diag.log(this@CallService, "call: chat not followed: ${e.message}")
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
            leaveRoute()
            audio.mode = AudioManager.MODE_NORMAL
        }
        File(cacheDir, "call").deleteRecursively()
        val pairing = node
        if (pairing != null && queued.isNotEmpty()) {
            // What he said while offline stays in the outbox, as every voice note: it is told, and one more try goes out now.
            for (id in queued) if (VoiceStore.isPending(this, id)) Notifier.voiceSaved(applicationContext, id, pairing.nodeName)
            val app = applicationContext
            CoroutineScope(Dispatchers.IO).launch { try { OutboxSender.flush(app, pairing) } catch (_: Exception) {} }
        }
        if (target != null) Diag.log(this, "call: ended")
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
            if (ended) return
            val l = ((db + 70f) / 55f).coerceIn(0f, 1f)
            CallHub.update { it.copy(level = l) }
            if (speaking != hearing) { hearing = speaking; speaker?.hold(speaking); refresh() }
        }

        override fun started() {
            if (ended) return
            hearing = true
            speaker?.hold(true)
            if (speaker?.talking == true && CallPrefs.bargeIn(this@CallService)) interrupt()
            refresh()
        }

        override fun utterance(pcm: ShortArray, speechMs: Int, peakDb: Float, floorDb: Float, endedAtMs: Long, cut: Boolean) {
            if (ended) return
            hearing = false
            speaker?.hold(false)
            micFails = 0
            Diag.log(this@CallService, "call: heard ${speechMs} ms of speech, peak ${peakDb.toInt()} dB, floor ${floorDb.toInt()} dB${if (cut) ", cut at the limit" else ""}")
            send(pcm, speechMs, endedAtMs)
        }

        override fun dead() { micLost("silent capture") }

        override fun failed(why: String) { micLost(why) }
    }

    private fun micLost(why: String) {
        if (ended) return
        Diag.log(this, "call: microphone lost ($why)")
        mic?.stop(); mic = null
        hearing = false
        speaker?.hold(false)
        micFails++
        if (micFails == 3) say(R.string.call_mic_busy_say)
        main.postDelayed({ sync() }, if (micFails < 3) 800L else 5000L)
    }

    /** The microphone is open exactly when it should be: not muted, not paused, not while the app speaks (unless he may cut in). */
    private fun sync() {
        if (ended) return
        val talking = speaker?.active == true
        val bargeIn = CallPrefs.bargeIn(this)
        val want = !muted && !paused && (hearing || !talking || bargeIn)
        val open = mic?.isRunning == true
        if (!want && open) { mic?.stop(); mic = null; hearing = false; speaker?.hold(false) }
        if (want && !open && SystemClock.elapsedRealtime() >= micBlockedUntil) {
            val m = MicCapture(this, EndpointConfig(silenceMs = CallPrefs.silenceMs(this)), bargeIn, micEvents())
            if (m.start()) mic = m else { micLost("could not open"); return }
        }
        mic?.setExtraMargin(if (talking && bargeIn) 8f else 0f)
        refresh()
    }

    private fun send(pcm: ShortArray, speechMs: Int, endedAt: Long) {
        val t = CallTimings()
        t.endOfSpeech = endedAt; t.detected = SystemClock.elapsedRealtime(); t.audioMs = speechMs
        val tgt = target ?: return
        val pairing = node ?: return
        tone(ToneGenerator.TONE_PROP_BEEP, 80)
        inflight++
        waitBase = SystemClock.elapsedRealtime(); toned = false; says = 0; lastSay = 0; gaveUp = false
        refresh()
        scope.launch {
            val stamp = System.currentTimeMillis()
            val dir = File(cacheDir, "call").apply { mkdirs() }
            val f = File(dir, "voice-$stamp.wav")
            withContext(Dispatchers.IO) { WavFile.write(f, pcm) }
            t.bytes = f.length()
            val item = VoiceItem(pairing.id, tgt.chatId, tgt.label, UUID.randomUUID().toString(), "audio/wav", stamp, pairing.nodeName)
            turns[item.fileName] = t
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
                    Diag.log(this, "call: refused: ${VoiceQueue.reason(e)}")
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
            Diag.log(this, "call: offline, what he says is kept in the outbox")
            note(getString(R.string.call_offline_note))
            say(R.string.call_offline_say)
        }
        if (watcher?.isActive != true) watcher = scope.launch {
            while (queued.isNotEmpty()) {
                delay(4000)
                flushQueued()
            }
        }
    }

    private suspend fun flushQueued() {
        val pairing = node ?: return
        if (queued.isEmpty()) return
        try { OutboxSender.flush(applicationContext, pairing) } catch (e: Exception) { Diag.log(this, "call: outbox: ${e.message}") }
        val gone = queued.filter { !VoiceStore.isPending(this, it) }
        for (id in gone) {
            queued.remove(id)
            if (VoiceStore.find(this, id) != null) { note(getString(R.string.call_not_sent, "")); say(R.string.call_not_sent_say) } else awaiting++
        }
        if (queued.isEmpty() && offline) {
            offline = false
            note("")
            Diag.log(this, "call: back online, the outbox is empty")
            say(R.string.call_online_say)
        }
        refresh()
    }

    // ---- what the chat says ----

    private fun linked(up: Boolean) {
        if (!up) Diag.log(this, "call: chat stream down, reconnecting")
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
            }
            return
        }
        if (l.from != tgt.being || l.kind == "work" || l.id in (feed?.before ?: emptySet<String>()) || l.id in silenced) return
        val planner = planners.getOrPut(l.id) { SpeechPlanner(tgt.being) }
        val out = planner.update(l.text, l.done)
        if (out.isEmpty()) return
        for (t in turns.values) if (t.sent > 0 && t.firstWords == 0L) t.firstWords = now
        awaiting = 0
        val shownText = SpeakText.clean(l.text, tgt.being, l.done).replace('\n', ' ').take(600)
        CallHub.update { it.copy(answer = shownText) }
        speakQueue.trySend(out)
        refresh()
    }

    private fun answerStarted() {
        val now = SystemClock.elapsedRealtime()
        val done = turns.entries.filter { it.value.firstWords > 0 && it.value.speechStart == 0L }
        for ((name, t) in done) {
            t.speechStart = now
            Diag.log(this, t.line())
            turns.remove(name)
        }
        sync()
    }

    private suspend fun langOf(s: String): String {
        SpeakText.lang(s)?.let { lastLang = it; return it }
        if (s.length >= 20) {
            val l = withContext(Dispatchers.IO) { detectTextLocale(this@CallService, s) }?.language
            if (l == "es" || l == "en") { lastLang = l; return l }
        }
        return lastLang
    }

    /** One of the app's own short phrases, in the app's language: the being's words are never made up. */
    private fun say(res: Int) {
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
        epoch++
        while (speakQueue.tryReceive().isSuccess) { /* drained */ }
        silenced.addAll(planners.keys)
        planners.clear()
        speaker?.stop()
        micBlockedUntil = SystemClock.elapsedRealtime() + 300
        main.postDelayed({ sync() }, 350)
        refresh()
    }

    private fun pause(reason: Why) {
        if (paused || ended) return
        paused = true
        why = reason
        Diag.log(this, "call: paused ($reason)")
        interrupt()
        mic?.stop(); mic = null; hearing = false
        refresh()
    }

    private fun resume(regained: Boolean = false) {
        if (!paused || ended) return
        if (!regained && !requestFocus()) { note(getString(R.string.call_paused_note)); return }
        paused = false
        why = Why.None
        lostAt = 0
        route()
        Diag.log(this, "call: resumed")
        sync()
    }

    // ---- audio ----

    private fun requestFocus(): Boolean {
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        try { focus?.let { audio.abandonAudioFocusRequest(it) } } catch (_: Exception) {}
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener({ change -> main.post { focusChanged(change) } }, main).build()
        focus = req
        return audio.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun focusChanged(change: Int) {
        if (ended) return
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pause(Why.Lost)
            // A speech engine may take focus for its own utterance: while he is being read to, only a loss that lasts counts (see tick).
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (speaker?.talking == true) lostAt = SystemClock.elapsedRealtime() else pause(Why.Transient)
            AudioManager.AUDIOFOCUS_GAIN -> { lostAt = 0; if (paused && why == Why.Transient) resume(regained = true) }
        }
    }

    @Suppress("DEPRECATION")
    private fun route() {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val devs = audio.availableCommunicationDevices
                val want = Route.choose(devs.map { it.type }, speakerOn)
                val dev = devs.firstOrNull { it.type == want }
                if (dev != null) audio.setCommunicationDevice(dev) else audio.clearCommunicationDevice()
            } else {
                var outs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
                if (8 in outs) outs = outs + Route.BLUETOOTH_SCO
                val want = Route.choose(outs, speakerOn)
                if (want == Route.BLUETOOTH_SCO) { audio.startBluetoothSco(); audio.isBluetoothScoOn = true }
                else { audio.stopBluetoothSco(); audio.isBluetoothScoOn = false }
                audio.isSpeakerphoneOn = want == Route.SPEAKER
            }
        } catch (e: Exception) {
            Diag.log(this, "call: routing failed: ${e.javaClass.simpleName}: ${e.message}")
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
                    if (hit) { if (speaker?.active == true) interrupt() else toggleMute() }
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
            Diag.log(this, "call: headset button not available: ${e.message}")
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
        if (lostAt > 0 && speaker?.talking != true && now - lostAt > 1500) { lostAt = 0; pause(Why.Transient) }
        sync()
        if (awaiting > 0 && inflight == 0 && queued.isEmpty() && speaker?.active != true && !hearing) {
            when (StillWorking.next(now - waitBase, toned, says, lastSay, gaveUp)) {
                StillWorking.Act.Tone -> { toned = true; tone(ToneGenerator.TONE_PROP_ACK, 120) }
                StillWorking.Act.Say -> { says++; lastSay = now - waitBase; say(R.string.call_still_say) }
                StillWorking.Act.GiveUp -> { gaveUp = true; awaiting = 0; say(R.string.call_giveup_say); refresh() }
                StillWorking.Act.None -> {}
            }
        }
    }

    // ---- what is shown ----

    private fun note(text: String) { CallHub.update { it.copy(note = text) } }

    private fun refresh() {
        if (ended) return
        val phase = CallPhase.of(false, paused, speaker?.active == true, hearing, inflight + queued.size, awaiting)
        CallHub.update { it.copy(phase = phase, muted = muted, speaker = speakerOn) }
        val key = phase to muted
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
        return NotificationCompat.Builder(this, CH_CALL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(Lang.str(this, R.string.call_with, who))
            .setContentText(Lang.str(this, if (muted && phase == Phase.Listening) R.string.call_muted else phaseText(phase)))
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
