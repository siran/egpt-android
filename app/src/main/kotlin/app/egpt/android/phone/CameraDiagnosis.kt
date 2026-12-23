package app.egpt.android.phone

/** Pure part of the camera-location check: what was found, and the plain-words conclusion drawn from it. No coordinates ever. */
object CameraDiagnosis {
    enum class Gps { YES, NO, UNKNOWN }

    enum class Access { FULL, PARTIAL, NONE }

    data class CameraApp(val pkg: String, val label: String, val fine: Boolean, val coarse: Boolean)

    /** [taken] is epoch ms (0 when unknown); [make] and [model] come from the EXIF; [gps] from the un-redacted original. */
    data class Photo(val taken: Long, val make: String, val model: String, val gps: Gps)

    data class Report(
        val locationOn: Boolean,
        /** The default camera, or every candidate when none is chosen ([defaultKnown] false). Empty: none found. */
        val cameras: List<CameraApp>,
        val defaultKnown: Boolean,
        val mediaLocation: Boolean,
        val imageAccess: Access,
        /** Newest first, at most [MAX_PHOTOS]. */
        val photos: List<Photo>
    )

    const val MAX_PHOTOS = 5

    /** No GPS counts as NO only when the EXIF itself was read; a format the parser cannot read is UNKNOWN. */
    fun gpsOf(coordinates: Boolean, exifSeen: Boolean): Gps = when {
        coordinates -> Gps.YES
        exifSeen -> Gps.NO
        else -> Gps.UNKNOWN
    }

    enum class Verdict(val code: String) {
        LOCATION_OFF("location_off"),
        NO_CAMERA_APP("no_camera_app"),
        CAMERA_NO_PERMISSION("camera_no_permission"),
        NO_PHOTO_ACCESS("no_photo_access"),
        NO_PHOTOS("no_photos"),
        ORIGINALS_UNREADABLE("originals_unreadable"),
        LAST_PHOTO_NO_GPS("last_photo_no_gps"),
        PHOTOS_HAVE_GPS("photos_have_gps")
    }

    /** The first cause that explains missing location, from the phone's setting outward to the photo itself. */
    fun verdict(r: Report): Verdict {
        if (!r.locationOn) return Verdict.LOCATION_OFF
        if (r.cameras.isEmpty()) return Verdict.NO_CAMERA_APP
        if (r.cameras.all { !it.fine && !it.coarse }) return Verdict.CAMERA_NO_PERMISSION
        if (r.imageAccess == Access.NONE) return Verdict.NO_PHOTO_ACCESS
        val newest = r.photos.firstOrNull() ?: return Verdict.NO_PHOTOS
        return when (newest.gps) {
            Gps.UNKNOWN -> Verdict.ORIGINALS_UNREADABLE
            Gps.NO -> Verdict.LAST_PHOTO_NO_GPS
            Gps.YES -> Verdict.PHOTOS_HAVE_GPS
        }
    }

    /** One English sentence for the being asking; the Phone screen has its own localized wording per verdict. */
    fun summary(v: Verdict): String = when (v) {
        Verdict.LOCATION_OFF -> "Device location is switched off, so the camera cannot tag photos."
        Verdict.NO_CAMERA_APP -> "No camera app was found for still photos."
        Verdict.CAMERA_NO_PERMISSION -> "The camera app has no location permission, so it cannot tag photos."
        Verdict.NO_PHOTO_ACCESS -> "The eGPT app has no access to photos, so the recent photos could not be checked."
        Verdict.NO_PHOTOS -> "No recent photos were found in DCIM/Camera."
        Verdict.ORIGINALS_UNREADABLE -> "The original of the newest photo could not be read (no photo-location access, or a format eGPT cannot parse), so whether it has GPS is unknown."
        Verdict.LAST_PHOTO_NO_GPS -> "Location is on and the camera may use it, yet the newest photo has no GPS: likely the camera's own location-tag setting is off."
        Verdict.PHOTOS_HAVE_GPS -> "The newest photo has GPS: the camera is fine, so the location is lost on sharing (the receiving app gets a redacted copy)."
    }

    /** What the checks cannot see; always sent so nobody reads a missing item as an answer. */
    val NOT_READABLE: List<String> = listOf(
        "The camera app's own location-tag switch (for example Samsung Camera 'Location tags') is not readable by other apps.",
        "The camera's location permission mode (only while in use, always, ask every time, one-time grant) is not told apart; only granted or not.",
        "A location app-op the user turned off is not detected."
    )
}
