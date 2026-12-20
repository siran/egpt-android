package app.egpt.android.links

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkCleanerTest {
    private fun c(u: String) = LinkCleaner.clean(u)

    @Test fun stripsUtmAndKeepsOtherParams() =
        assertEquals("https://example.com/a?id=7&x=y#top", c("https://example.com/a?utm_source=tw&id=7&UTM_Medium=x&x=y#top"))

    @Test fun dropsQuestionMarkWhenNothingLeft() = assertEquals("https://example.com/a", c("https://example.com/a?utm_source=x&fbclid=1"))

    @Test fun stripsClickIds() {
        for (k in listOf("fbclid", "gclid", "dclid", "msclkid", "igsh", "igshid", "mc_cid", "mc_eid", "_hsenc", "_hsmi", "yclid")) {
            assertEquals(k, "https://example.com/p?a=1", c("https://example.com/p?a=1&$k=zzz"))
        }
    }

    @Test fun siOnlyOnYoutubeAndSpotify() {
        assertEquals("https://youtu.be/abc?t=5", c("https://youtu.be/abc?si=XYZ&t=5"))
        assertEquals("https://open.spotify.com/track/1", c("https://open.spotify.com/track/1?si=XYZ"))
        assertEquals("https://example.com/p?si=keep", c("https://example.com/p?si=keep"))
    }

    @Test fun refOnlyWhereItIsTracking() {
        assertEquals("https://www.amazon.com/dp/B0", c("https://www.amazon.com/dp/B0?ref=sr_1_1"))
        assertEquals("https://x.com/u/status/1", c("https://x.com/u/status/1?ref_src=twsrc"))
        assertEquals("https://github.com/o/r?ref=main", c("https://github.com/o/r?ref=main"))
    }

    @Test fun unwrapsFacebook() {
        assertEquals("https://example.com/a?b=1", c("https://l.facebook.com/l.php?u=https%3A%2F%2Fexample.com%2Fa%3Fb%3D1%26fbclid%3DAAA&h=AT0"))
        assertEquals("https://example.com/", c("https://lm.facebook.com/l.php?u=https%3A%2F%2Fexample.com%2F"))
    }

    @Test fun unwrapsGoogle() {
        assertEquals("https://example.com/x", c("https://www.google.com/url?q=https://example.com/x&sa=D&usg=1"))
        assertEquals("https://example.com/x", c("https://www.google.com/url?sa=t&url=https%3A%2F%2Fexample.com%2Fx"))
    }

    @Test fun nonWrapperGoogleAndTcoUntouched() {
        assertEquals("https://www.google.com/search?q=cats", c("https://www.google.com/search?q=cats"))
        assertEquals("https://t.co/AbC123", c("https://t.co/AbC123"))
    }

    @Test fun cleanUrlIsUnchanged() = assertEquals("https://example.com/a%20b?x=1&y", c("https://example.com/a%20b?x=1&y"))

    @Test fun findsUrlsWithoutTrailingPunctuation() {
        assertEquals(
            listOf("https://a.com/x", "http://b.org/(y)"),
            LinkCleaner.urls("see https://a.com/x, and (http://b.org/(y)).")
        )
    }

    @Test fun cleansUrlsInsideText() = assertEquals(
        "Title\nhttps://a.com/p?k=1.\nand https://b.com/",
        LinkCleaner.cleanText("Title\nhttps://a.com/p?utm_source=z&k=1.\nand https://b.com/?fbclid=9")
    )

    @Test fun youtubeShareIdIsDroppedUnderItsNewName() {
        assertEquals("https://youtube.com/watch?v=abc123XYZ_-", LinkCleaner.clean("https://youtube.com/watch?v=abc123XYZ_-&is=Share-Id_1"))
        assertEquals("https://youtu.be/abc123XYZ_-?t=42", LinkCleaner.clean("https://youtu.be/abc123XYZ_-?is=Share-Id_1&t=42"))
        assertEquals("https://example.com/a?is=open", LinkCleaner.clean("https://example.com/a?is=open"))
    }
}
