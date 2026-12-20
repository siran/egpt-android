package app.egpt.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NodeLineTest {
    @Test fun versionHasOneV() {
        assertEquals("v1.2.3", NodeLine.version("1.2.3"))
        assertEquals("v1.2.3", NodeLine.version(" v1.2.3 "))
        assertNull(NodeLine.version(""))
        assertNull(NodeLine.version(null))
    }

    @Test fun healthSaysOkOrHowManyAreNot() {
        assertNull(NodeLine.health(emptyMap()))
        assertEquals("health ok", NodeLine.health(mapOf("beeper" to "ok", "spine" to "ok")))
        assertEquals("1 not ok", NodeLine.health(mapOf("beeper" to "down", "spine" to "ok")))
        assertEquals("2 not ok", NodeLine.health(mapOf("a" to "x", "b" to "")))
    }

    @Test fun theLineKeepsWhatIsKnownAndEndsWithTheAddress() {
        assertEquals("reachable \u00b7 v1.0 \u00b7 health ok \u00b7 n.example", NodeLine.detail("reachable", "v1.0", "health ok", "n.example"))
        assertEquals("checking \u00b7 n.example", NodeLine.detail("checking", null, null, "n.example"))
    }
}
