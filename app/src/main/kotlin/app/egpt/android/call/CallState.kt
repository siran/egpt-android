package app.egpt.android.call

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Where a call goes: one chat of one node, and the being in it (in a group, the being whose door the chat is). */
data class CallTarget(
    val nodeId: String, val chatId: String, val label: String, val being: String, val emoji: String, val door: Boolean
) {
    fun into(i: Intent): Intent = i.putExtra("node", nodeId).putExtra("chat", chatId).putExtra("label", label)
        .putExtra("being", being).putExtra("emoji", emoji).putExtra("door", door)

    companion object {
        fun from(i: Intent): CallTarget? {
            val node = i.getStringExtra("node") ?: return null
            val chat = i.getStringExtra("chat") ?: return null
            return CallTarget(node, chat, i.getStringExtra("label").orEmpty(), i.getStringExtra("being").orEmpty(), i.getStringExtra("emoji").orEmpty(), i.getBooleanExtra("door", false))
        }
    }
}

/** What the call screen draws. Only the service writes it. */
data class CallUi(
    val active: Boolean = false,
    val phase: Phase = Phase.Ended,
    val being: String = "",
    val emoji: String = "",
    val label: String = "",
    val level: Float = 0f,
    val heard: String = "",
    val answer: String = "",
    /** The message [answer] is, so the screen knows a new one. */
    val answerId: String = "",
    /** What he said that the being has not answered yet, oldest first ("\u2026" for a voice note not yet transcribed). */
    val waiting: List<String> = emptyList(),
    val muted: Boolean = false,
    val speaker: Boolean = true,
    /** A short line of what is wrong or waiting (offline, nothing sent, an error); "" when nothing. */
    val note: String = "",
    /** While paused, the string that says why; 0 otherwise. */
    val pauseLine: Int = 0,
    val startedAt: Long = 0L
)

object CallHub {
    val ui = MutableStateFlow(CallUi())

    val active: Boolean get() = ui.value.active

    fun update(f: (CallUi) -> CallUi) = ui.update(f)
}
