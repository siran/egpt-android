package app.egpt.android.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabBarTest {
    @Test fun onlyAChatsAddressIsAnOpenChat() {
        val ui = "https://node.example/app/ui/"
        assertTrue(showsChat("$ui#/chat/app%3Ae"))
        for (hash in listOf("", "#/", "#/chat", "#/chats", "#/view/a/b", "#/status", "#/goto/a/b", "#/new")) assertFalse(hash, showsChat(ui + hash))
    }

    @Test fun aChatIsOpenOnlyWhileAddressAndPageAgree() {
        val list = "https://node.example/app/ui/#/"
        val chat = "https://node.example/app/ui/#/chat/app%3Ae"
        val on = ChatOnPage()
        assertTrue("an older page says nothing", on.loading(chat))
        assertTrue(on.said(true))
        assertFalse("back to the list, only the page said so", on.said(false))
        assertTrue(on.said(true))
        assertFalse("back to the list, only the address said so", on.addressed(list))
        assertFalse(on.said(false))
        assertFalse("a chat opened: the address first", on.addressed(chat))
        assertTrue(on.said(true))
        assertFalse(on.loading(list))
    }

    @Test fun anOpenChatHidesTheBar() {
        assertTrue(tabBarHidden(chatsUp = true, state = WebState.Ready, chatOpen = true))
    }

    @Test fun theListAndOtherViewsKeepIt() {
        assertFalse(tabBarHidden(chatsUp = true, state = WebState.Ready, chatOpen = false))
    }

    @Test fun anotherTabKeepsIt() {
        assertFalse(tabBarHidden(chatsUp = false, state = WebState.Ready, chatOpen = true))
    }

    @Test fun aPageThatIsNotUpKeepsIt() {
        assertFalse(tabBarHidden(chatsUp = true, state = WebState.Loading, chatOpen = true))
        assertFalse(tabBarHidden(chatsUp = true, state = WebState.Revoked, chatOpen = true))
        assertFalse(tabBarHidden(chatsUp = true, state = WebState.Failed("x"), chatOpen = true))
    }

    @Test fun aPageThatDrewTheBarTakesItFromTheListToo() {
        assertTrue(tabBarHidden(chatsUp = true, state = WebState.Ready, chatOpen = false, pageBar = true))
        assertFalse(tabBarHidden(chatsUp = false, state = WebState.Ready, chatOpen = false, pageBar = true))
        assertFalse(tabBarHidden(chatsUp = true, state = WebState.Loading, chatOpen = false, pageBar = true))
        assertFalse(tabBarHidden(chatsUp = true, state = WebState.Failed("x"), chatOpen = false, pageBar = true))
    }
}
