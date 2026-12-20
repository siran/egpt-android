package app.egpt.android.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeRowTest {
    @Test fun rowStaysUntilThePageSaysItDrawsTheSelector() {
        assertTrue(nodeRowShown(false, WebState.Ready))
    }

    @Test fun rowGoesWhenThePageDrawsTheSelectorAndIsOnScreen() {
        assertFalse(nodeRowShown(true, WebState.Ready))
    }

    @Test fun rowComesBackWhileLoadingFailedOrRevoked() {
        assertTrue(nodeRowShown(true, WebState.Loading))
        assertTrue(nodeRowShown(true, WebState.Failed("x")))
        assertTrue(nodeRowShown(true, WebState.Revoked))
    }
}
