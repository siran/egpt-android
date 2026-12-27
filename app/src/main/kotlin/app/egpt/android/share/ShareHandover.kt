package app.egpt.android.share

import java.io.InputStream
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.delay

/** One file of a share, as the page reads it; [key] is good for one reading. */
class HandedFile(val key: String, val name: String, val mime: String, val size: Long, val open: () -> InputStream)

/** One share offered to a page: it ends up the page's ([claim]) or the app's, never both. */
class ShareHandover(val id: String, val files: List<HandedFile>) {
    private enum class Owner { OPEN, PAGE, APP }
    private val owner = AtomicReference(Owner.OPEN)
    @Volatile private var refused = false
    @Volatile private var reads = 0
    private val streams = HashMap<String, InputStream?>()   // null: read to its end

    fun claim(): Boolean = owner.compareAndSet(Owner.OPEN, Owner.PAGE)

    fun refuse() { refused = true }

    /** The next [max] bytes of the file [key], base64; "" at its end, for an unknown key, after a failure and once the app has the share. */
    @Synchronized
    fun chunk(key: String, max: Int = CHUNK): String {
        reads++
        if (owner.get() == Owner.APP) return ""
        val file = files.firstOrNull { it.key == key } ?: return ""
        return try {
            val input = (if (key in streams) streams[key] else file.open().also { streams[key] = it }) ?: return ""
            val buf = ByteArray(max)
            var n = 0
            while (n < max) { val r = input.read(buf, n, max - n); if (r < 0) break; n += r }
            if (n == 0) { input.close(); streams[key] = null }
            Base64.getEncoder().encodeToString(buf.copyOf(n))
        } catch (e: Exception) {
            ""   // the page finds the file short and refuses
        }
    }

    /** Waits for the page. True: it is the page's. False (it refused, or read nothing for [quietMs]): the app's to send. */
    suspend fun settled(quietMs: Long = QUIET_MS, stepMs: Long = 100): Boolean {
        var seen = reads
        var quiet = 0L
        while (owner.get() == Owner.OPEN && !refused && quiet < quietMs) {
            delay(stepMs)
            if (reads != seen) { seen = reads; quiet = 0 } else quiet += stepMs
        }
        return !owner.compareAndSet(Owner.OPEN, Owner.APP) && owner.get() == Owner.PAGE
    }

    @Synchronized
    fun close() {
        streams.values.forEach { try { it?.close() } catch (_: Exception) {} }
        streams.clear()
    }

    private companion object {
        const val CHUNK = 768 * 1024
        const val QUIET_MS = 15_000L
    }
}
