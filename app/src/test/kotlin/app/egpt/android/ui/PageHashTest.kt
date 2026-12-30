package app.egpt.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class PageHashTest {
    private val page = "https://a.example.test/app/ui/"

    @Test fun pagesOfAnyNodeAreCarried() {
        listOf("#/work", "#/today", "#/pending", "#/status", "#/heartbeats", "#/scripts", "#/devices", "#/saved").forEach {
            assertEquals(it, carriedHash(page + it))
        }
    }

    @Test fun whatNamesItsOwnNodeIsNot() {
        listOf("", "#/", "#/chat/c1", "#/folder/fake", "#/file/fake", "#/work/fake").forEach { assertNull(it, carriedHash(page + it)) }
        assertNull(carriedHash(null))
    }

    @Test fun backReturnsToTheDiaryOnlyFromTheChatItOpened() {
        assertTrue(onChat(page + "#/chat/app%3A~.ab", "app:~.ab"))
        assertTrue(onChat(page + chatHash("app:~.ab", "{}"), "app:~.ab"))
        listOf("", "#/", "#/chat/app%3Aother", "#/folder/app%3A~.ab", "#/chat/%").forEach { assertFalse(it, onChat(page + it, "app:~.ab")) }
        assertFalse(onChat(null, "app:~.ab"))
        assertEquals(BackAction.NOTES, backAction(handled = false, onList = false, canBack = true, toNotes = true))
        assertEquals(BackAction.NOTHING, backAction(handled = true, onList = true, canBack = true, toNotes = true))
    }

    @Test fun chatAndHitRoutesArePercentEncoded() {
        assertEquals("#/chat/a%20b%2Fc", chatHash("a b/c"))
        assertEquals("#/goto/a%20b/%7B%22t%22%3A%22x%2By%20z%22%7D", chatHash("a b", """{"t":"x+y z"}"""))
    }
}
