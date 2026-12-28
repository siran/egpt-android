package app.egpt.android.ui

/** Where Settings is: "" is the main screen, else one page, "node:<id>" being a node's own. */
internal object SettingsRoute {
    const val MAIN = ""
    const val NODES = "nodes"
    const val NOTIFICATIONS = "notifications"
    const val CALLS = "calls"
    const val VOICES = "voices"
    const val APPEARANCE = "appearance"
    const val LANGUAGE = "language"
    const val PHOTOS = "photos"
    const val ABOUT = "about"
    private const val NODE = "node:"

    fun node(id: String) = NODE + id
    fun nodeId(route: String): String? = if (route.startsWith(NODE)) route.removePrefix(NODE) else null

    /** Where Back goes from [route]. */
    fun parent(route: String): String = if (nodeId(route) != null) NODES else MAIN

    /** The activity's detail screens that belong to one node: its status, and a page it serves. */
    fun status(nodeId: String) = "status:$nodeId"
    fun page(nodeId: String, route: String) = "page:$nodeId/$route"
    fun statusNode(detail: String): String? = if (detail.startsWith("status:")) detail.removePrefix("status:") else null
    fun pageOf(detail: String): Pair<String, String>? =
        if (detail.startsWith("page:") && '/' in detail) detail.removePrefix("page:").let { it.substringBefore('/') to it.substringAfter('/') }
        else null
}

internal enum class NodesState { NONE, CHECKING, DOWN, UP }

/** Which nodes the main screen names, from (name, up): those that do not answer, else those not yet known, else all. */
internal fun nodesSummary(nodes: List<Pair<String, Boolean?>>): Pair<NodesState, List<String>> {
    fun names(up: Boolean?) = nodes.filter { it.second == up }.map { it.first }
    return when {
        nodes.isEmpty() -> NodesState.NONE to emptyList()
        names(false).isNotEmpty() -> NodesState.DOWN to names(false)
        names(null).isNotEmpty() -> NodesState.CHECKING to names(null)
        else -> NodesState.UP to names(true)
    }
}

/** "kg", "kg and nu", "kg, nu and do". */
internal fun joinNames(names: List<String>, and: String): String =
    if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString(", ") + " $and " + names.last()

/** Chats silenced on the linked nodes; a node's silenced health alerts are not a chat. */
internal fun mutedChatCount(muted: Set<String>, nodeIds: Set<String>): Int =
    muted.count { key -> key.substringBefore('|') in nodeIds && nodeIds.none { key == app.egpt.android.notify.healthMuteKey(it) } }

internal enum class AboutState { UNKNOWN, UP_TO_DATE, UPDATE }

/** The update question is asked at most this often by itself, and its "nothing newer" is believed this long. */
internal const val UPDATE_ASK_MS = 60_000L
internal const val UPDATE_FRESH_MS = 2 * 60_000L

/** [upToDateAt]: when a node last answered that there is nothing newer, on the clock [now] is read from; null when it did not. */
internal fun aboutState(offered: Boolean, upToDateAt: Long?, now: Long): AboutState = when {
    offered -> AboutState.UPDATE
    upToDateAt != null && now - upToDateAt < UPDATE_FRESH_MS -> AboutState.UP_TO_DATE
    else -> AboutState.UNKNOWN
}

/** The Photos row: how a photo is sent and what happens to its location, "HD, location kept". */
internal fun photosSummary(quality: String, standard: String, original: String, location: String): String {
    val how = when (quality) {
        "standard" -> standard
        "original" -> original
        else -> "HD"
    }
    return "$how, $location"
}
