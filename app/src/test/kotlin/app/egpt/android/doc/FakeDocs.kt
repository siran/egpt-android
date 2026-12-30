package app.egpt.android.doc

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment

/** A made-up provider over temporary files; a name starting with "locked" may only be read. */
class FakeDocs : ContentProvider() {
    private val dir: File get() = File(RuntimeEnvironment.getApplication().cacheDir, "fake-docs").apply { mkdirs() }

    fun file(name: String) = File(dir, name)

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val name = uri.lastPathSegment!!
        if ('w' in mode && name.startsWith("locked")) throw SecurityException("read only")
        return ParcelFileDescriptor.open(file(name), ParcelFileDescriptor.parseMode(mode))
    }

    override fun getType(uri: Uri): String = "text/plain"

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor =
        MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(uri.lastPathSegment)) }

    override fun onCreate() = true
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        fun start(): FakeDocs = Robolectric.buildContentProvider(FakeDocs::class.java).create("docs.example").get()
        fun uri(name: String): Uri = Uri.parse("content://docs.example/$name")
    }
}
