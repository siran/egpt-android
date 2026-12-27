package app.egpt.android.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import app.egpt.android.ui.UiPrefs
import java.io.File

/**
 * The one place that turns a picked or shared photo Uri into its un-redacted original, when "Keep photo location" is on and
 * ACCESS_MEDIA_LOCATION is held. Every failure gives back the Uri unchanged, so a send is never lost. These calls block.
 */
object PhotoOriginal {
    private const val CACHE_DIR = "chooser"
    private const val KEEP_MS = 24L * 60 * 60 * 1000

    /** Android only redacts from 10 on; the permission is what lets the original through. */
    fun permitted(ctx: Context) =
        Build.VERSION.SDK_INT >= 29 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** The switch, counted as off when the permission was taken away later. */
    fun active(ctx: Context) = UiPrefs.keepPhotoLocation(ctx) && permitted(ctx)

    /** [uri] itself, or a Uri that opens its original; that Uri was opened once here to be sure it works. */
    fun resolve(ctx: Context, uri: Uri): Uri {
        if (Build.VERSION.SDK_INT < 29 || !active(ctx)) return uri
        return try {
            val cr = ctx.contentResolver
            val plan = PhotoLocationLogic.plan(true, true, cr.getType(uri), uri.scheme, uri.authority)
            val picked = PhotoLocationLogic.pickerId(uri.authority, uri.pathSegments)
            val candidate = when (plan) {
                PhotoLocationLogic.Plan.AS_IS -> return uri
                PhotoLocationLogic.Plan.ORIGINAL ->
                    MediaStore.setRequireOriginal(if (picked == null) uri else stored(ctx, uri, picked) ?: return uri)
                PhotoLocationLogic.Plan.VIA_MEDIA_URI -> MediaStore.getMediaUri(ctx, uri)?.let { MediaStore.setRequireOriginal(it) } ?: return uri
            }
            (cr.openInputStream(candidate) ?: return uri).close()
            candidate
        } catch (e: Exception) {
            uri
        }
    }

    /**
     * The MediaStore entry behind a photo picker Uri, only when READ_MEDIA_IMAGES (or VIDEO) is granted in full and it is
     * the same photo; else null. A picker Uri itself has no original to ask for.
     */
    private fun stored(ctx: Context, picked: Uri, id: Long): Uri? {
        val video = PhotoLocationLogic.isVideo(ctx.contentResolver.getType(picked))
        val read = when {
            Build.VERSION.SDK_INT < 33 -> Manifest.permission.READ_EXTERNAL_STORAGE
            video -> Manifest.permission.READ_MEDIA_VIDEO
            else -> Manifest.permission.READ_MEDIA_IMAGES
        }
        if (ContextCompat.checkSelfPermission(ctx, read) != PackageManager.PERMISSION_GRANTED) return null
        val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val entry = ContentUris.withAppendedId(base, id)
        val a = facts(ctx, picked) ?: return null
        val b = facts(ctx, entry) ?: return null
        return if (PhotoLocationLogic.samePhoto(a, b)) entry else null
    }

    private fun facts(ctx: Context, uri: Uri): PhotoLocationLogic.Facts? =
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            fun column(name: String) = c.getColumnIndex(name).takeIf { it >= 0 && !c.isNull(it) }
            PhotoLocationLogic.Facts(
                column(OpenableColumns.DISPLAY_NAME)?.let { c.getString(it) },
                column(OpenableColumns.SIZE)?.let { c.getLong(it) } ?: 0L,
                column(MediaStore.MediaColumns.DATE_TAKEN)?.let { c.getLong(it) } ?: 0L
            )
        }

    /**
     * For the Chats page, which opens what it is given itself: a copy of the original in our cache, served by our FileProvider.
     * Not an image, switch off, or any failure: [uri] unchanged. Old copies are removed on the way.
     */
    fun forChooser(ctx: Context, uri: Uri): Uri {
        if (!active(ctx)) return uri
        val dir = File(ctx.cacheDir, CACHE_DIR)
        var copy: File? = null
        return try {
            val cr = ctx.contentResolver
            if (!PhotoLocationLogic.copyForChooser(cr.getType(uri))) return uri
            purge(dir)
            val original = resolve(ctx, uri)
            if (original == uri) return uri
            var name: String? = null
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) name = c.getString(0)
            }
            val folder = File(dir, System.currentTimeMillis().toString() + "-" + (0 until 1000).random())
            copy = File(folder, PhotoLocationLogic.safeName(name))
            folder.mkdirs()
            (cr.openInputStream(original) ?: return uri).use { input -> copy!!.outputStream().use { input.copyTo(it) } }
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", copy!!)
        } catch (e: Exception) {
            copy?.let { it.delete(); it.parentFile?.delete() }
            uri
        }
    }

    /** Takes the GPS out of a JPEG of ours (the camera's, which Android does not redact). Blocks; throws when it cannot. */
    fun stripLocation(file: File) {
        val exif = ExifInterface(file.absolutePath)
        listOf(
            ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_PROCESSING_METHOD
        ).forEach { exif.setAttribute(it, null) }
        exif.saveAttributes()
    }

    private fun purge(dir: File) {
        val limit = System.currentTimeMillis() - KEEP_MS
        dir.listFiles()?.forEach { if (it.lastModified() < limit) it.deleteRecursively() }
    }
}
