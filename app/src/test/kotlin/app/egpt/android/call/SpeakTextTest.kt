package app.egpt.android.call

import app.egpt.android.ui.cleanBeingText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakTextTest {
    private fun clean(s: String, final: Boolean = true) = SpeakText.clean(s, "wren", final)
    private fun tags(vararg cp: Int) = cp.joinToString("") { String(Character.toChars(it)) }

    @Test fun markdownBecomesWords() {
        assertEquals("Title.\none.\ntwo.", clean("# Title\n- one\n- two"))
        assertEquals("Hola mundo.", clean("**Hola** _mundo_"))
    }

    @Test fun linksKeepTheirTextAndBareUrlsGo() {
        assertEquals("See the docs or now.", clean("See [the docs](https://x.y/z) or https://a.b/c now."))
    }

    @Test fun codeIsNotRead() {
        assertEquals("Run:\nDone.", clean("Run:\n```sh\nrm -rf /\n```\nDone."))
        assertEquals("Hola.", clean("Hola.\n```py\nprint(1", final = false))
        val inline = clean("Use `ls` and `rm -rf /tmp`.")
        assertTrue(inline.contains("ls"))
        assertFalse(inline.contains("rm"))
    }

    @Test fun aTableIsReadAsItsCells() {
        assertEquals("a, b.\n1, 2.", clean("| a | b |\n|---|---|\n| 1 | 2 |"))
    }

    @Test fun emojiAreNotRead() {
        assertEquals("Listo hecho.", clean("Listo \u2705 \uD83C\uDF89 hecho \uD83D\uDC4D\uD83C\uDFFD"))
    }

    @Test fun theSignatureAndTheOldPrefixAreNotRead() {
        assertEquals("Hola.", clean("Hola" + tags(0xE0001, 0xE006B, 0xE0067, 0xE007F)))
        assertEquals("Hola.", clean("\uD83D\uDC19 wren: Hola"))
    }

    @Test fun aQuestionIsReadWithItsNumberedChoices() {
        assertEquals("¿Cuál?\n1, Uno.\n2, Dos (whatsapp).", clean("¿Cuál?\n1. Uno [a1]\n2. Dos [b2] (whatsapp)"))
    }

    @Test fun aSourcesListIsDropped() {
        assertEquals("Hola.", clean("Hola.\n\nSources:\n- a"))
    }

    @Test fun theLastLineIsLeftAloneWhileTheTextIsStillComing() {
        assertEquals("Hola\nuno", clean("Hola\nuno", final = false).replace("Hola.", "Hola"))
        assertEquals("a, b", clean("| a | b", final = false))
    }

    @Test fun sentencesAreCutAtTheirEnd() {
        val s = SpeakText.split("Hola. ¿Cómo estás? Bien")
        assertEquals(listOf("Hola.", "¿Cómo estás?"), s.complete)
        assertEquals("Bien", s.tail)
        assertEquals(listOf("El Sr. Pérez llegó."), SpeakText.split("El Sr. Pérez llegó. Fin").complete)
        val d = SpeakText.split("Mide 3.5 metros. Listo.")
        assertEquals(listOf("Mide 3.5 metros."), d.complete)
        assertEquals("Listo.", d.tail)
        assertEquals(listOf("uno", "dos"), SpeakText.split("uno\ndos\n").complete)
    }

    @Test fun theLanguageOfASentence() {
        assertEquals("es", SpeakText.lang("Hola, ¿cómo estás?"))
        assertEquals("en", SpeakText.lang("I am going to the store."))
        assertNull(SpeakText.lang("Perfecto."))
        assertNull(SpeakText.lang("3.5"))
    }

    private fun voices(answer: String): List<String> {
        val whole = clean(answer)
        val lang = SpeakText.lang(whole) ?: "en"
        return SpeechPlanner("wren").update(answer, true).map { SpeakText.voice(it, lang) }
    }

    @Test fun aShortSentenceTakesTheVoiceOfItsAnswer() {
        assertEquals(listOf("es", "es"), voices("Hola, An. Sí, te escucho."))
        assertEquals("es", SpeakText.lang("Hola, An."))
        assertEquals(listOf("en", "en", "en"), voices("Sure. I asked José Peña about it. Gracias, Iñaki."))
    }

    @Test fun theVoiceChangesForASentencePlainlyInTheOtherLanguage() {
        assertEquals("en", SpeakText.voice("This is what you have to do.", "es"))
        assertEquals("es", SpeakText.voice("La reunión es el lunes.", "en"))
        assertEquals("es", SpeakText.voice("Thank you.", "es"))
        assertEquals("en", SpeakText.voice("José Peña called on Monday.", "en"))
    }

    @Test fun anAnswerThatGrowsIsSaidOnceAndInOrder() {
        val p = SpeechPlanner("wren")
        assertEquals(listOf("Hola."), p.update("Hola. ¿Cómo", false))
        assertEquals(emptyList<String>(), p.update("Hola. ¿Cómo", false))
        assertEquals(listOf("¿Cómo estás?"), p.update("Hola. ¿Cómo estás? Bien", false))
        assertEquals(listOf("Bien."), p.update("Hola. ¿Cómo estás? Bien.", true))
    }

    @Test fun anEditNeverReadsWhatWasReadAgain() {
        val p = SpeechPlanner("wren")
        p.update("Hola. ¿Cómo estás? Bien.", true)
        assertEquals(emptyList<String>(), p.update("Hey. ¿Cómo estás? Bien.", true))
        val q = SpeechPlanner("wren")
        assertEquals(listOf("Esto es una frase larga."), q.update("Esto es una frase larga.", true))
        assertEquals(emptyList<String>(), q.update("Intro nueva aquí. Esto es una frase larga.", true))
    }

    @Test fun anAnswerThatReplacesAPlaceholderIsSaidWhole() {
        val p = SpeechPlanner("wren")
        assertEquals(listOf("Voy a mirar el calendario."), p.update("Voy a mirar el calendario. Un", false))
        assertEquals(listOf("Tienes una cita."), p.update("Tienes una cita.", true))
        val q = SpeechPlanner("wren")
        q.update("Let me check that. One moment.", true)
        assertEquals(listOf("It is on Monday.", "At ten."), q.update("It is on Monday. At ten.", true))
        assertEquals(emptyList<String>(), q.update("It is on Monday. At ten.", true))
    }

    @Test fun aDroppedOpeningDoesNotHideTheEnd() {
        val p = SpeechPlanner("wren")
        p.update("Voy a mirar el calendario. Tienes una cita. Es el lunes. A", false)
        assertEquals(listOf("A las diez."), p.update("Tienes una cita. Es el lunes. A las diez.", true))
    }

    @Test fun aShortWordSaidAgainLaterIsSaid() {
        val p = SpeechPlanner("wren")
        assertEquals(listOf("Sí.", "Es el lunes."), p.update("Sí. Es el lunes. S", false))
        assertEquals(listOf("Sí."), p.update("Sí. Es el lunes. Sí.", true))
    }

    private val drawing = "```\n  +---+\n  O   |\n /|\\  |\n      |\n=========\n```"

    @Test fun aDrawingIsNeverSaidAndWhatSurroundsItIsSaidOnce() {
        val whole = "Here is the board.\n$drawing\nPick a letter."
        val p = SpeechPlanner("wren")
        val said = ArrayList<String>()
        for (n in 1..whole.length) said += p.update(whole.substring(0, n), false)
        said += p.update(whole, true)
        assertEquals(listOf("Here is the board.", "Pick a letter."), said)
    }

    @Test fun anAnswerThatIsOnlyADrawingSaysNothing() {
        val p = SpeechPlanner("wren")
        for (n in 1..drawing.length) assertEquals(emptyList<String>(), p.update(drawing.substring(0, n), false))
        assertEquals(emptyList<String>(), p.update(drawing, true))
    }

    @Test fun theScreenTextKeepsTheShapeOfADrawing() {
        assertEquals("  O\n\n /|", cleanBeingText("\n  O\n\n /|\n", "wren"))
        assertEquals(drawing, cleanBeingText("\uD83D\uDC19 wren:\n$drawing", "wren"))
    }

    @Test fun halfWrittenMarkupIsNotSaid() {
        val p = SpeechPlanner("wren")
        assertEquals(emptyList<String>(), p.update("**Hola", false))
        assertEquals(emptyList<String>(), p.update("Mira [esto](https://exa", false))
        assertEquals(listOf("Mira esto."), p.update("Mira [esto](https://example.com). Y más", false))
    }
}
