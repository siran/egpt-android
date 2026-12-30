package app.egpt.android.notes

object ChipLogic {
    /** The chosen one first, the others in their order. */
    fun <T> chosenFirst(chips: List<T>, chosen: (T) -> Boolean): List<T> = chips.sortedByDescending(chosen)
}
