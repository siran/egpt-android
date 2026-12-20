package app.egpt.android.links

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTextTest {
    @Test fun textWithALinkIsKeptAsItIs() {
        val t = "Look https://a.com/x?utm_source=z now"
        assertEquals(t, ShareText.merge(t, listOf("Title", "https://other.com/")))
    }

    @Test fun linkOnlyInTheSubjectIsFound() {
        assertEquals("https://a.com/x", ShareText.merge(null, listOf("https://a.com/x", null)))
        assertEquals("page title\nhttps://a.com/x", ShareText.merge("page title", listOf("nothing", "https://a.com/x")))
    }

    @Test fun linkInHtmlAndClipIsFoundOncePerSource() {
        val html = "<p><a href=\"https://a.com/p\">a</a> <a href=\"https://b.com/q\">b</a></p>"
        assertEquals("https://a.com/p", ShareText.merge("", listOf(html, "https://a.com/p")))
    }

    @Test fun contentUrisAreNotLinks() {
        assertEquals("hello", ShareText.merge("hello", listOf("content://media/external/images/1", null)))
        assertNull(ShareText.merge(null, listOf("content://media/1", null)))
    }

    @Test fun textWithoutLinksIsUntouched() {
        assertEquals("just words, e.g. a.b", ShareText.merge("just words, e.g. a.b", emptyList()))
        val p = ShareText.prepare("just words, e.g. a.b")
        assertEquals("just words, e.g. a.b", p.text)
        assertTrue(p.urls.isEmpty())
    }

    @Test fun bareLinksGetAScheme() {
        val p = ShareText.prepare("see www.example.com/a?utm_source=x and youtu.be/abc?si=zzz.")
        assertEquals("see https://www.example.com/a and https://youtu.be/abc.", p.text)
        assertEquals(listOf("https://www.example.com/a", "https://youtu.be/abc"), p.urls)
    }

    @Test fun bareRuleLeavesRealUrlsAndWordsAlone() {
        val t = "https://www.example.com/x and a@www.b.com and notwww.c.com and https://youtu.be/q"
        assertEquals(t, LinkCleaner.addSchemes(t))
    }

    @Test fun linkIsRecordedFromSubjectOnlyShare() {
        val text = ShareText.merge(null, listOf("https://a.com/x?fbclid=1"))!!
        assertEquals(listOf("https://a.com/x"), ShareText.prepare(text).urls)
    }
}
