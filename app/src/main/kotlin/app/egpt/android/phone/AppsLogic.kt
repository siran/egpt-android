package app.egpt.android.phone

/** Pure part of `apps`: arguments, ordering, the permission filter and the cut that keeps an answer under the result limit. */
object AppsLogic {
    /** Usage-access-dependent fields are null when that access is missing. */
    data class App(
        val pkg: String,
        val label: String,
        val sizeBytes: Long?,
        /** True when [sizeBytes] is the app's package file only (no usage access to measure its data). */
        val sizeIsApkOnly: Boolean,
        /** Epoch ms of last use, 0 = never seen, null = unknown (no usage access). */
        val lastUsed: Long?,
        val screenMs7d: Long?,
        val permissions: Set<String>,
        val roles: Set<String>
    )

    val PERMISSIONS = listOf("location", "background_location", "camera", "microphone", "contacts", "sms")
    val ROLES = listOf("accessibility", "notification_listener", "device_admin")
    val FILTERS: List<String> = PERMISSIONS + ROLES
    val SORTS = listOf("size", "unused", "used")

    const val N_DEFAULT = 20
    const val N_MAX = 100

    /** The node takes a result body of 64 KiB; the answer stays well under it. */
    const val ANSWER_MAX_BYTES = 40_000

    data class Query(val sort: String, val n: Int, val filter: String?)

    fun parse(args: Map<String, Any?>): Pair<Query?, String?> {
        val sort = (args["sort"] as? String)?.trim()?.lowercase() ?: "size"
        if (sort !in SORTS) return null to "sort: one of ${SORTS.joinToString("|")}"
        val nRaw = args["n"]
        val n = when (nRaw) { null -> N_DEFAULT; is Int -> nRaw; is Long -> nRaw.toInt(); is Double -> if (nRaw == Math.rint(nRaw)) nRaw.toInt() else -1; else -> -1 }
        if (n < 1 || n > N_MAX) return null to "n: a whole number from 1 to $N_MAX (default $N_DEFAULT)"
        val perm = args["permission"]
        if (perm != null && (perm !is String || perm.trim().lowercase() !in FILTERS)) return null to "permission: one of ${FILTERS.joinToString("|")}"
        return Query(sort, n, (perm as? String)?.trim()?.lowercase()) to null
    }

    fun order(pool: List<App>, sort: String): List<App> = when (sort) {
        "size" -> pool.sortedWith(compareByDescending<App> { it.sizeBytes ?: -1L }.thenBy { it.label.lowercase() })
        // Never used (0) first, then the longest unused; apps whose use is unknown come last.
        "unused" -> pool.sortedWith(compareBy<App> { it.lastUsed ?: Long.MAX_VALUE }.thenBy { it.label.lowercase() })
        else -> pool.sortedWith(compareByDescending<App> { it.screenMs7d ?: -1L }.thenBy { it.label.lowercase() })
    }

    fun select(apps: List<App>, q: Query, ownPackage: String): List<App> =
        order(apps.filter { it.pkg != ownPackage && (q.filter == null || q.filter in it.permissions || q.filter in it.roles) }, q.sort).take(q.n)

    fun json(a: App, now: Long): Map<String, Any?> = buildMap<String, Any?> {
        put("package", a.pkg)
        put("label", a.label)
        a.sizeBytes?.let { put("size_mb", (it + 524_288) / 1_048_576); if (a.sizeIsApkOnly) put("size_kind", "apk_only") }
        a.lastUsed?.let { put("last_used_days", if (it <= 0) null else ((now - it) / 86_400_000L).coerceAtLeast(0)) }
        a.screenMs7d?.let { put("screen_min_7d", it / 60_000) }
        if (a.permissions.isNotEmpty()) put("permissions", a.permissions.sorted())
        if (a.roles.isNotEmpty()) put("roles", a.roles.sorted())
    }

    /**
     * The answer body: [apps] in order, as many as fit [limit] bytes with [head] (the rest of the answer), and `truncated` when some were cut.
     * [head] is what is sent besides the list (missing access, counts); it is never cut.
     */
    fun answer(head: Map<String, Any?>, apps: List<App>, now: Long, limit: Int = ANSWER_MAX_BYTES): Map<String, Any?> {
        val rows = apps.map { json(it, now) }
        var keep = rows.size
        fun build(k: Int): Map<String, Any?> = head + mapOf("apps" to rows.take(k), "shown" to k, "truncated" to (k < rows.size))
        while (keep > 0 && JsonText.bytes(build(keep)) > limit) keep--
        return build(keep)
    }
}
