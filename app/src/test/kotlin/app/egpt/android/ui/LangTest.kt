package app.egpt.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LangTest {
    @Test fun anExplicitChoiceWinsOverThePhone() {
        assertEquals("es", Lang.resolve("es", "en"))
        assertEquals("en", Lang.resolve("en", "es"))
        assertEquals("en", Lang.resolve("en", "fr"))
    }

    @Test fun automaticFollowsThePhone() {
        assertEquals("es", Lang.resolve("", "es"))
        assertEquals("es", Lang.resolve("", "es-ES"))
        assertEquals("en", Lang.resolve("", "en"))
        assertEquals("en", Lang.resolve("", "en-US"))
        assertEquals("en", Lang.resolve("", "fr"))
        assertEquals("en", Lang.resolve("", "fr-FR"))
    }

    @Test fun anythingUnknownIsAutomaticAndEmptyPhoneIsEnglish() {
        assertEquals("es", Lang.resolve("de", "es"))
        assertEquals("en", Lang.resolve("", ""))
    }
}
