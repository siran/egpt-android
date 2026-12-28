package app.egpt.android.ui

import app.egpt.android.notify.healthMuteKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsSummaryTest {
    @Test fun nodesThatDoNotAnswerAreNamed() {
        assertEquals(NodesState.DOWN to listOf("bee"), nodesSummary(listOf("ant" to true, "bee" to false, "cat" to null)))
        assertEquals(NodesState.CHECKING to listOf("cat"), nodesSummary(listOf("ant" to true, "cat" to null)))
        assertEquals(NodesState.UP to listOf("ant", "bee"), nodesSummary(listOf("ant" to true, "bee" to true)))
        assertEquals(NodesState.NONE to emptyList<String>(), nodesSummary(emptyList()))
    }

    @Test fun namesAreJoinedAsASentence() {
        assertEquals("ant", joinNames(listOf("ant"), "and"))
        assertEquals("ant and bee", joinNames(listOf("ant", "bee"), "and"))
        assertEquals("ant, bee y cat", joinNames(listOf("ant", "bee", "cat"), "y"))
    }

    @Test fun onlyChatsOfLinkedNodesCountAsMuted() {
        val muted = setOf("a|chat1", "a|chat2", healthMuteKey("a"), "gone|chat3")
        assertEquals(2, mutedChatCount(muted, setOf("a")))
    }

    @Test fun aboutLine() {
        assertEquals(AboutState.UPDATE, aboutState(true, null, 0))
        assertEquals(AboutState.UP_TO_DATE, aboutState(false, 1_000, 1_000 + UPDATE_FRESH_MS - 1))
        assertEquals(AboutState.UNKNOWN, aboutState(false, 1_000, 1_000 + UPDATE_FRESH_MS))
        assertEquals(AboutState.UNKNOWN, aboutState(false, null, 0))
    }

    @Test fun photosLineNamesTheQualityAndTheLocation() {
        fun line(quality: String) = photosSummary(quality, "Standard", "Original", "location kept")
        assertEquals("HD, location kept", line("hd"))
        assertEquals("Standard, location kept", line("standard"))
        assertEquals("Original, location kept", line("original"))
    }

    @Test fun backFromAPage() {
        assertEquals(SettingsRoute.NODES, SettingsRoute.parent(SettingsRoute.node("a")))
        assertEquals(SettingsRoute.MAIN, SettingsRoute.parent(SettingsRoute.NODES))
        assertEquals(SettingsRoute.MAIN, SettingsRoute.parent(SettingsRoute.PHOTOS))
    }

    @Test fun aNodesScreensCarryItsId() {
        assertEquals("a", SettingsRoute.nodeId(SettingsRoute.node("a")))
        assertNull(SettingsRoute.nodeId(SettingsRoute.NODES))
        assertEquals("a", SettingsRoute.statusNode(SettingsRoute.status("a")))
        assertNull(SettingsRoute.statusNode("phone"))
        assertEquals("a" to "devices", SettingsRoute.pageOf(SettingsRoute.page("a", "devices")))
        assertNull(SettingsRoute.pageOf("diary"))
    }
}
