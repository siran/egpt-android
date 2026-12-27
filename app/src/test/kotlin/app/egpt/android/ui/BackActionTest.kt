package app.egpt.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class BackActionTest {
    @Test fun aPageThatHandledItEndsIt() {
        assertEquals(BackAction.NOTHING, backAction(handled = true, onList = false, canBack = true))
        assertEquals(BackAction.NOTHING, backAction(handled = true, onList = true, canBack = true))
    }

    @Test fun anotherNodesPageLeadsToTheList() {
        assertEquals(BackAction.LIST, backAction(handled = false, onList = false, canBack = true))
        assertEquals(BackAction.LIST, backAction(handled = false, onList = false, canBack = false))
    }

    @Test fun theListNodeGoesBackInItsHistory() {
        assertEquals(BackAction.HISTORY, backAction(handled = false, onList = true, canBack = true))
        assertEquals(BackAction.NOTHING, backAction(handled = false, onList = true, canBack = false))
    }
}
