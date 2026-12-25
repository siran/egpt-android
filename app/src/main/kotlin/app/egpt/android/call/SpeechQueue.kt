package app.egpt.android.call

/** What waits to be said, as (text, language). The pieces being said are remembered until [done], so a pause can put them back. */
class SpeechQueue {
    private val waiting = ArrayDeque<Pair<String, String>>()
    private var taken = emptyList<Pair<String, String>>()

    val isEmpty: Boolean get() = waiting.isEmpty()

    fun add(text: String, lang: String) { waiting.addLast(text to lang) }

    /** The next utterance: the pieces next to each other in one language, up to [max] characters; null when nothing waits. */
    fun take(max: Int): Pair<String, String>? {
        val lang = waiting.firstOrNull()?.second ?: return null
        val out = ArrayList<Pair<String, String>>()
        val sb = StringBuilder()
        while (waiting.isNotEmpty() && waiting.first().second == lang && (sb.isEmpty() || sb.length + waiting.first().first.length + 1 <= max)) {
            if (sb.isNotEmpty()) sb.append(' ')
            val p = waiting.removeFirst()
            sb.append(p.first)
            out.add(p)
        }
        taken = out
        return sb.toString() to lang
    }

    /** What was taken has been said. */
    fun done() { taken = emptyList() }

    /** What was taken and not [done] goes first again; false when there was none. */
    fun putBack(): Boolean {
        if (taken.isEmpty()) return false
        for (p in taken.asReversed()) waiting.addFirst(p)
        taken = emptyList()
        return true
    }

    fun clear() { waiting.clear(); taken = emptyList() }
}
