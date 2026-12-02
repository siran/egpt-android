package app.egpt.android.target

import app.egpt.android.net.NodeApi
import java.util.UUID

/** A being, optionally inside one of its groups (`conversation`); null means its own app chat. */
data class Recipient(val id: String, val label: String, val conversation: String? = null)

/** Somewhere a note can be sent. v0.1 has one implementation: an eGPT node. */
interface Target {
    val label: String
    suspend fun recipients(): List<Recipient>
    suspend fun sendNote(to: Recipient, text: String)
}

class EgptNodeTarget(private val api: NodeApi, nodeName: String) : Target {
    override val label = nodeName.ifBlank { "eGPT node" }

    override suspend fun recipients(): List<Recipient> =
        api.status().beings.map { Recipient(it.handle, "${it.emoji} ${it.name.ifBlank { it.handle }}".trim()) }

    override suspend fun sendNote(to: Recipient, text: String) {
        val chat = api.openChat(to.id, to.conversation)
        api.send(chat.id, text, UUID.randomUUID().toString(), note = true)
    }
}
