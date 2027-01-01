package app.egpt.android.notify

import app.egpt.android.ui.Lang
import app.egpt.android.R
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import app.egpt.android.MainActivity
import app.egpt.android.net.Message
import app.egpt.android.ui.cleanBeingText

const val CH_CONNECTION = "connection"
const val CH_MESSAGES = "messages"
const val CH_OUTBOX = "outbox"
const val CH_WORK_RUNNING = "work_running"
const val CH_WORK_DONE = "work_done"
const val CH_PLUGINS = "plugins"
const val CH_VOICE = "voice"
const val CH_HEALTH = "health"
const val EXTRA_CHAT = "egpt_chat_id"
const val EXTRA_NODE = "egpt_node_id"
const val EXTRA_PLUGIN = "egpt_plugin"
const val KEY_REPLY = "reply_text"
const val ACTION_REPLY = "app.egpt.android.REPLY"
const val ACTION_MUTE = "app.egpt.android.MUTE"
const val ACTION_ANSWER = "app.egpt.android.ANSWER"
const val EXTRA_ASK_CHAT = "egpt_ask_chat"
const val EXTRA_ASK_ID = "egpt_ask_id"
const val EXTRA_ASK_ANSWER = "egpt_ask_answer"
// On a message notification itself, so it can be cleared after a process restart.
private const val SHOWN_NODE = "egpt_shown_node"
private const val SHOWN_CHAT = "egpt_shown_chat"
private const val SHOWN_TS = "egpt_shown_ts"
private const val SHOWN_KEEP = "egpt_shown_keep"

data class ChatRef(
    val id: String, val title: String, val being: String, val emoji: String,
    val nodeId: String = "", val nodeName: String = ""
) {
    /** Unique across nodes; used for mute, viewing and notification ids. */
    val key: String get() = "$nodeId|$id"
}

object Notifier {
    private val lines = HashMap<String, ArrayDeque<String>>()
    private val ids = HashMap<String, MutableSet<Int>>()

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_CONNECTION, Lang.str(ctx, R.string.ch_connection), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_MESSAGES, Lang.str(ctx, R.string.ch_messages), NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_HEALTH, Lang.str(ctx, R.string.ch_health), NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_OUTBOX, Lang.str(ctx, R.string.ch_outbox), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_PLUGINS, Lang.str(ctx, R.string.ch_plugins), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_VOICE, Lang.str(ctx, R.string.voice_notes), NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null) })
        nm.createNotificationChannelGroup(NotificationChannelGroup("work", Lang.str(ctx, R.string.status_background)))
        nm.createNotificationChannel(
            NotificationChannel(CH_WORK_RUNNING, Lang.str(ctx, R.string.ch_work_running), NotificationManager.IMPORTANCE_LOW).apply {
                group = "work"
                setSound(null, null)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_WORK_DONE, Lang.str(ctx, R.string.ch_work_done), NotificationManager.IMPORTANCE_DEFAULT).apply { group = "work" }
        )
    }

    private fun healthId(nodeId: String, subject: String) = "health|$nodeId|$subject".hashCode()

    /** One notification per node or network: "is down" always alerts; "is back" replaces it in place or comes new, silent, and times out. */
    fun showHealth(ctx: Context, nodeId: String, subject: String, text: String, back: Boolean) {
        val open = PendingIntent.getActivity(
            ctx, 2, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = NotificationCompat.Builder(ctx, CH_HEALTH)
            .setSmallIcon(if (back) android.R.drawable.stat_notify_sync_noanim else android.R.drawable.stat_sys_warning)
            .setContentTitle(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
        if (back) b.setSilent(true).setTimeoutAfter(60 * 60_000L)
        post(ctx, healthId(nodeId, subject), b.build())
    }

    fun cancelHealth(ctx: Context, nodeId: String, subject: String) {
        try { NotificationManagerCompat.from(ctx).cancel(healthId(nodeId, subject)) } catch (_: SecurityException) {}
    }

    fun stripMarkdown(text: String): String = text
        .replace(Regex("```[a-zA-Z0-9]*"), "")
        .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
        .replace(Regex("(?m)^\\s*#{1,6}\\s+"), "")
        .replace(Regex("(?m)^\\s*[-*+]\\s+"), "• ")
        .replace("**", "").replace("`", "")
        .replace(Regex("(?<![\\w*])\\*(\\S[^*]*?)\\*"), "$1")
        .replace(Regex("\\s*\\n\\s*"), " ")
        .trim()

    fun preview(chat: ChatRef, m: Message): String {
        val body = stripMarkdown(cleanBeingText(m.text, chat.being))
        val f = m.file ?: return body
        return ("📎 ${f.name}" + if (body.isNotBlank()) " - $body" else "")
    }

    private fun title(chat: ChatRef) =
        "${chat.emoji} ${chat.being}".trim() + if (chat.nodeName.isNotBlank()) " · ${chat.nodeName}" else ""
    private fun summaryId(chat: ChatRef) = chat.key.hashCode()
    private fun group(chat: ChatRef) = "egpt:" + chat.key

    private fun tapIntent(ctx: Context, chat: ChatRef, id: Int): PendingIntent =
        PendingIntent.getActivity(
            ctx, id,
            Intent(ctx, MainActivity::class.java).putExtra(EXTRA_CHAT, chat.id).putExtra(EXTRA_NODE, chat.nodeId)
                .setData(Uri.parse("egpt://chat/$id")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun extras(i: Intent, chat: ChatRef, id: Int, summary: Boolean): Intent = i
        .putExtra(EXTRA_CHAT, chat.id).putExtra(EXTRA_NODE, chat.nodeId).putExtra("title", chat.title).putExtra("being", chat.being)
        .putExtra("emoji", chat.emoji).putExtra("nodeName", chat.nodeName).putExtra("nid", id).putExtra("summary", summary)
        .setData(Uri.parse("egpt://${i.action}/$id"))

    private fun answerAction(ctx: Context, chat: ChatRef, id: Int, ask: Ask, b: AskButton): NotificationCompat.Action {
        val i = extras(Intent(ctx, NotifyReceiver::class.java).setAction(ACTION_ANSWER), chat, id, false)
            .putExtra(EXTRA_ASK_CHAT, ask.chatId).putExtra(EXTRA_ASK_ID, ask.id).putExtra(EXTRA_ASK_ANSWER, b.answer)
            .setData(Uri.parse("egpt://answer/$id/${Uri.encode(b.answer)}"))
        return NotificationCompat.Action.Builder(
            0, b.label, PendingIntent.getBroadcast(ctx, id, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        ).build()
    }

    private fun builder(
        ctx: Context, chat: ChatRef, id: Int, summary: Boolean, ts: Long, keep: Boolean, ask: Ask? = null
    ): NotificationCompat.Builder {
        val reply = PendingIntent.getBroadcast(
            ctx, id, extras(Intent(ctx, NotifyReceiver::class.java).setAction(ACTION_REPLY), chat, id, summary),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val mute = PendingIntent.getBroadcast(
            ctx, id, extras(Intent(ctx, NotifyReceiver::class.java).setAction(ACTION_MUTE), chat, id, summary),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val replyAction = NotificationCompat.Action.Builder(0, Lang.str(ctx, R.string.reply), reply)
            .addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel(Lang.str(ctx, R.string.reply)).build())
            .setAllowGeneratedReplies(false).build()
        val b = NotificationCompat.Builder(ctx, CH_MESSAGES)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title(chat))
            .setSubText(chat.title)
            .setContentIntent(tapIntent(ctx, chat, id))
            .setAutoCancel(true)
            .setGroup(group(chat))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .addExtras(Bundle().apply {
                putString(SHOWN_NODE, chat.nodeId)
                putString(SHOWN_CHAT, chat.id)
                putString("title", chat.title)
                putString("being", chat.being)
                putString("emoji", chat.emoji)
                putString("nodeName", chat.nodeName)
                putLong(SHOWN_TS, ts)
                putBoolean(SHOWN_KEEP, keep)
            })
        val buttons = if (ask != null && !summary) AskButtons.of(ask, Lang.str(ctx, R.string.ask_yes), Lang.str(ctx, R.string.ask_no)) else emptyList()
        if (ask == null || buttons.isEmpty()) return b.addAction(replyAction).addAction(0, Lang.str(ctx, R.string.mute_chat), mute)
        buttons.forEach { b.addAction(answerAction(ctx, chat, id, ask, it)) }
        if (AskButtons.keepsReply(buttons)) b.addAction(replyAction)
        return b
    }

    private fun post(ctx: Context, id: Int, n: android.app.Notification) {
        val nm = NotificationManagerCompat.from(ctx)
        try { nm.notify(id, n) } catch (_: SecurityException) {}
    }

    /** This app's message notifications now showing. */
    private fun showing(ctx: Context): List<StatusBarNotification> = try {
        ctx.getSystemService(NotificationManager::class.java).activeNotifications
            .filter { it.notification.extras.getString(SHOWN_CHAT) != null }
    } catch (_: Exception) { emptyList() }

    private val StatusBarNotification.ts get() = notification.extras.getLong(SHOWN_TS)
    private val StatusBarNotification.keep get() = notification.extras.getBoolean(SHOWN_KEEP)
    private val StatusBarNotification.isSummary get() = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0

    /** [ts]: the newest message's. [keep]: it says a failure. */
    private fun postSummary(ctx: Context, chat: ChatRef, ts: Long, keep: Boolean) {
        val l = lines[chat.key] ?: return
        val id = summaryId(chat)
        val style = NotificationCompat.InboxStyle().setSummaryText(chat.title)
        l.forEach { style.addLine(it) }
        val n = builder(ctx, chat, id, true, ts, keep)
            .setContentText(l.last())
            .setStyle(style)
            .setNumber(l.size)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setOnlyAlertOnce(true)
            .build()
        ids.getOrPut(chat.key) { mutableSetOf() }.add(id)
        post(ctx, id, n)
    }

    private fun remember(chat: ChatRef, line: String) {
        val l = lines.getOrPut(chat.key) { ArrayDeque() }
        l.addLast(line)
        while (l.size > 6) l.removeFirst()
    }

    @Synchronized
    fun show(ctx: Context, chat: ChatRef, m: Message, ask: Ask? = null) {
        val text = preview(chat, m)
        val id = chat.key.hashCode() * 31 + (m.seq.toInt() + 1)
        val n = builder(ctx, chat, id, false, m.ts, ask != null, ask)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setWhen(if (m.ts > 0) m.ts else System.currentTimeMillis())
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .build()
        ids.getOrPut(chat.key) { mutableSetOf() }.add(id)
        remember(chat, text)
        val summary = showing(ctx).firstOrNull { it.id == summaryId(chat) }
        post(ctx, id, n)
        postSummary(ctx, chat, maxOf(m.ts, summary?.ts ?: 0L), summary?.keep == true)
    }

    /** Background-work status: quiet while running, with sound when done. Tapping opens the chat. */
    @Synchronized
    fun showWork(ctx: Context, chat: ChatRef, done: Boolean, text: String, seq: Long) {
        val id = if (done) ("work-done:" + chat.key + seq).hashCode() else ("work-run:" + chat.key).hashCode()
        val b = NotificationCompat.Builder(ctx, if (done) CH_WORK_DONE else CH_WORK_RUNNING)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(Lang.str(ctx, if (done) R.string.work_done_title else R.string.work_running_title, chat.emoji).replace("  ", " "))
            .setSubText(chat.title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(tapIntent(ctx, chat, id))
            .setAutoCancel(done)
            .setOngoing(!done)
            .setOnlyAlertOnce(true)
            .setPriority(if (done) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_LOW)
        if (done) {
            NotificationManagerCompat.from(ctx).cancel(("work-run:" + chat.key).hashCode())
        }
        post(ctx, id, b.build())
    }

    private fun pluginNotificationId(nodeId: String, name: String) = ("plugin:$nodeId:$name").hashCode()

    /** A quiet "TITLE: N pending" with no content; tapping opens the app on that plugin's tab. */
    @Synchronized
    fun showPlugin(ctx: Context, nodeId: String, name: String, text: String) {
        try { ensureChannels(ctx) } catch (_: Exception) {}
        val id = pluginNotificationId(nodeId, name)
        val tap = PendingIntent.getActivity(
            ctx, id,
            Intent(ctx, MainActivity::class.java).putExtra(EXTRA_PLUGIN, name)
                .setData(Uri.parse("egpt://plugin/" + Uri.encode(name))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, CH_PLUGINS)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(text)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        post(ctx, id, n)
    }

    fun cancelPlugin(ctx: Context, nodeId: String, name: String) {
        try { NotificationManagerCompat.from(ctx).cancel(pluginNotificationId(nodeId, name)) } catch (_: Exception) {}
    }

    private fun channelImportance(ctx: Context, id: String): String =
        if (Build.VERSION.SDK_INT < 26) "n/a"
        else ctx.getSystemService(NotificationManager::class.java).getNotificationChannel(id)?.importance?.toString() ?: "missing"

    private fun permissionGranted(ctx: Context) =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** One line on what the system will let us show. Channel importance 0 means the user blocked it. */
    fun health(ctx: Context): String {
        val enabled = NotificationManagerCompat.from(ctx).areNotificationsEnabled()
        val exempt = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
        return "POST_NOTIFICATIONS granted: ${permissionGranted(ctx)}; app notifications enabled: $enabled; " +
            "channels Messages=${channelImportance(ctx, CH_MESSAGES)} Connection=${channelImportance(ctx, CH_CONNECTION)}; " +
            "battery exempt: $exempt"
    }

    /** Posts a local notification on the Messages channel, independent of the stream; returns what happened. */
    fun test(ctx: Context): String {
        ensureChannels(ctx)
        val problems = mutableListOf<String>()
        if (!permissionGranted(ctx)) problems += Lang.str(ctx, R.string.test_perm)
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) problems += Lang.str(ctx, R.string.test_off)
        if (channelImportance(ctx, CH_MESSAGES) == "0") problems += Lang.str(ctx, R.string.test_channel)
        if (problems.isNotEmpty()) return Lang.str(ctx, R.string.test_blocked, problems.joinToString(", "))
        val open = PendingIntent.getActivity(
            ctx, 77, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, CH_MESSAGES)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(Lang.str(ctx, R.string.test_title))
            .setContentText(Lang.str(ctx, R.string.test_text))
            .setContentIntent(open).setAutoCancel(true).build()
        return try {
            NotificationManagerCompat.from(ctx).notify(999001, n)
            Lang.str(ctx, R.string.test_posted)
        } catch (t: Throwable) {
            "Failed: ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    /** Quiet confirmation that an outbox note reached its chat. */
    fun outboxSent(ctx: Context, noteId: String, label: String, title: String) {
        val open = PendingIntent.getActivity(
            ctx, noteId.hashCode(), Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, CH_OUTBOX)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(Lang.str(ctx, R.string.sent_to, label))
            .setContentText(title)
            .setContentIntent(open).setAutoCancel(true).setTimeoutAfter(15000)
            .setPriority(NotificationCompat.PRIORITY_LOW).setSilent(true).build()
        post(ctx, ("outbox:" + noteId).hashCode(), n)
    }

    /** A recorded voice note that could not go out yet; the outbox sends it when the node answers. */
    fun voiceSaved(ctx: Context, id: String, nodeName: String) {
        val open = PendingIntent.getActivity(
            ctx, id.hashCode(), Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, CH_OUTBOX)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(Lang.str(ctx, R.string.voice_saved))
            .setContentText(Lang.str(ctx, R.string.voice_saved_text, nodeName.ifBlank { Lang.str(ctx, R.string.node_the) }))
            .setContentIntent(open).setAutoCancel(true).setTimeoutAfter(15000)
            .setPriority(NotificationCompat.PRIORITY_LOW).setSilent(true).build()
        post(ctx, ("voice-saved:" + id).hashCode(), n)
    }

    fun voiceNotifId(clientId: String) = ("voice-item:" + clientId).hashCode()

    private fun voiceAction(ctx: Context, action: String, clientId: String, label: String): NotificationCompat.Action {
        val i = Intent(ctx, app.egpt.android.voice.VoiceActionReceiver::class.java).setAction(action)
            .putExtra(app.egpt.android.voice.VoiceActionReceiver.EXTRA_ID, clientId)
            .setData(Uri.parse("egpt://voice-item/$action/$clientId"))
        return NotificationCompat.Action.Builder(
            0, label, PendingIntent.getBroadcast(ctx, (action + clientId).hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        ).build()
    }

    /** The 10 minute limit stopped a note: it is held until the user chooses Send or Delete. */
    fun voiceHeld(ctx: Context, clientId: String, label: String) {
        ensureChannels(ctx)
        val n = NotificationCompat.Builder(ctx, CH_VOICE)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(Lang.str(ctx, R.string.voice_held, label))
            .setContentText(Lang.str(ctx, R.string.not_sent_yet))
            .setOnlyAlertOnce(true).setAutoCancel(false)
            .addAction(voiceAction(ctx, app.egpt.android.voice.VoiceActionReceiver.ACTION_SEND, clientId, Lang.str(ctx, R.string.send)))
            .addAction(voiceAction(ctx, app.egpt.android.voice.VoiceActionReceiver.ACTION_DELETE, clientId, Lang.str(ctx, R.string.delete)))
            .build()
        post(ctx, voiceNotifId(clientId), n)
    }

    /** The node refused a voice note, or a note's file, for good (4xx other than 408/429). */
    fun voiceFailed(ctx: Context, clientId: String, label: String, reason: String, noteFile: Boolean = false) {
        ensureChannels(ctx)
        val title = if (noteFile) Lang.str(ctx, R.string.note_file_failed, reason) else Lang.str(ctx, R.string.voice_failed, label, reason)
        val n = NotificationCompat.Builder(ctx, CH_VOICE)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setStyle(NotificationCompat.BigTextStyle().bigText(title))
            .setAutoCancel(false)
            .addAction(voiceAction(ctx, app.egpt.android.voice.VoiceActionReceiver.ACTION_DELETE, clientId, Lang.str(ctx, R.string.delete)))
            .build()
        post(ctx, voiceNotifId(clientId), n)
    }

    fun cancelVoice(ctx: Context, clientId: String) {
        try { NotificationManagerCompat.from(ctx).cancel(voiceNotifId(clientId)) } catch (_: Exception) {}
    }

    fun cancelRunningWork(ctx: Context, chat: ChatRef) {
        NotificationManagerCompat.from(ctx).cancel(("work-run:" + chat.key).hashCode())
    }

    /**
     * After a reply, show it on the notification that carried the reply box. A [failed] one is kept when the chat is read
     * elsewhere; so is a question, unless [answered].
     */
    @Synchronized
    fun showReply(ctx: Context, chat: ChatRef, nid: Int, summary: Boolean, body: String, failed: Boolean, answered: Boolean = false) {
        remember(chat, body)
        val now = showing(ctx)
        val own = now.firstOrNull { it.id == nid }
        val top = now.firstOrNull { it.id == summaryId(chat) }
        if (!summary) {
            val n = builder(ctx, chat, nid, false, own?.ts ?: 0L, failed || (!answered && own?.keep == true))
                .setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setOnlyAlertOnce(true).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN).build()
            post(ctx, nid, n)
        }
        postSummary(ctx, chat, top?.ts ?: 0L, top?.keep == true || (summary && failed))
    }

    /** Chat ids of [nodeId] with message notifications showing. */
    fun showingChats(ctx: Context, nodeId: String): Set<String> = showing(ctx)
        .filter { it.notification.extras.getString(SHOWN_NODE) == nodeId }
        .mapNotNull { it.notification.extras.getString(SHOWN_CHAT) }.toSet()

    /** Read on another device up to [mark]: drops what it covers; newer ones, questions and failures stay. */
    @Synchronized
    fun clearRead(ctx: Context, key: String, mark: Mark) {
        val mine = showing(ctx).filter {
            val x = it.notification.extras
            "${x.getString(SHOWN_NODE)}|${x.getString(SHOWN_CHAT)}" == key
        }
        val (summaries, children) = mine.partition { it.isSummary }
        val summary = summaries.firstOrNull()
        // A summary left alone stands for its newest message.
        val gone = Seen.read((children.ifEmpty { summaries }).map { Shown(it.id, it.ts, it.keep) }, mark)
        if (gone.isEmpty()) return
        val nm = NotificationManagerCompat.from(ctx)
        val left = children.filter { it.id !in gone }.sortedBy { it.ts }
        gone.forEach { nm.cancel(it) }
        ids[key]?.removeAll(gone)
        if (left.isEmpty()) {
            if (summary?.keep == true) return
            summary?.let { nm.cancel(it.id) }
            ids.remove(key)
            lines.remove(key)
        } else if (summary != null) {
            val x = summary.notification.extras
            val chat = ChatRef(
                x.getString(SHOWN_CHAT).orEmpty(), x.getString("title").orEmpty(), x.getString("being").orEmpty(),
                x.getString("emoji").orEmpty(), x.getString(SHOWN_NODE).orEmpty(), x.getString("nodeName").orEmpty()
            )
            lines.remove(key)
            left.forEach { remember(chat, it.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()) }
            postSummary(ctx, chat, left.last().ts, summary.keep)
        }
    }

    @Synchronized
    fun cancelChat(ctx: Context, key: String) {
        val nm = NotificationManagerCompat.from(ctx)
        ids.remove(key)?.forEach { nm.cancel(it) }
        nm.cancel(key.hashCode())
        lines.remove(key)
    }
}
