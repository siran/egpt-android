package app.egpt.android.notes

import org.junit.Assert.assertEquals
import org.junit.Test

class ChipLogicTest {
    @Test fun theChosenOneComesFirstAndTheOthersKeepTheirOrder() {
        val chips = listOf("Notes", "Ride Club", "Family", "Robin")
        assertEquals(listOf("Family", "Notes", "Ride Club", "Robin"), ChipLogic.chosenFirst(chips) { it == "Family" })
        assertEquals(chips, ChipLogic.chosenFirst(chips) { false })
    }
}
