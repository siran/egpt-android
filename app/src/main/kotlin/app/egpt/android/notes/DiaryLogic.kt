package app.egpt.android.notes

import app.egpt.android.data.Note
import app.egpt.android.links.LinkDisplay
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

/** One line of a day's timeline, as the node's GET /app/diary/<day> gives it. [kind]: media, voice, link or note. */
data class DiaryItem(
    val ts: Long,
    val kind: String,
    val title: String,
    val chatTitle: String? = null,
    /** A link's address, or a file's path on the node (/app/files/<id>). */
    val url: String? = null,
    /** The id of the note, for kind note. */
    val note: String? = null,
    /** Media and voice: the sender's label, the message's first line, and a small image address (images only), when the node gives them. */
    val from: String? = null,
    val caption: String? = null,
    val thumbUrl: String? = null,
    /** The chat the line came from (an app chat's id, else a conversation's), and its message as the page's #/goto/ takes it. */
    val chatId: String? = null,
    val hit: String? = null
)

/** A chat to filter a list by. */
data class DiaryChat(val key: String, val label: String)

/** One mention of a chat: what tells it apart, its name and its network. */
data class ChatSeen(val key: String, val name: String, val network: String)

/** What the screen has of a timeline: [items] null when there is none to show; [fresh] false when it is the saved copy. */
data class DiaryResult(val items: List<DiaryItem>?, val fresh: Boolean)

/** The day's diary note: one per local date, its id fixed by the date so every device lands on the same note. */
object DiaryLogic {
    const val ID_PREFIX = "diary-"

    fun noteId(date: LocalDate) = "$ID_PREFIX$date"

    /** A line's chat id that is no app chat's is a conversation's: its door is asked for. */
    fun isAppChat(chatId: String) = chatId.startsWith("app:")

    /** The date of a diary note's id; also of a conflict copy (diary-2026-12-21-conflict-...). */
    fun dateOfId(id: String): LocalDate? =
        if (!id.startsWith(ID_PREFIX) || id.length < ID_PREFIX.length + 10) null
        else try { LocalDate.parse(id.substring(ID_PREFIX.length, ID_PREFIX.length + 10)) } catch (_: Exception) { null }

    fun newBody(date: LocalDate) = "# $date\n"

    /** [text] with its `# date` heading's line blanked: the line numbers stay. */
    fun body(date: LocalDate, text: String): String {
        val lines = text.split("\n")
        val at = lines.indexOfFirst { it.isNotBlank() }
        if (at < 0 || lines[at].trim() != "# $date") return text
        return lines.mapIndexed { i, l -> if (i == at) "" else l }.joinToString("\n")
    }

    /** Something is written beyond the heading. */
    fun written(date: LocalDate, text: String): Boolean = body(date, text).isNotBlank()

    /** The days of [month] whose diary note has something written. */
    fun writtenDays(notes: List<Note>, month: YearMonth): Set<LocalDate> = notes.mapNotNull { n ->
        dateOfId(n.id)?.takeIf { n.id == noteId(it) && YearMonth.from(it) == month && written(it, n.text) }
    }.toSet()

    /** Minutes east of UTC at the start of [date], for the node's ?tz=. */
    fun tzMinutes(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Int =
        zone.rules.getOffset(date.atStartOfDay(zone).toInstant()).totalSeconds / 60

    /** The line break kinds a section's text is cut at, so the section keeps to its own lines. */
    private val lineBreaks = Regex("\\r\\n|[\\r\\u0085\\u2028\\u2029]")

    /**
     * [text] added at the end of the day's note as a section `## HH:mm`, under the `# date` heading (the note is made if there is none).
     * The same section already there (a retry of the same entry) is not added again.
     */
    fun appendSection(existing: String?, date: LocalDate, time: LocalTime, text: String): String {
        val full = (existing?.takeIf { it.isNotBlank() }?.trimEnd('\n') ?: newBody(date).trimEnd('\n')) + "\n"
        val clean = text.replace(lineBreaks, "\n").trim()
        if (clean.isEmpty()) return full
        val block = "## %02d:%02d\n%s\n".format(java.util.Locale.ROOT, time.hour, time.minute, clean)
        var from = 0
        while (true) {
            val at = full.indexOf(block, from)
            if (at < 0) break
            val end = at + block.length
            if ((at == 0 || full[at - 1] == '\n') && (end >= full.length || full[end] == '\n')) return full
            from = at + 1
        }
        return full + "\n" + block
    }

    /** A saved message's conversation, a line's message in its chat, or the thing itself. */
    enum class Tap { SAVED, CHAT, THING }

    /** What a tap on a timeline line opens, or on its picture or icon ([mark]): only a picture's and a link's open the thing. */
    fun tap(i: DiaryItem, mark: Boolean): Tap = when {
        mark && (i.kind == "link" || i.url != null && DiaryLabel.isImage(i)) -> Tap.THING
        i.note != null && SavedLogic.isSavedId(i.note) -> Tap.SAVED
        i.kind == "note" || i.chatId == null -> Tap.THING
        else -> Tap.CHAT
    }

    /** The timeline newest first, whatever order it came in. */
    fun newestFirst(items: List<DiaryItem>): List<DiaryItem> = items.sortedByDescending { it.ts }

    fun chatKey(i: DiaryItem): String? = i.chatId ?: i.chatTitle

    /** The chats of [items], the one heard last first. */
    fun chatsOf(items: List<DiaryItem>): List<DiaryChat> = chats(newestFirst(items).filter { !it.chatTitle.isNullOrBlank() }.map {
        ChatSeen(chatKey(it)!!, it.chatTitle!!, it.chatId?.substringBefore('/', "")?.ifBlank { null } ?: "app")
    })

    /** Each chat of [seen] once, in its order; two of the same name are told apart by their network. */
    fun chats(seen: List<ChatSeen>): List<DiaryChat> {
        val once = seen.distinctBy { it.key }
        val twice = once.groupingBy { it.name }.eachCount()
        return once.map { DiaryChat(it.key, if (twice[it.name] == 1) it.name else "${it.name} \u00b7 ${LinkDisplay.network(it.network)}") }
    }

    /** The filter that is no chat: the day's notes alone. */
    const val NOTES = "\u0001notes"

    /** Newest first, narrowed to [only]: null for all, [NOTES], or a chat's key. */
    fun narrowed(items: List<DiaryItem>, only: String?): List<DiaryItem> = newestFirst(items).filter {
        when (only) {
            null -> true
            NOTES -> it.kind == "note"
            else -> chatKey(it) == only
        }
    }

    fun offersNotes(items: List<DiaryItem>, only: String?): Boolean = only == NOTES || items.any { it.kind == "note" }

    /** There is something to choose between, or something chosen to clear. */
    fun offersChips(items: List<DiaryItem>, only: String?): Boolean =
        only != null || chatsOf(items).size + (if (offersNotes(items, only)) 1 else 0) > 1

    /** The search over one row: its [label], words, chat name and link address; a note's whole [noteText]. */
    fun matches(i: DiaryItem, label: String, noteText: String?, query: String): Boolean {
        val file = i.kind == "media" || i.kind == "voice"
        val name = i.title.takeUnless { file && DiaryLabel.isAutoName(it) }
        val address = i.url.takeIf { i.kind == "link" }
        return LinkDisplay.hasWords(listOfNotNull(label, name, i.caption, i.chatTitle, address, noteText).joinToString("\n"), query)
    }

}
