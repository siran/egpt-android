package app.egpt.android.data

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JSON parsing itself uses org.json, which plain JVM tests do not have; these cover the pure logic. */
class BoardTest {
    private val utc = ZoneId.of("UTC")
    private val hour = 3_600_000L

    @Test fun parseWhenReadsTheKnownFormats() {
        val t = 1_800_000_000_000L
        assertEquals(t, parseWhen("1800000000", utc))
        assertEquals(t, parseWhen("1800000000000", utc))
        assertEquals(1_798_761_600_000L, parseWhen("2027-01-01", utc))
        assertEquals(1_798_761_600_000L, parseWhen("01/01/2027", utc))
        assertEquals(1_798_761_600_000L + 9 * hour, parseWhen("2027-01-01T09:00:00Z", utc))
        assertEquals(1_798_761_600_000L + 9 * hour, parseWhen("01/01/2027 09:00", utc))
        assertNull(parseWhen("ayer", utc))
        assertNull(parseWhen("", utc))
        assertNull(parseWhen(null, utc))
    }

    @Test fun waitingIsRedOnlyAfter24Hours() {
        val now = 1_800_000_000_000L
        val c = BoardCard("a", "t", propuestaEn = (now - 2 * 24 * hour).toString())
        assertEquals("espera desde 2 días" to true, waitingLabel(c, now, utc))
        assertEquals("espera desde 5 h" to false, waitingLabel(BoardCard("a", "t", creada = (now - 5 * hour).toString()), now, utc))
        assertEquals("espera desde 1 día" to true, waitingLabel(BoardCard("a", "t", creada = (now - 25 * hour).toString()), now, utc))
        assertNull(waitingLabel(BoardCard("a", "t"), now, utc))
    }

    @Test fun propuestaEnWinsOverCreada() {
        val now = 1_800_000_000_000L
        val c = BoardCard("a", "t", creada = (now - 72 * hour).toString(), propuestaEn = (now - 2 * hour).toString())
        assertEquals("espera desde 2 h" to false, waitingLabel(c, now, utc))
    }

    @Test fun dueDateInThePastIsLate() {
        val now = parseWhen("10/01/2027", utc)!!
        assertEquals("Para el 09/01/2027" to true, dueLabel(BoardCard("a", "t", para = "09/01/2027"), now, utc))
        assertEquals("Para el 10/01/2027" to false, dueLabel(BoardCard("a", "t", para = "10/01/2027"), now, utc))
        assertEquals("Para: pronto" to false, dueLabel(BoardCard("a", "t", para = "pronto"), now, utc))
        assertNull(dueLabel(BoardCard("a", "t"), now, utc))
    }

    @Test fun buttonsDefaultToAllThreeAndKeepTheNodesSubset() {
        assertEquals(listOf("hazlo", "no", "cambiar"), effectiveButtons(BoardCard("a", "t")))
        assertEquals(listOf("no", "hazlo"), effectiveButtons(BoardCard("a", "t", botones = listOf("no", "hazlo", "raro"))))
    }

    @Test fun needsCountsTheNeedsColumnAndKeepsOrder() {
        val a = BoardCard("1", "a", urgencia = "baja")
        val b = BoardCard("2", "b", urgencia = "alta")
        val board = Board(listOf("necesitan_ok", "hechas"), mapOf("necesitan_ok" to "Necesitan tu OK"), mapOf("necesitan_ok" to listOf(a, b)))
        assertEquals(2, board.needs)
        assertEquals(listOf("1", "2"), board.cards("necesitan_ok").map { it.id })
        assertTrue(board.cards("hechas").isEmpty())
        assertEquals("Necesitan tu OK", board.nombre("necesitan_ok"))
        assertEquals("hechas", board.nombre("hechas"))
        assertFalse(board.cards("nada").isNotEmpty())
    }
}
