package app.egpt.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceChoiceTest {
    private fun v(name: String, lang: String, country: String = "", net: Boolean = false, installed: Boolean = true) =
        VoiceOption(name, lang, country, net, installed)

    @Test fun onlyInstalledOfflineVoicesOfTheLanguage() {
        val all = listOf(
            v("es-mx-x-b", "es", "MX"), v("es-es-x-a", "es", "ES"), v("es-us-net", "es", "US", net = true),
            v("es-ar-x-c", "es", "AR", installed = false), v("en-us-x-d", "en", "US")
        )
        assertEquals(listOf("es-es-x-a", "es-mx-x-b"), VoiceChoice.offered(all, "es").map { it.name })
        assertEquals(listOf("en-us-x-d"), VoiceChoice.offered(all, "en").map { it.name })
        assertEquals(emptyList<VoiceOption>(), VoiceChoice.offered(all, "fr"))
    }

    @Test fun sortedByRegionThenName() {
        val all = listOf(v("b", "en", "US"), v("a", "en", "US"), v("z", "en", "GB"))
        assertEquals(listOf("z", "a", "b"), VoiceChoice.offered(all, "en").map { it.name })
    }

    @Test fun savedChoiceCountsOnlyWhileTheEngineOffersIt() {
        val offered = listOf(v("a", "es"), v("b", "es"))
        assertEquals("b", VoiceChoice.current(offered, "b")?.name)
        assertNull(VoiceChoice.current(offered, "gone"))
        assertNull(VoiceChoice.current(offered, null))
    }

    @Test fun labelNamesTheRegion() {
        assertEquals("Mexico \u00b7 es-mx-x-b", VoiceChoice.label(v("es-mx-x-b", "es", "MX")))
        assertEquals("es-x-c", VoiceChoice.label(v("es-x-c", "es")))
    }
}
