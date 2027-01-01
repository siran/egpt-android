package app.egpt.android.notify

import org.json.JSONObject

/** A chat read up to [ts] (epoch ms), [n] lines at that time. */
data class Mark(val ts: Long, val n: Int)

/** A message notification showing. [keep]: a question or a failure, never cleared. */
data class Shown(val id: Int, val ts: Long, val keep: Boolean = false)

/** What another device's reading clears here. */
object Seen {
    private const val MINUTE = 60_000L

    /** {key: [ts, n]}; malformed entries are left out. */
    fun marks(o: JSONObject?): Map<String, Mark> = o?.keys()?.asSequence()?.mapNotNull { k ->
        val a = o.optJSONArray(k)
        if (a == null || a.length() != 2) null else k to Mark(a.optLong(0), a.optInt(1))
    }?.toMap().orEmpty()

    /**
     * The mark of chat [chatId], or null when it can't be told. A key is a conversation, else the chat id;
     * [conversations] is /app/chats' chat id to conversation. [sole]: an item with one mark, so it is the listed chats'.
     */
    fun markFor(chatId: String, marks: Map<String, Mark>, conversations: Map<String, String?>, sole: Boolean): Mark? =
        marks[chatId] ?: if (sole) marks.values.singleOrNull() else conversations[chatId]?.let { marks[it] }

    /**
     * The ids [mark] covers. A mark on a whole minute is a transcript's (minute times): of that minute, the oldest
     * [Mark.n]. Any other is a line's exact time.
     */
    fun read(shown: List<Shown>, mark: Mark): Set<Int> {
        val timed = shown.filter { it.ts > 0 }.sortedBy { it.ts }
        val covered = if (mark.ts % MINUTE != 0L) timed.filter { it.ts <= mark.ts }
        else timed.filter { it.ts < mark.ts } + timed.filter { it.ts >= mark.ts && it.ts < mark.ts + MINUTE }.take(mark.n)
        return covered.filter { !it.keep }.map { it.id }.toSet()
    }
}
