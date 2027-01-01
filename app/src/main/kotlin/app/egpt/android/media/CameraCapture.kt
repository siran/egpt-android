package app.egpt.android.media

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import app.egpt.android.ui.UiPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A photo taken by the phone's camera app into our cache; the app holds no CAMERA permission, so none is asked. */
object CameraCapture {
    /** Where the next photo goes; photos over 24 h old are removed on the way. */
    fun newFile(ctx: Context): File {
        val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
        val old = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        dir.listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
        return File(dir, "IMG_${System.currentTimeMillis()}.jpg")
    }

    fun uri(ctx: Context, file: File): Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)

    fun intent(ctx: Context, file: File): Intent {
        val uri = uri(ctx, file)
        return Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            .apply { clipData = ClipData.newRawUri("", uri) }
    }

    /** Whether a photo came back; cancelled or empty, the file is deleted. */
    fun taken(resultCode: Int, file: File): Boolean {
        if (resultCode == Activity.RESULT_OK && file.length() > 0L) return true
        file.delete()
        return false
    }

    /** Removes the location unless "Keep photo location" is on; throws when it cannot. */
    suspend fun stripLocation(ctx: Context, file: File) {
        if (!UiPrefs.keepPhotoLocation(ctx)) withContext(Dispatchers.IO) { PhotoOriginal.stripLocation(file) }
    }
}
