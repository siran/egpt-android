package app.egpt.android.media

import app.egpt.android.media.PhotoLocationLogic.Plan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoLocationLogicTest {
    private fun plan(on: Boolean = true, permitted: Boolean = true, mime: String? = "image/jpeg", scheme: String? = "content", authority: String? = "media") =
        PhotoLocationLogic.plan(on, permitted, mime, scheme, authority)

    @Test fun mediaStoreImageAsksForTheOriginal() = assertEquals(Plan.ORIGINAL, plan())

    @Test fun mediaDocumentIsConvertedFirst() =
        assertEquals(Plan.VIA_MEDIA_URI, plan(authority = "com.android.providers.media.documents"))

    @Test fun videoComesForFree() = assertEquals(Plan.ORIGINAL, plan(mime = "video/mp4"))

    @Test fun switchOffOrPermissionMissingChangesNothing() {
        assertEquals(Plan.AS_IS, plan(on = false))
        assertEquals(Plan.AS_IS, plan(permitted = false))
        assertEquals(Plan.AS_IS, plan(on = false, permitted = false))
    }

    @Test fun otherKindsAndProvidersChangeNothing() {
        assertEquals(Plan.AS_IS, plan(mime = "application/pdf"))
        assertEquals(Plan.AS_IS, plan(mime = "audio/mpeg"))
        assertEquals(Plan.AS_IS, plan(mime = null))
        assertEquals(Plan.AS_IS, plan(authority = "com.example.fake.fileprovider"))
        assertEquals(Plan.AS_IS, plan(authority = null))
        assertEquals(Plan.AS_IS, plan(scheme = "file"))
        assertEquals(Plan.AS_IS, plan(scheme = null))
    }

    @Test fun aLocalPickerUriCarriesTheMediaStoreId() {
        fun id(path: String, authority: String = "media") = PhotoLocationLogic.pickerId(authority, path.split('/'))
        val local = "com.android.providers.media.photopicker"
        assertEquals(1000000123L, id("picker/0/$local/media/1000000123"))
        assertEquals(7L, id("picker_get_content/0/$local/media/7"))
        assertEquals(null, id("picker/0/com.example.fake.cloud/media/7"))
        assertEquals(null, id("picker/0/$local/media/abc"))
        assertEquals(null, id("external/images/media/7"))
        assertEquals(null, id("picker/0/$local/media/7", authority = "com.example.fake"))
    }

    @Test fun theSamePhotoHasTheSameSizeAndNameOrDate() {
        val picked = PhotoLocationLogic.Facts("7.jpg", 100, 5000)
        fun same(other: PhotoLocationLogic.Facts) = PhotoLocationLogic.samePhoto(picked, other)
        assertTrue(same(PhotoLocationLogic.Facts("IMG_1.jpg", 100, 5000)))
        assertTrue(same(PhotoLocationLogic.Facts("7.jpg", 100, 0)))
        assertFalse(same(PhotoLocationLogic.Facts("7.jpg", 99, 5000)))
        assertFalse(same(PhotoLocationLogic.Facts("IMG_1.jpg", 100, 6000)))
        assertFalse(PhotoLocationLogic.samePhoto(PhotoLocationLogic.Facts(null, 0, 0), PhotoLocationLogic.Facts(null, 0, 0)))
    }

    @Test fun chooserCopiesImagesOnly() {
        assertTrue(PhotoLocationLogic.copyForChooser("image/heic"))
        assertFalse(PhotoLocationLogic.copyForChooser("video/mp4"))
        assertFalse(PhotoLocationLogic.copyForChooser(null))
    }

    @Test fun sizeIsCountedFromTheStreamThatIsSent() {
        assertEquals(120L, PhotoLocationLogic.announcedSize(true, counted = 120, column = 100))
        assertEquals(100L, PhotoLocationLogic.announcedSize(false, counted = 120, column = 100))
        assertEquals(-1L, PhotoLocationLogic.announcedSize(false, counted = 120, column = -1))
    }

    @Test fun cacheNamesAreSafe() {
        assertEquals("photo", PhotoLocationLogic.safeName(null))
        assertEquals("photo", PhotoLocationLogic.safeName(".."))
        assertEquals("IMG_0001.jpg", PhotoLocationLogic.safeName("../x/IMG_0001.jpg"))
        assertEquals("a_b.jpg", PhotoLocationLogic.safeName("a:b.jpg"))
    }
}
