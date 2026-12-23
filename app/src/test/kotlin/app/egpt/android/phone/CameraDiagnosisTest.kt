package app.egpt.android.phone

import app.egpt.android.phone.CameraDiagnosis.Access
import app.egpt.android.phone.CameraDiagnosis.CameraApp
import app.egpt.android.phone.CameraDiagnosis.Gps
import app.egpt.android.phone.CameraDiagnosis.Photo
import app.egpt.android.phone.CameraDiagnosis.Report
import app.egpt.android.phone.CameraDiagnosis.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraDiagnosisTest {
    private val cam = CameraApp("com.example.fakecamera", "Fake Camera", fine = true, coarse = true)
    private fun photo(gps: Gps) = Photo(1_700_000_000_000, "FakeMake", "FakeModel", gps)
    private fun report(
        locationOn: Boolean = true,
        cameras: List<CameraApp> = listOf(cam),
        mediaLocation: Boolean = true,
        access: Access = Access.FULL,
        photos: List<Photo> = listOf(photo(Gps.YES))
    ) = Report(locationOn, cameras, true, mediaLocation, access, photos)

    @Test fun locationOffComesFirst() =
        assertEquals(Verdict.LOCATION_OFF, CameraDiagnosis.verdict(report(locationOn = false, cameras = emptyList(), photos = emptyList())))

    @Test fun cameraWithoutPermission() =
        assertEquals(Verdict.CAMERA_NO_PERMISSION, CameraDiagnosis.verdict(report(cameras = listOf(cam.copy(fine = false, coarse = false)))))

    @Test fun approximateOnlyCountsAsPermission() =
        assertEquals(Verdict.PHOTOS_HAVE_GPS, CameraDiagnosis.verdict(report(cameras = listOf(cam.copy(fine = false)))))

    @Test fun noCameraAppFound() = assertEquals(Verdict.NO_CAMERA_APP, CameraDiagnosis.verdict(report(cameras = emptyList())))

    @Test fun permissionFineButNewestPhotoHasNoGps() =
        assertEquals(Verdict.LAST_PHOTO_NO_GPS, CameraDiagnosis.verdict(report(photos = listOf(photo(Gps.NO), photo(Gps.YES)))))

    @Test fun photosHaveGpsSoItIsLostOnSharing() =
        assertEquals(Verdict.PHOTOS_HAVE_GPS, CameraDiagnosis.verdict(report(photos = listOf(photo(Gps.YES), photo(Gps.NO)))))

    @Test fun unreadableOriginalIsNeverReportedAsNoGps() {
        val v = CameraDiagnosis.verdict(report(mediaLocation = false, photos = listOf(photo(Gps.UNKNOWN))))
        assertEquals(Verdict.ORIGINALS_UNREADABLE, v)
        assertTrue(CameraDiagnosis.summary(v).contains("unknown"))
    }

    @Test fun noGpsIsSaidOnlyWhenTheExifWasRead() {
        assertEquals(Gps.YES, CameraDiagnosis.gpsOf(coordinates = true, exifSeen = false))
        assertEquals(Gps.NO, CameraDiagnosis.gpsOf(coordinates = false, exifSeen = true))
        assertEquals(Gps.UNKNOWN, CameraDiagnosis.gpsOf(coordinates = false, exifSeen = false))
    }

    @Test fun noPhotoAccessAndNoPhotos() {
        assertEquals(Verdict.NO_PHOTO_ACCESS, CameraDiagnosis.verdict(report(access = Access.NONE, photos = emptyList())))
        assertEquals(Verdict.NO_PHOTOS, CameraDiagnosis.verdict(report(photos = emptyList())))
    }

    @Test fun partialAccessStillChecksWhatItCanSee() =
        assertEquals(Verdict.LAST_PHOTO_NO_GPS, CameraDiagnosis.verdict(report(access = Access.PARTIAL, photos = listOf(photo(Gps.NO)))))

    @Test fun everyVerdictHasASummaryAndAUniqueCode() {
        assertEquals(Verdict.values().size, Verdict.values().map { it.code }.toSet().size)
        Verdict.values().forEach { assertTrue(CameraDiagnosis.summary(it).isNotBlank()) }
    }
}
