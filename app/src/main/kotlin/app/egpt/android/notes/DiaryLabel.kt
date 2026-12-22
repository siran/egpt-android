package app.egpt.android.notes

/** What a timeline line of a file is called: the message's own words, a real file name, or a friendly kind of file plus its sender. */
object DiaryLabel {
    enum class Type { PHOTO, VOICE, VIDEO, DOCUMENT }

    sealed class Pick {
        data class Text(val text: String) : Pick()
        data class Typed(val type: Type, val from: String?) : Pick()
    }

    private val AUTO = Regex("^\\d{8}-\\d{6}-")
    private val IMAGE = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp")
    private val VIDEO = setOf("mp4", "mov", "mkv", "webm", "3gp", "avi", "m4v")

    /** Names the node generates (20261221-093005-...) say nothing to the reader. */
    fun isAutoName(name: String) = AUTO.containsMatchIn(name)

    private fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

    fun isImage(i: DiaryItem) = i.kind == "media" && (i.thumbUrl != null || ext(i.title) in IMAGE)

    fun typeOf(i: DiaryItem): Type = when {
        i.kind == "voice" -> Type.VOICE
        isImage(i) -> Type.PHOTO
        ext(i.title) in VIDEO -> Type.VIDEO
        else -> Type.DOCUMENT
    }

    fun pick(i: DiaryItem): Pick {
        if (i.kind != "media" && i.kind != "voice") return Pick.Text(i.title)
        i.caption?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()?.let { return Pick.Text(it) }
        if (i.title.isNotBlank() && !isAutoName(i.title)) return Pick.Text(i.title)
        return Pick.Typed(typeOf(i), i.from?.takeIf { it.isNotBlank() })
    }
}
