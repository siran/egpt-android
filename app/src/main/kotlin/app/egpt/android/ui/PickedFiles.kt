package app.egpt.android.ui

/** What a file input asks for, and what a picker gave back. */
object PickedFiles {
    enum class Pick { GALLERY, CAMERA, FILE }

    /** capture: the camera, for images; images and videos, no other type: the photo picker; else the files. */
    fun pick(accept: List<String>, capture: Boolean): Pick = when {
        capture && accept.isNotEmpty() && accept.all { it.startsWith("image/") } -> Pick.CAMERA
        accept.toSet() == setOf("image/*", "video/*") -> Pick.GALLERY
        else -> Pick.FILE
    }

    /** The files of the clip ([many]) in the order picked, then the intent's own ([one]) when it is not among them; each once. */
    fun <T> all(many: List<T>, one: List<T>): List<T> = (many + one).distinct()
}
