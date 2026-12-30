package app.egpt.android.notes

import android.app.Application
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The bodies are what the web's saved.js writes; the cases are those of its tests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SavedLogicTest {
    private val ts = 1796219200000L
    private val door = SavedRef("whatsapp/34600000000@s.whatsapp.net", "3EB0ABC", ts, "Maria", false, "Familia", "whatsapp")

    private fun block(
        conversation: String = "whatsapp/34600000000@s.whatsapp.net", wid: String = "3EB0ABC", who: String = "Maria", title: String = "Familia"
    ) = "egpt-saved:\n  conversation: $conversation\n  wid: $wid\n  ts: $ts\n  who: $who\n  mine: false\n  title: $title\n  surface: whatsapp\n"

    private fun body(quote: String, ref: String = block()) = "\u2605 Maria \u00b7 Familia\n\n$quote\n\n\u2014 2026-12-02 14:00 UTC\n\n$ref"

    @Test fun theConversationsSavedFromOnceEachTwoOfAKindToldApart() {
        val other = door.copy(conversation = "telegram/1", surface = "telegram")
        val own = SavedRef(null, null, ts, "rex", false, "rex", "app", chat = "app:rex", node = "lake")
        val refs = listOf(door, own, door, other, own.copy(node = "hill"))
        assertEquals(
            listOf("Familia \u00b7 WhatsApp", "rex \u00b7 eGPT", "Familia \u00b7 Telegram", "rex \u00b7 eGPT"),
            SavedLogic.chatsOf(refs).map { it.label }
        )
        assertEquals(listOf("Familia"), SavedLogic.chatsOf(listOf(door, door)).map { it.label })
        assertEquals("lake/app:rex", SavedLogic.chatKey(own))
    }

    @Test fun theIdIsSavedAndTwentyTwoCharsAConflictCopyIsNot() {
        val id = "saved-0123456789abcdefghijkl"
        assertTrue(SavedLogic.isSavedId(id))
        assertFalse(SavedLogic.isSavedId("$id-conflict-phone-20261220191500"))
        assertFalse(SavedLogic.isSavedId("${id.take(20)}-conflict-local-1"))
        assertFalse(SavedLogic.isSavedId("saved-ABC"))
    }

    @Test fun theYamlBlockGivesTheReferenceAndTheQuotedText() {
        val quote = "> a \"quoted\" line\n>\n> second: {braces} \u00e9\n> > already quoted"
        assertEquals(Saved(door, "a \"quoted\" line\n\nsecond: {braces} \u00e9\n> already quoted"), SavedLogic.parseBody(body(quote)))
        assertEquals(door, SavedLogic.parseBody(body(quote).replace("\n", "\r\n"))!!.ref)
    }

    @Test fun quotedScalarsAreStringsAndNullIsNone() {
        val ref = block(conversation = "null", wid = "\"1234567\"", who = "\"Jos\u00e9: \\\"Pepe\\\" #1\"", title = "\"true\"")
        assertEquals(door.copy(conversation = null, wid = "1234567", who = "Jos\u00e9: \"Pepe\" #1", title = "true"), SavedLogic.parseBody(body("> Hola", ref))!!.ref)
        // A bare true is not a title.
        assertNull(SavedLogic.parseBody(body("> Hola", block(title = "true"))))
    }

    @Test fun theOlderOneLineJsonStillReads() {
        val json = """{"conversation":"whatsapp/34600000000@s.whatsapp.net","wid":"3EB0ABC","ts":$ts,"who":"Maria","mine":false,"title":"Familia","surface":"whatsapp"}"""
        assertEquals(Saved(door, "Hola"), SavedLogic.parseBody(body("> Hola", "egpt-saved: $json\n")))
    }

    @Test fun anythingElseIsNoSavedMessage() {
        assertNull(SavedLogic.parseBody("> q\n\negpt-saved:\n  who: Maria\n"))
        assertNull(SavedLogic.parseBody("# a shopping list\n\nmilk"))
        assertNull(SavedLogic.parseBody("> q\n\negpt-saved: {not json"))
    }

    @Test fun anOwnChatCarriesItsNodeAndACutQuoteSaysSo() {
        val ref = "egpt-saved:\n  conversation: null\n  wid: u7\n  ts: $ts\n  who: You\n  mine: true\n  title: Wren\n  surface: app\n  chat: app:wren\n  node: hill\n  trunc: true\n"
        val s = SavedLogic.parseBody(body("> hola", ref))!!
        assertEquals(SavedRef(null, "u7", ts, "You", true, "Wren", "app", "app:wren", "hill", true), s.ref)
    }

    @Test fun theHitFindsADoorsLineByItsWidAndAnOwnChatsByTimeAndText() {
        val d = JSONObject(SavedLogic.hit(Saved(door.copy(mine = true), "la casa nueva")))
        assertEquals("3EB0ABC", d.getString("wid"))
        assertEquals(ts, d.getLong("ts"))
        assertEquals("la casa nueva", d.getString("text"))
        assertTrue(d.getBoolean("mine"))
        assertEquals(0, d.getJSONArray("marks").length())
        assertFalse(JSONObject(SavedLogic.hit(Saved(door.copy(conversation = null, chat = "app:wren"), "hola"))).has("wid"))
    }

    @Test fun anOwnChatOpensOnItsOwnNodeAloneADoorOnHome() {
        val paired = listOf("lake", "hill")
        val own = SavedRef(null, "u7", ts, "You", true, "Wren", "app", "app:wren", "hill")
        assertEquals("hill", SavedLogic.nodeFor(own, paired, { it }, "lake"))
        assertNull(SavedLogic.elsewhere(own, paired))
        assertNull(SavedLogic.nodeFor(own.copy(node = "river"), paired, { it }, "lake"))
        assertEquals("river", SavedLogic.elsewhere(own.copy(node = "river"), paired))
        assertEquals("lake", SavedLogic.nodeFor(own.copy(node = null), paired, { it }, "lake"))
        assertEquals("lake", SavedLogic.nodeFor(door, paired, { it }, "lake"))
        assertNull(SavedLogic.elsewhere(door, paired))
    }
}
