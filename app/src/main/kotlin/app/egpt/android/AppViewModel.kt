package app.egpt.android

import android.app.Application
import android.os.Build
import android.util.Log
import app.egpt.android.net.describeError
import app.egpt.android.net.normalizeUrl
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.egpt.android.data.NotesStore
import app.egpt.android.data.Pairing
import app.egpt.android.data.PairingStore
import app.egpt.android.net.ChatInfo
import app.egpt.android.net.Message
import app.egpt.android.net.NodeApi
import app.egpt.android.net.NodeStatus
import app.egpt.android.target.EgptNodeTarget
import app.egpt.android.target.Recipient
import app.egpt.android.target.Target
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val notes = NotesStore(File(app.filesDir, "notes.json"))
    private val pairingStore = PairingStore(app)

    private val _pairing = MutableStateFlow(pairingStore.load())
    val pairing: StateFlow<Pairing?> = _pairing

    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val info = MutableStateFlow<String?>(null)
    val lastError = MutableStateFlow<String?>(null)

    val status = MutableStateFlow<NodeStatus?>(null)
    val chats = MutableStateFlow<List<ChatInfo>>(emptyList())
    val openChat = MutableStateFlow<ChatInfo?>(null)
    val messages = MutableStateFlow<List<Message>>(emptyList())
    val recipients = MutableStateFlow<List<Recipient>>(emptyList())

    private var chatJob: Job? = null

    private fun api(): NodeApi? = _pairing.value?.let { NodeApi(it.url, it.token) }

    /** The only target in v0.1; others (web SI, local SI, peer node) would be added here. */
    fun target(): Target? = api()?.let { EgptNodeTarget(it, _pairing.value?.nodeName.orEmpty()) }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            busy.value = true
            lastError.value = null
            try {
                block()
            } catch (e: Exception) {
                Log.w("egpt", "call failed", e)
                describeError(e).let { error.value = it; lastError.value = it }
            } finally {
                busy.value = false
            }
        }
    }

    fun clearMessages() { error.value = null; info.value = null }

    fun pair(url: String, code: String) = run {
        val clean = normalizeUrl(url)
        Log.i("egpt", "pairing with $clean")
        val device = Build.MODEL ?: "android"
        val r = NodeApi(clean, null).pair(code.trim(), device)
        val p = Pairing(clean, r.token, r.nodeName, r.nodeVersion, device)
        pairingStore.save(p)
        _pairing.value = p
    }

    fun unpair() {
        closeChat()
        pairingStore.clear()
        _pairing.value = null
        status.value = null
        chats.value = emptyList()
        recipients.value = emptyList()
    }

    fun refreshStatus() = run {
        val api = api() ?: return@run
        status.value = api.status()
    }

    fun refreshChats() = run {
        val api = api() ?: return@run
        chats.value = api.chats().sortedByDescending { it.lastTs }
    }

    fun startChat(being: String) = run {
        val api = api() ?: return@run
        enter(api, api.openChat(being))
    }

    fun enterChat(chat: ChatInfo) = run {
        val api = api() ?: return@run
        enter(api, chat)
    }

    private suspend fun enter(api: NodeApi, chat: ChatInfo) {
        chatJob?.cancel()
        messages.value = emptyList()
        openChat.value = chat
        val page = api.messages(chat.id, 0)
        merge(page.messages)
        chatJob = viewModelScope.launch {
            api.events(chat.id) { messages.value.maxOfOrNull { it.seq } ?: 0L }
                .catch { describeError(it).let { m -> error.value = m; lastError.value = m } }
                .collect { merge(listOf(it)) }
        }
    }

    private fun merge(incoming: List<Message>) {
        val byId = LinkedHashMap<String, Message>()
        (messages.value + incoming).forEach { byId[it.id.ifBlank { "seq-${it.seq}" }] = it }
        messages.value = byId.values.sortedBy { it.seq }
    }

    fun closeChat() {
        chatJob?.cancel()
        chatJob = null
        openChat.value = null
        messages.value = emptyList()
    }

    fun sendMessage(text: String) {
        val chat = openChat.value ?: return
        run {
            val api = api() ?: return@run
            merge(listOf(api.send(chat.id, text, UUID.randomUUID().toString())))
        }
    }

    fun loadRecipients() = run {
        recipients.value = target()?.recipients() ?: emptyList()
    }

    fun sendNote(noteText: String, to: Recipient) = run {
        val t = target() ?: return@run
        t.sendNote(to, noteText)
        info.value = "Sent to ${to.label}"
    }
}
