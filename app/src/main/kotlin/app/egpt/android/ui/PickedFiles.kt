package app.egpt.android.ui

/** What a file picker gave back. */
object PickedFiles {
    /** The files of the clip ([many]) in the order picked, then the intent's own ([one]) when it is not among them; each once. */
    fun <T> all(many: List<T>, one: List<T>): List<T> = (many + one).distinct()
}
