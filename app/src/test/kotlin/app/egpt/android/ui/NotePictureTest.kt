package app.egpt.android.ui

import app.egpt.android.notes.NoteMerge
import org.junit.Assert.assertEquals
import org.junit.Test

class NotePictureTest {
    @Test fun anEmptyNewNoteTakesTheFallbackText() {
        assertEquals("Photo", textForPicture("", null, "Photo"))
        assertEquals("Photo", textForPicture(" \n", "", "Photo"))
    }

    @Test fun typedTextStaysAndAClearedNoteGetsItsSavedTextBack() {
        assertEquals("Boiler", textForPicture("Boiler", "old", "Photo"))
        assertEquals("old", textForPicture("", "old", "Photo"))
    }

    @Test fun textTypedWhileThePhotoGoesUpKeepsTheLink() {
        val link = "\n\n![IMG_1.jpg](note-0001.files/IMG_1.jpg)\n"
        assertEquals("Boiler label$link", NoteMerge.merge("Boiler", "Boiler label", "Boiler$link"))
        assertEquals("The boiler$link", NoteMerge.merge("Boiler", "The boiler", "Boiler$link"))
    }
}
