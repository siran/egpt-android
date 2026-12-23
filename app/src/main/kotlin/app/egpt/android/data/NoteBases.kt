package app.egpt.android.data

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * The text of a note as last agreed with a node, kept as the base of a three-way merge. One file per distinct text, named by its
 * SHA-1, so the nodes that agree share one file and a note that did not change costs nothing. A file that is missing or whose content
 * no longer matches its name reads as "no base": the merge then keeps both texts instead of joining them.
 */
object NoteBases {
    private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "notebase")

    private fun keyOf(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun valid(key: String) = key.length == 40 && key.all { it in '0'..'9' || it in 'a'..'f' }

    /** Stores [text] and returns its key, or "" when it could not be written. */
    fun put(ctx: Context, text: String): String = try {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val key = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }
        val d = dir(ctx)
        d.mkdirs()
        val f = File(d, key)
        if (f.isFile && f.length() == bytes.size.toLong()) key
        else {
            val tmp = File(d, "$key.tmp")
            tmp.writeBytes(bytes)
            if (f.exists()) f.delete()
            if (tmp.renameTo(f)) key else { tmp.delete(); "" }
        }
    } catch (_: Exception) {
        ""
    }

    /** The text stored under [key], or null when there is none or it is damaged. */
    fun get(ctx: Context, key: String): String? {
        if (!valid(key)) return null
        return try {
            val f = File(dir(ctx), key)
            if (!f.isFile) return null
            val t = f.readText(Charsets.UTF_8)
            if (keyOf(t) == key) t else null
        } catch (_: Exception) {
            null
        }
    }

    /** Removes every stored text not in [keep]. */
    fun gc(ctx: Context, keep: Set<String>) {
        try {
            dir(ctx).listFiles()?.forEach { if (it.name !in keep) it.delete() }
        } catch (_: Exception) {
        }
    }
}
