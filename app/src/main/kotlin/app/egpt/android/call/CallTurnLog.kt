package app.egpt.android.call

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The turn lines of the last call (stages in seconds and the way used; never what was said), kept for the Settings. */
object CallTurnLog {
    private fun file(c: Context) = File(c.applicationContext.filesDir, "call-turns.log")

    fun lines(c: Context): List<String> = try { file(c).readLines().filter { it.isNotBlank() } } catch (_: Exception) { emptyList() }

    /** A new call starts a new log. */
    @Synchronized
    fun clear(c: Context) { try { file(c).delete() } catch (_: Exception) {} }

    @Synchronized
    fun add(c: Context, line: String) {
        try {
            val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            file(c).writeText(TurnLogLogic.append(lines(c), "$stamp $line").joinToString("\n") + "\n")
        } catch (_: Exception) {
        }
    }
}
