package app.egpt.android.share

import app.egpt.android.net.Being
import app.egpt.android.target.Recipient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareDestsTest {
    private fun being(h: String) = Being(h, "", "")
    private fun group(conv: String, title: String, ts: Long, node: String = "n1", vararg b: String) =
        GroupDest(node, "Node $node", conv, title, "whatsapp", b.map { being(it) }, ts)

    @Test fun groupsNewestFirstThenTitle() {
        val all = listOf(group("a", "Beta", 5), group("b", "Alpha", 5), group("c", "Old", 1), group("d", "New", 9))
        assertEquals(listOf("d", "b", "a", "c"), ShareDests.groups(all, "").map { it.conversation })
    }

    @Test fun groupsSearchIgnoresCaseAccentsAndSeesHandles() {
        val all = listOf(group("a", "Café club", 1, "n1", "ada"), group("b", "Other", 2, "n1", "grace"))
        assertEquals(listOf("a"), ShareDests.groups(all, "CAFE").map { it.conversation })
        assertEquals(listOf("b"), ShareDests.groups(all, "grac").map { it.conversation })
        assertTrue(ShareDests.groups(all, "zzz").isEmpty())
    }

    @Test fun groupsSearchSeesNodeName() {
        val all = listOf(group("a", "X", 1, "kg"), group("b", "Y", 2, "nu"))
        assertEquals(listOf("b"), ShareDests.groups(all, "node nu").map { it.conversation })
    }

    @Test fun ownsFilterKeepsOrder() {
        val rs = listOf(Recipient("ada", "A ada", null, "n1"), Recipient("bob", "B bob", null, "n1"))
        assertEquals(listOf("bob"), ShareDests.owns(rs, "bo").map { it.id })
        assertEquals(listOf("ada", "bob"), ShareDests.owns(rs, "").map { it.id })
    }

    @Test fun pushKeepsNewestFirstOnceAndCaps() {
        var k = emptyList<String>()
        for (x in listOf("a", "b", "c", "d", "e", "f", "c")) k = ShareDests.push(k, x)
        assertEquals(listOf("c", "f", "e", "d", "b"), k)
    }

    @Test fun filesOfferTheNotesWhereTheyCanBeKeptAndTextAsBefore() {
        assertTrue(ShareDests.notable(true, null, true))
        assertTrue(ShareDests.notable(true, "look", true))
        assertFalse(ShareDests.notable(true, "look", false))
        assertTrue(ShareDests.notable(false, "look", false))
        assertFalse(ShareDests.notable(false, " ", true))
        val keys = listOf(ShareDest.Notes.key)
        assertEquals(listOf(ShareDest.Notes), ShareDests.recents(keys, emptyList(), emptyList(), false, ShareDests.notable(true, null, true)))
    }

    @Test fun encodeDecodeRoundTrip() {
        val k = listOf("links", ShareDests.groupKey(group("c|1", "T", 1)))
        assertEquals(k, ShareDests.decode(ShareDests.encode(k)))
        assertTrue(ShareDests.decode(null).isEmpty())
    }

    @Test fun recentsDropWhatIsGone() {
        val g = group("a", "A", 1)
        val r = Recipient("ada", "ada", null, "n1")
        val keys = listOf(ShareDest.Notes.key, ShareDests.groupKey(g), "g\u001fn1\u001fgone", ShareDests.ownKey(r), ShareDest.Links.key)
        val out = ShareDests.recents(keys, listOf(g), listOf(r), links = false, notes = true)
        assertEquals(listOf(ShareDest.Notes, ShareDest.Group(g), ShareDest.Own(r)), out)
    }

    @Test fun needsBeingOnlyForSeveral() {
        assertFalse(ShareDests.needsBeing(group("a", "A", 1, "n1", "ada")))
        assertTrue(ShareDests.needsBeing(group("a", "A", 1, "n1", "ada", "bob")))
        assertEquals("ada", ShareDests.defaultBeing(group("a", "A", 1, "n1", "ada", "bob"))?.handle)
    }

    @Test fun addressedPrefixesHandle() {
        assertEquals("@ada hello", ShareDests.addressed("ada", "hello"))
        assertEquals("@ada https://x.test", ShareDests.addressed("@ada", "https://x.test"))
        assertEquals("@ada", ShareDests.addressed("ada", "  "))
        assertEquals("hello", ShareDests.addressed(null, "hello"))
        assertEquals("hello", ShareDests.addressed("", "hello"))
    }

    @Test fun messageJoinsNoteThenTextUnderTheHandle() {
        assertEquals("@ada look\n\nhttps://x.test", ShareDests.message("ada", " look \n", "https://x.test"))
        assertEquals("@ada look", ShareDests.message("ada", "look", ""))
        assertEquals("@ada look", ShareDests.message("ada", "@ada look", ""))
        assertEquals("look\n\nhello", ShareDests.message(null, "look", "hello"))
    }

    @Test fun messageWithoutNoteIsAsBefore() {
        assertEquals("@ada", ShareDests.message("ada", "  ", ""))
        assertEquals("@ada hello", ShareDests.message("ada", "", "hello"))
        assertEquals("", ShareDests.message(null, "", ""))
    }

    @Test fun onlyTheFirstFileIsCaptioned() {
        assertEquals(listOf("@ada look", "", ""), ShareDests.captions(3, "@ada look"))
        assertEquals(listOf("look"), ShareDests.captions(1, "look"))
    }

    @Test fun clientIdRepeatsForARetryOnly() {
        val id = ShareDests.clientId("s1", "c1", "0")
        assertEquals(id, ShareDests.clientId("s1", "c1", "0"))
        assertNotEquals(id, ShareDests.clientId("s1", "c2", "0"))
        assertNotEquals(id, ShareDests.clientId("s1", "c1", "1"))
        assertNotEquals(id, ShareDests.clientId("s2", "c1", "0"))
    }

    @Test fun addressedDoesNotDoubleTheHandle() {
        assertEquals("@ada hi", ShareDests.addressed("ada", "@ada hi"))
        assertEquals("@ada", ShareDests.addressed("ada", "@ada"))
        assertEquals("@ada @adam hi", ShareDests.addressed("ada", "@adam hi"))
    }
}
