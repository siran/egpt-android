package app.egpt.android.share

import java.util.Base64
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareHandoverTest {
    private fun share(text: String = "abcde") =
        ShareHandover("s", listOf(HandedFile("k", "a.txt", "text/plain", text.length.toLong()) { text.byteInputStream() }))

    private fun plain(b64: String) = String(Base64.getDecoder().decode(b64))

    @Test fun aFileIsReadOnceInChunks() {
        val h = share()
        assertEquals(listOf("ab", "cd", "e", "", ""), List(5) { plain(h.chunk("k", 2)) })
        assertEquals("", h.chunk("other", 2))
    }

    @Test fun claimedByThePageItStaysThePages() = runBlocking {
        val h = share()
        launch { assertTrue(h.claim()) }
        assertTrue(h.settled(quietMs = 1000, stepMs = 5))
    }

    @Test fun refusedOrSilentTheAppHasItAndALateClaimFails() = runBlocking {
        for (h in listOf(share().apply { refuse() }, share())) {
            assertFalse(h.settled(quietMs = 20, stepMs = 5))
            assertFalse(h.claim())
            assertEquals("", h.chunk("k"))
        }
    }
}
