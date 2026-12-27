package app.egpt.android.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeRowTest {
    @Test fun noRowWhileLoadingOrOnScreen() {
        assertFalse(nodeRowShown(WebState.Loading))
        assertFalse(nodeRowShown(WebState.Ready))
    }

    @Test fun rowWhenFailedOrRevoked() {
        assertTrue(nodeRowShown(WebState.Failed("x")))
        assertTrue(nodeRowShown(WebState.Revoked))
    }
}
