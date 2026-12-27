package app.egpt.android.media

/** Pure decisions for keeping a photo's location (EXIF GPS), which Android removes unless the app asks for the original. */
object PhotoLocationLogic {
    const val MEDIA_AUTHORITY = "media"
    const val MEDIA_DOCUMENTS = "com.android.providers.media.documents"
    private const val LOCAL_PICKER = "com.android.providers.media.photopicker"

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

    /**
     * The MediaStore id in a photo picker Uri of a photo on this phone
     * (content://media/picker/<user>/com.android.providers.media.photopicker/media/<id>); null for any other, a cloud one too.
     */
    fun pickerId(authority: String?, segments: List<String>): Long? {
        if (authority != MEDIA_AUTHORITY || segments.size != 5) return null
        if (!segments[0].startsWith("picker") || segments[2] != LOCAL_PICKER || segments[3] != "media") return null
        return segments[4].toLongOrNull()?.takeIf { it >= 0 }
    }

    /** What a photo says of itself; 0 or null: not told. */
    data class Facts(val name: String?, val size: Long, val taken: Long)

    /** The same size, and the same name or date taken. */
    fun samePhoto(picked: Facts, stored: Facts): Boolean =
        picked.size > 0 && picked.size == stored.size &&
            ((!picked.name.isNullOrEmpty() && picked.name == stored.name) || (picked.taken > 0 && picked.taken == stored.taken))

    /** The Chats page reads a copy of images only; a video would be copied whole for nothing. */
    fun copyForChooser(mime: String?) = isImage(mime)

    /** The size to announce: when the original is read, what was counted from that same stream; else the provider's column. */
    fun announcedSize(usingOriginal: Boolean, counted: Long, column: Long): Long = if (usingOriginal) counted else column

    /** A name safe for a file in the cache. */
    fun safeName(name: String?): String =
        (name ?: "").substringAfterLast('/').replace(Regex("[^A-Za-z0-9._ -]"), "_").trim('.', ' ').take(80).ifBlank { "photo" }
}
