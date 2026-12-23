package app.egpt.android.phone

/** The settings pages `open` may show, and the check on its arguments. The intents themselves are chosen in [PhoneOpen]. */
object PhonePages {
    val PLAIN = listOf(
        "wifi", "bluetooth", "location", "mobile_data", "network", "airplane", "battery", "battery_saver", "battery_optimization",
        "storage", "sound", "display", "date", "security", "accessibility", "notification_access", "dnd_access", "write_settings",
        "usage_access", "developer", "about"
    )

    /** These take a `package` (default: this app). */
    val WITH_PACKAGE = listOf("app_permissions", "notifications")

    val IDS: List<String> = PLAIN + WITH_PACKAGE

    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

    fun isPackage(s: String) = s.length <= 150 && PACKAGE.matches(s)

    sealed class Open {
        data class Page(val id: String, val pkg: String?) : Open()
        /** [what]: a package name or an app's label, as the user sees it. */
        data class App(val what: String) : Open()
        data class Err(val message: String) : Open()
    }

    fun parse(args: Map<String, Any?>): Open {
        val page = (args["page"] as? String)?.trim().orEmpty()
        val app = (args["app"] as? String)?.trim().orEmpty()
        if (page.isNotEmpty() && app.isNotEmpty()) return Open.Err("give page or app, not both")
        if (app.isNotEmpty()) return if (app.length > 100) Open.Err("app: at most 100 characters") else Open.App(app)
        if (page.isEmpty()) return Open.Err("page or app: required; pages are ${IDS.joinToString(", ")}")
        if (page !in IDS) return Open.Err("unknown page \"${page.take(40)}\"; pages are ${IDS.joinToString(", ")}")
        val pkg = (args["package"] as? String)?.trim().orEmpty()
        if (pkg.isNotEmpty()) {
            if (page !in WITH_PACKAGE) return Open.Err("package applies only to ${WITH_PACKAGE.joinToString(", ")}")
            if (!isPackage(pkg)) return Open.Err("package: not a package name")
        }
        return Open.Page(page, pkg.ifEmpty { null })
    }
}
