package app.egpt.android.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import app.egpt.android.net.NodeApi
import app.egpt.android.notes.NoteImageUrl
import java.io.File
import java.security.MessageDigest

/** Images of a note's preview: memory LRU over a disk cache in cacheDir, so images seen once show offline. Call off the main thread. */
object NoteImages {
    private const val DISK_MAX = 64L * 1024 * 1024
    private val mem = object : LruCache<String, Bitmap>(64 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    private fun dir(ctx: Context) = File(ctx.cacheDir, "note-images").apply { mkdirs() }

    private fun key(url: String) =
        MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Any size already in memory, the largest first. */
    fun cached(base: String, target: String): Bitmap? = NoteImageUrl.resolve(base, target)?.let { url ->
        mem.snapshot().filterKeys { it.substringBeforeLast('@') == url }.values.maxByOrNull { it.width }
    }

    /** The image at [target] (as written in the note) scaled down to about [maxWidth] px; null when unavailable. */
    suspend fun load(ctx: Context, api: NodeApi, target: String, maxWidth: Int): Bitmap? {
        val url = NoteImageUrl.resolve(api.baseUrl, target) ?: return null
        val mk = "$url@$maxWidth"
        mem.get(mk)?.let { return it }
        val file = File(dir(ctx), key(url))
        if (file.isFile) {
            val bmp = decode(file.readBytes(), maxWidth)
            if (bmp != null) { file.setLastModified(System.currentTimeMillis()); mem.put(mk, bmp); return bmp }
            file.delete()
        }
        return try {
            val bytes = api.fetch(url)
            val bmp = decode(bytes, maxWidth) ?: return null
            file.writeBytes(bytes)
            trim(ctx)
            mem.put(mk, bmp)
            bmp
        } catch (_: Exception) {
            null
        }
    }

    private fun decode(bytes: ByteArray, maxWidth: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0) return null
        var s = 1
        while (o.outWidth / (s * 2) >= maxWidth) s *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
    }

    private fun trim(ctx: Context) {
        val files = dir(ctx).listFiles() ?: return
        var total = files.sumOf { it.length() }
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= DISK_MAX) break
            total -= f.length()
            f.delete()
        }
    }
}
