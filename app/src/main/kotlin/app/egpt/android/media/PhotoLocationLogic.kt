package app.egpt.android.media

/** Pure decisions for keeping a photo's location (EXIF GPS), which Android removes unless the app asks for the original. */
object PhotoLocationLogic {
    const val MEDIA_AUTHORITY = "media"
    const val MEDIA_DOCUMENTS = "com.android.providers.media.documents"

    enum class Plan {
        /** Use the Uri as it came. */
        AS_IS,
        /** A MediaStore Uri (also the photo picker's GET_CONTENT ones): ask for its original. */
        ORIGINAL,
        /** A media document Uri: convert it to its MediaStore Uri, then ask for the original. */
        VIA_MEDIA_URI
    }

    fun isImage(mime: String?) = mime?.startsWith("image/") == true

    fun isVideo(mime: String?) = mime?.startsWith("video/") == true

    /** Only while the switch is on and the permission held; only images and video; only Uris the media provider can serve. */
    fun plan(on: Boolean, permitted: Boolean, mime: String?, scheme: String?, authority: String?): Plan {
        if (!on || !permitted || !(isImage(mime) || isVideo(mime))) return Plan.AS_IS
        if (scheme != "content") return Plan.AS_IS
        return when (authority) {
            MEDIA_AUTHORITY -> Plan.ORIGINAL
            MEDIA_DOCUMENTS -> Plan.VIA_MEDIA_URI
            else -> Plan.AS_IS
        }
    }

    /** The Chats page reads a copy of images only; a video would be copied whole for nothing. */
    fun copyForChooser(mime: String?) = isImage(mime)

    /** The size to announce: when the original is read, what was counted from that same stream; else the provider's column. */
    fun announcedSize(usingOriginal: Boolean, counted: Long, column: Long): Long = if (usingOriginal) counted else column

    /** A name safe for a file in the cache. */
    fun safeName(name: String?): String =
        (name ?: "").substringAfterLast('/').replace(Regex("[^A-Za-z0-9._ -]"), "_").trim('.', ' ').take(80).ifBlank { "photo" }
}
