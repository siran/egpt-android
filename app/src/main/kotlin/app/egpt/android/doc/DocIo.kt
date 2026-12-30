package app.egpt.android.doc

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

/** The bytes behind one document. */
interface DocFile {
    fun read(): ByteArray?
    /** Opens for writing from empty. */
    fun output(): OutputStream
    fun delete()
}

class ReadResult(val bytes: ByteArray, val cut: Boolean)

class UriFile(private val resolver: ContentResolver, private val uri: Uri) : DocFile {
    override fun read(): ByteArray = DocIo.read(resolver, uri, DocIo.BACKUP_BYTES).also { if (it.cut) throw IOException("too large") }.bytes

    override fun output(): OutputStream {
        // "w" alone does not truncate with every provider.
        val first = try { resolver.openOutputStream(uri, "wt") } catch (e: SecurityException) { throw e } catch (_: Exception) { null }
        return first ?: resolver.openOutputStream(uri, "rwt") ?: throw IOException("no stream")
    }

    override fun delete() {
        DocumentsContract.deleteDocument(resolver, uri)
    }
}

enum class Written {
    Ok,
    /** Nothing changed, or the old content was put back. */
    Failed,
    /** As [Failed], and the file may not be written at all. */
    Denied,
    /** The old content could not be put back. */
    Damaged
}

object DocIo {
    const val BACKUP_BYTES = 16 * 1024 * 1024

    fun read(resolver: ContentResolver, uri: Uri, max: Int): ReadResult {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(65536)
        (resolver.openInputStream(uri) ?: throw IOException("no stream")).use { s ->
            while (out.size() <= max) {
                val n = s.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
        }
        val all = out.toByteArray()
        return if (all.size > max) ReadResult(all.copyOf(max), true) else ReadResult(all, false)
    }

    private fun put(file: DocFile, bytes: ByteArray) {
        file.output().use { it.write(bytes); it.flush() }
    }

    /**
     * Replaces the content of [file]. The old content is held until the new one has been read back, and is written again if
     * anything fails. [fresh]: a document just made by the picker, removed again when the write fails.
     */
    fun write(file: DocFile, bytes: ByteArray, fresh: Boolean = false): Written {
        val before = try {
            file.read() ?: return Written.Failed
        } catch (e: Exception) {
            if (!fresh) return if (e is SecurityException) Written.Denied else Written.Failed
            ByteArray(0)
        }
        val error = try {
            put(file, bytes)
            if (file.read()?.contentEquals(bytes) == true) return Written.Ok
            IOException("not what was written")
        } catch (e: Exception) {
            e
        }
        val failed = if (error is SecurityException) Written.Denied else Written.Failed
        if (fresh && before.isEmpty()) {
            try { file.delete(); return failed } catch (_: Exception) {}
        }
        val same = { try { file.read()?.contentEquals(before) == true } catch (_: Exception) { false } }
        if (same()) return failed
        try { put(file, before) } catch (_: Exception) {}
        return if (same()) failed else Written.Damaged
    }

    fun name(resolver: ContentResolver, uri: Uri): String? {
        val shown = try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
        return shown?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    fun allowed(c: Context, uri: Uri): Boolean =
        DocLogic.allowed(uri.scheme, uri.authority, uri.pathSegments, "${c.packageName}.files")

    /** Whether writing back is worth offering; the write itself has the last word. */
    fun writable(c: Context, uri: Uri, intentFlags: Int): Boolean {
        if (uri.authority?.substringAfterLast('@') == "${c.packageName}.files") return false
        val granted = intentFlags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0 ||
            c.checkCallingOrSelfUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
        if (!granted) return false
        return try {
            if (!DocumentsContract.isDocumentUri(c, uri)) true
            else c.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use {
                !it.moveToFirst() || it.isNull(0) || it.getInt(0) and DocumentsContract.Document.FLAG_SUPPORTS_WRITE != 0
            } ?: true
        } catch (_: Exception) {
            true
        }
    }
}

/** Unsaved text across a process death: in the Bundle when small, else in a private file the Bundle names. */
class Drafts(private val dir: File) {
    fun put(out: Bundle, text: String) {
        if (text.length > DocLogic.BUNDLE_CHARS) {
            try {
                dir.mkdirs()
                val id = UUID.randomUUID().toString()
                File(dir, id).writeText(text)
                out.putString(FILE, id)
                return
            } catch (_: IOException) {}
        }
        out.putString(TEXT, text)
    }

    fun get(state: Bundle): String? = state.getString(TEXT)
        ?: state.getString(FILE)?.let { id -> try { File(dir, id).readText() } catch (_: IOException) { null } }

    fun delete(state: Bundle) {
        state.getString(FILE)?.let { File(dir, it).delete() }
    }

    /** Files left by documents swept from Recents. */
    fun sweep(now: Long) {
        dir.listFiles()?.forEach { if (now - it.lastModified() > KEEP_MS) it.delete() }
    }

    private companion object {
        const val TEXT = "text"
        const val FILE = "file"
        const val KEEP_MS = 30L * 24 * 60 * 60 * 1000
    }
}
