package app.egpt.android.notes

import org.junit.Assert.assertEquals
import org.junit.Test

class GalleryLogicTest {
    private fun photo(url: String?) = DiaryItem(ts = 0, kind = "media", title = "a.jpg", url = url)
    private val note = DiaryItem(ts = 0, kind = "note", title = "n", note = "n1")
    private val doc = DiaryItem(ts = 0, kind = "media", title = "a.pdf", url = "/app/files/9")

    @Test fun clampKeepsIndexInRange() {
        assertEquals(0, GalleryLogic.clamp(-3, 5))
        assertEquals(4, GalleryLogic.clamp(9, 5))
        assertEquals(2, GalleryLogic.clamp(2, 5))
        assertEquals(0, GalleryLogic.clamp(2, 0))
    }

    @Test fun counterIsOneBased() {
        assertEquals("3 / 12", GalleryLogic.counter(2, 12))
        assertEquals("12 / 12", GalleryLogic.counter(40, 12))
    }

    @Test fun timelineKeepsOnlyImagesWithAddress() {
        val a = photo("/app/files/1"); val b = photo("/app/files/2")
        val imgs = GalleryLogic.fromTimeline(listOf(a, note, photo(null), doc, b)) { it.url!! + "!" }
        assertEquals(listOf(GalleryImage("/app/files/1", "/app/files/1!"), GalleryImage("/app/files/2", "/app/files/2!")), imgs)
    }

    @Test fun indexOfItemCountsOnlyImages() {
        val a = photo("/app/files/1"); val b = photo("/app/files/2")
        val items = listOf(note, a, doc, b)
        assertEquals(1, GalleryLogic.indexOfItem(items, b))
        assertEquals(0, GalleryLogic.indexOfItem(items, note))
    }

    @Test fun blocksGiveTheNoteImages() {
        val blocks = MarkdownParse.blocks("hi\n\n![one](a.png)\n\ntext\n\n![](b.png)")
        assertEquals(listOf(GalleryImage("a.png", "one"), GalleryImage("b.png", "")), GalleryLogic.fromBlocks(blocks))
    }
}
