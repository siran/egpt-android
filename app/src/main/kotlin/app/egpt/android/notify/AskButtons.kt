package app.egpt.android.notify

/** An open /question a message notification can answer: what POST /app/pending/<chatId>/<id> takes. */
data class Ask(val chatId: String, val id: String, val choices: List<String> = emptyList())

/** A notification button: its label, and the answer it posts ("yes", "no" or a choice's number). */
data class AskButton(val label: String, val answer: String)

object AskButtons {
    /** The most buttons a notification shows. */
    const val MAX = 3
    private const val LABEL_MAX = 24

    /** No choices: Yes / No. Up to 3: one each. More: the first 2, and the inline reply stays for the rest. */
    fun of(ask: Ask, yes: String, no: String): List<AskButton> {
        if (ask.choices.isEmpty()) return listOf(AskButton(yes, "yes"), AskButton(no, "no"))
        val shown = if (ask.choices.size <= MAX) ask.choices.size else MAX - 1
        return ask.choices.take(shown).mapIndexed { i, c -> AskButton(c.trim().take(LABEL_MAX), (i + 1).toString()) }
    }

    /** Inline reply keeps its place unless the buttons fill all the slots. */
    fun keepsReply(buttons: List<AskButton>) = buttons.size < MAX
}
