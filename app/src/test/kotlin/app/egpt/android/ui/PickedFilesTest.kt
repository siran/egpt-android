package app.egpt.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PickedFilesTest {
    @Test fun severalFilesAllCome() = assertEquals(listOf("a", "b", "c"), PickedFiles.all(listOf("a", "b", "c"), emptyList()))

    @Test fun oneFileComesAsBefore() = assertEquals(listOf("a"), PickedFiles.all(emptyList(), listOf("a")))

    @Test fun aFileInBothPlacesComesOnce() = assertEquals(listOf("a", "b"), PickedFiles.all(listOf("a", "b"), listOf("a")))

    @Test fun nothingPicked() = assertEquals(emptyList<String>(), PickedFiles.all(emptyList<String>(), emptyList()))
}
