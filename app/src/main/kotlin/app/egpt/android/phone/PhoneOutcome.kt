package app.egpt.android.phone

/**
 * What one capability came to. [log] is the PhoneLog line (default "answered"); [notice] raises the quiet "changed" notification;
 * [after] runs once the answer is on its way (for what may cut the link the answer travels on).
 */
class Outcome(
    val ok: Boolean,
    val data: Map<String, Any?>? = null,
    val error: String? = null,
    val log: String? = null,
    val notice: String? = null,
    val after: (suspend () -> Unit)? = null,
    /** The answer carries data (a report of what was seen) but the log line is an error. */
    val logFailed: Boolean = false
) {
    companion object {
        fun ok(data: Map<String, Any?>?, log: String? = null, notice: String? = null, after: (suspend () -> Unit)? = null, logFailed: Boolean = false) = Outcome(true, data, null, log, notice, after, logFailed)
        fun err(error: String, log: String? = null, notice: String? = null) = Outcome(false, null, error, log, notice)
    }
}
