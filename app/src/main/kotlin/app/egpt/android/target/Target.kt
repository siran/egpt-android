package app.egpt.android.target

import app.egpt.android.net.NodeApi
import java.util.UUID

/** A being, optionally inside one of its groups (`conversation`), on a node (`nodeId`). */
data class Recipient(
    val id: String,
    val label: String,
    val conversation: String? = null,
    val nodeId: String? = null,
    val kind: String = "being"
)

/** Somewhere a note can be sent. One implementation so far: an eGPT node. */
interface Target {
    val label: String
    suspend fun recipients(): List<Recipient>
    suspend fun sendNote(to: Recipient, text: String)
}

class EgptNodeTarget(private val api: NodeApi, nodeName: String, private val nodeId: String) : Target {
    override val label = nodeName.ifBlank { "eGPT node" }

    /** Contacts (beings and people) when the node has them, otherwise the beings from /app/status. */
    override suspend fun recipients(): List<Recipient> {
        val contacts = try {
            api.contacts()
        } catch (e: app.egpt.android.net.ApiException) {
            if (e.code == 404 || e.code == 403) null else throw e
        }
        if (contacts != null) {
            return contacts.map {
                val avatar = it.emoji.ifBlank { if (it.kind == "person") "\uD83D\uDC64" else "" }
                Recipient(it.id, "$avatar ${it.name.ifBlank { it.id }}".trim(), null, nodeId, it.kind.ifBlank { "being" })
            }
        }
        return api.status().beings.map { Recipient(it.handle, "${it.emoji} ${it.name.ifBlank { it.handle }}".trim(), null, nodeId) }
    }

    override suspend fun sendNote(to: Recipient, text: String) {
        val chat = if (to.kind == "person") api.openPerson(to.id) else api.openChat(to.id, to.conversation)
        api.send(chat.id, text, UUID.randomUUID().toString(), note = true)
    }
}
