package app.egpt.android.links

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkChatsTest {
    private fun group(got: List<LinkMark> = emptyList(), sent: List<LinkMark> = emptyList()) =
        LinkGroup("https://example.com/", 0, emptyList(), emptyList(), sent, got)

    private fun labels(vararg groups: LinkGroup) = LinkDisplay.chatsOf(groups.toList()).map { it.label }

    @Test
    fun theGroupOfAGotTheSenderInAOneToOneTheDestinationOfASent() {
        val g = group(
            got = listOf(LinkMark(3, "Ada \u00b7 Garden \u00b7 whatsapp.1"), LinkMark(2, "Bo \u00b7 telegram")),
            sent = listOf(LinkMark(1, "Garden \u00b7 whatsapp.2")),
        )
        assertEquals(listOf("Garden", "Bo"), labels(g))
        assertEquals(LinkDisplay.chatsOf(listOf(g)).map { it.key }.toSet(), LinkDisplay.chatKeys(g))
    }

    @Test
    fun aLinkWithNoChatMatchesNone() {
        assertEquals(emptySet<String>(), LinkDisplay.chatKeys(group()))
        assertEquals(emptyList<String>(), labels(group()))
    }

    @Test
    fun heardLastFirstAndOneNameOnTwoNetworksToldApart() {
        val a = group(got = listOf(LinkMark(1, "Ada \u00b7 Garden \u00b7 telegram")))
        val b = group(sent = listOf(LinkMark(2, "Garden \u00b7 whatsapp.1"), LinkMark(3, "Bo \u00b7 signal")))
        assertEquals(listOf("Bo", "Garden \u00b7 WhatsApp", "Garden \u00b7 Telegram"), labels(a, b))
    }
}
