package app.egpt.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PickedFilesTest {
    @Test fun severalFilesAllCome() = assertEquals(listOf("a", "b", "c"), PickedFiles.all(listOf("a", "b", "c"), emptyList()))

    @Test fun oneFileComesAsBefore() = assertEquals(listOf("a"), PickedFiles.all(emptyList(), listOf("a")))

    @Test fun aFileInBothPlacesComesOnce() = assertEquals(listOf("a", "b"), PickedFiles.all(listOf("a", "b"), listOf("a")))

    @Test fun theFirstFileUnderAnotherAddressDoesNotComeAgainAtTheEnd() =
        assertEquals(listOf("a", "b"), PickedFiles.all(listOf("a", "b"), listOf("a-again")))

    @Test fun imagesAndVideosAreThePhotoPicker() =
        assertEquals(PickedFiles.Pick.GALLERY, PickedFiles.pick(listOf("image/*", "video/*"), false))

    @Test fun captureOfAnImageIsTheCamera() = assertEquals(PickedFiles.Pick.CAMERA, PickedFiles.pick(listOf("image/*"), true))

    @Test fun anythingElseIsTheFiles() {
        for (accept in listOf(emptyList(), listOf("image/*"), listOf("image/*", "video/*", "application/pdf"), listOf("audio/*")))
            assertEquals(PickedFiles.Pick.FILE, PickedFiles.pick(accept, false))
        assertEquals(PickedFiles.Pick.FILE, PickedFiles.pick(emptyList(), true))
    }

    @Test fun nothingPicked() = assertEquals(emptyList<String>(), PickedFiles.all(emptyList<String>(), emptyList()))
}
