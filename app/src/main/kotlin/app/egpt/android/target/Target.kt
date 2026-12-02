package app.egpt.android.target

import app.egpt.android.net.NodeApi
import java.util.UUID

/** A being, optionally inside one of its groups (`conversation`), on a node (`nodeId`). */
data class Recipient(
    val id: String,
    val label: String,
    val conversation: String? = null,
    val nodeId: String? = null
)

/** Somewhere a note can be sent. One implementation so far: an eGPT node. */
interface Target {
    val label: String
    suspend fun recipients(): List<Recipient>
    suspend fun sendNote(to: Recipient, text: String)
}

class EgptNodeTarget(private val api: NodeApi, nodeName: String, private val nodeId: String) : Target {
    override val label = nodeName.ifBlank { "eGPT node" }

    override suspend fun recipients(): List<Recipient> =
        api.status().beings.map { Recipient(it.handle, "${it.emoji} ${it.name.ifBlank { it.handle }}".trim(), null, nodeId) }

    override suspend fun sendNote(to: Recipient, text: String) {
        val chat = api.openChat(to.id, to.conversation)
        api.send(chat.id, text, UUID.randomUUID().toString(), note = true)
    }
}
