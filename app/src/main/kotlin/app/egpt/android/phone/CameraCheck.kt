package app.egpt.android.phone

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.media.ExifInterface
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import app.egpt.android.phone.CameraDiagnosis.Access
import app.egpt.android.phone.CameraDiagnosis.CameraApp
import app.egpt.android.phone.CameraDiagnosis.Gps
import app.egpt.android.phone.CameraDiagnosis.Photo
import app.egpt.android.phone.CameraDiagnosis.Report
import org.json.JSONArray
import org.json.JSONObject

/** Why photos carry no location: collects the facts for [CameraDiagnosis]. Booleans, names and times only; blocking. */
object CameraCheck {
    /** The runtime permissions the check can use, in the order the switch asks for them. */
    fun permissions(): Array<String> = listOfNotNull(
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE,
        if (Build.VERSION.SDK_INT >= 29) Manifest.permission.ACCESS_MEDIA_LOCATION else null
    ).toTypedArray()

    private fun granted(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    fun imageAccess(ctx: Context): Access = when {
        Build.VERSION.SDK_INT >= 33 && granted(ctx, Manifest.permission.READ_MEDIA_IMAGES) -> Access.FULL
        Build.VERSION.SDK_INT < 33 && granted(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) -> Access.FULL
        Build.VERSION.SDK_INT >= 34 && granted(ctx, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED") -> Access.PARTIAL
        else -> Access.NONE
    }

    fun run(ctx: Context): Report {
        val lm = ctx.getSystemService(android.location.LocationManager::class.java)
        val access = imageAccess(ctx)
        val mediaLocation = Build.VERSION.SDK_INT < 29 || granted(ctx, Manifest.permission.ACCESS_MEDIA_LOCATION)
        val (cameras, defaultKnown) = cameras(ctx)
        return Report(
            locationOn = lm != null && LocationManagerCompat.isLocationEnabled(lm),
            cameras = cameras,
            defaultKnown = defaultKnown,
            mediaLocation = mediaLocation,
            imageAccess = access,
            photos = if (access == Access.NONE) emptyList() else photos(ctx)
        )
    }

    /** The default still-image camera; when none is chosen ("ask every time"), every candidate. */
    private fun cameras(ctx: Context): Pair<List<CameraApp>, Boolean> {
        val pm = ctx.packageManager
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        fun app(r: ResolveInfo): CameraApp {
            val pkg = r.activityInfo.packageName
            fun has(p: String) = pm.checkPermission(p, pkg) == PackageManager.PERMISSION_GRANTED
            return CameraApp(pkg, r.loadLabel(pm).toString(), has(Manifest.permission.ACCESS_FINE_LOCATION), has(Manifest.permission.ACCESS_COARSE_LOCATION))
        }
        return try {
            val def = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            if (def != null && def.activityInfo.packageName != "android") listOf(app(def)) to true
            else pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).map(::app).distinctBy { it.pkg } to false
        } catch (e: Exception) {
            emptyList<CameraApp>() to false
        }
    }

    /** Newest photos of DCIM/Camera. The GPS answer comes from the original; any failure to read it is UNKNOWN, never NO. */
    private fun photos(ctx: Context): List<Photo> {
        val cr = ctx.contentResolver
        val out = ArrayList<Photo>()
        try {
            val sel = if (Build.VERSION.SDK_INT >= 29) "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" else "${MediaStore.MediaColumns.DATA} LIKE ?"
            val arg = if (Build.VERSION.SDK_INT >= 29) "DCIM/Camera/%" else "%/DCIM/Camera/%"
            val cols = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DATE_ADDED)
            cr.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cols, sel, arrayOf(arg), "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { c ->
                while (c.moveToNext() && out.size < CameraDiagnosis.MAX_PHOTOS) {
                    val id = c.getLong(0)
                    val taken = if (!c.isNull(1) && c.getLong(1) > 0) c.getLong(1) else c.getLong(2) * 1000
                    out.add(inspect(ctx, MediaStore.Images.Media.EXTERNAL_CONTENT_URI.buildUpon().appendPath(id.toString()).build(), taken))
                }
            }
        } catch (e: Exception) {
            // Unreadable listing: whatever was gathered stays.
        }
        return out
    }

    @SuppressLint("NewApi")
    private fun inspect(ctx: Context, uri: android.net.Uri, taken: Long): Photo = try {
        val original = if (Build.VERSION.SDK_INT >= 29) MediaStore.setRequireOriginal(uri) else uri
        ctx.contentResolver.openInputStream(original)?.use { s ->
            val exif = ExifInterface(s)
            val make = exif.getAttribute(ExifInterface.TAG_MAKE).orEmpty()
            val model = exif.getAttribute(ExifInterface.TAG_MODEL).orEmpty()
            val coordinates = exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE) != null && exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE) != null
            Photo(taken, make, model, CameraDiagnosis.gpsOf(coordinates, exifSeen = make.isNotBlank() || model.isNotBlank()))
        } ?: Photo(taken, "", "", Gps.UNKNOWN)
    } catch (e: Exception) {
        Photo(taken, "", "", Gps.UNKNOWN)
    }

    /** The answer for a being: facts and the verdict, no coordinates, file names or pixels. */
    fun json(r: Report): JSONObject {
        val v = CameraDiagnosis.verdict(r)
        return JSONObject()
            .put("verdict", v.code).put("summary", CameraDiagnosis.summary(v))
            .put("device_location_on", r.locationOn)
            .put("default_camera_known", r.defaultKnown)
            .put("camera_apps", JSONArray(r.cameras.map {
                JSONObject().put("package", it.pkg).put("label", it.label).put("fine_location", it.fine).put("coarse_location", it.coarse)
            }))
            .put("egpt_access_media_location", r.mediaLocation)
            .put("egpt_image_access", r.imageAccess.name.lowercase())
            .put("recent_photos", JSONArray(r.photos.map {
                JSONObject().put("taken_ms", it.taken).put("make", it.make).put("model", it.model).put("gps", it.gps.name.lowercase())
            }))
            .put("not_readable", JSONArray(CameraDiagnosis.NOT_READABLE))
    }
}
