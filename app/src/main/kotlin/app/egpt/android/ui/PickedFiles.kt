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

    /**
     * The files of the clip ([many]) in the order picked, each once; with no clip, the intent's own ([one]). Beside a clip
     * that is one of its files again, at times under another address, so it is not added.
     */
    fun <T> all(many: List<T>, one: List<T>): List<T> = many.ifEmpty { one }.distinct()
}
