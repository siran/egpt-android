package app.egpt.android.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiaryLabelTest {
    private fun item(kind: String = "media", title: String, from: String? = null, caption: String? = null, thumb: String? = null) =
        DiaryItem(ts = 0, kind = kind, title = title, from = from, caption = caption, thumbUrl = thumb)

    @Test fun autoNamesAreRecognised() {
        assertTrue(DiaryLabel.isAutoName("20261221-093005-IMG_1.jpg"))
        assertFalse(DiaryLabel.isAutoName("budget.pdf"))
        assertFalse(DiaryLabel.isAutoName("x20261221-093005-a.jpg"))
    }

    @Test fun captionWins() {
        assertEquals(DiaryLabel.Pick.Text("the receipt"), DiaryLabel.pick(item(title = "20261221-093005-a.jpg", caption = "\n the receipt \nmore")))
    }

    @Test fun realNameStays() {
        assertEquals(DiaryLabel.Pick.Text("budget.pdf"), DiaryLabel.pick(item(title = "budget.pdf", from = "Ana")))
    }

    @Test fun autoNameBecomesTypeAndSender() {
        assertEquals(DiaryLabel.Pick.Typed(DiaryLabel.Type.PHOTO, "Ana"), DiaryLabel.pick(item(title = "20261221-093005-a.jpg", from = "Ana")))
        assertEquals(DiaryLabel.Pick.Typed(DiaryLabel.Type.VOICE, null), DiaryLabel.pick(item("voice", "20261221-093005-v.ogg", from = " ")))
        assertEquals(DiaryLabel.Pick.Typed(DiaryLabel.Type.VIDEO, null), DiaryLabel.pick(item(title = "20261221-093005-v.mp4")))
        assertEquals(DiaryLabel.Pick.Typed(DiaryLabel.Type.DOCUMENT, "Bo"), DiaryLabel.pick(item(title = "20261221-093005-d.pdf", from = "Bo")))
    }

    @Test fun thumbMakesAnImageAndLinksKeepTheirTitle() {
        assertTrue(DiaryLabel.isImage(item(title = "20261221-093005-x", thumb = "/app/files/t")))
        assertFalse(DiaryLabel.isImage(item("voice", "a.jpg")))
        assertEquals(DiaryLabel.Pick.Text("a site"), DiaryLabel.pick(item("link", "a site", caption = "ignored")))
    }
}
