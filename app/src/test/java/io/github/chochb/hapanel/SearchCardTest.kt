package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Test

/** custom:search-card: matching like postlund/search-card _performSearch. */
class SearchCardTest {
    private val items = listOf(
        "light.kitchen" to "Kitchen ceiling",
        "switch.kitchen_fan" to "Fan",
        "sensor.temp_living" to "Living room temperature",
        "automation.kitchen_lights" to "Kitchen lights at dusk",
    )

    private fun s(text: String, inc: Set<String>? = null, exc: Set<String> = emptySet()) = SearchCard.search(items, text, inc, exc)

    @Test fun emptyTextFindsNothing() = assertEquals(emptyList<String>(), s(""))
    @Test fun matchesIdAndFriendlyNameIgnoringCase() {
        assertEquals(listOf("light.kitchen", "switch.kitchen_fan", "automation.kitchen_lights"), s("KITCHEN"))
        assertEquals(listOf("sensor.temp_living"), s("living room"))
    }
    @Test fun regex() = assertEquals(listOf("light.kitchen"), s("^light\\."))
    @Test fun invalidRegexFindsNothing() = assertEquals(emptyList<String>(), s("kitchen("))
    @Test fun includedDomainsWin() = assertEquals(listOf("light.kitchen"), s("kitchen", inc = setOf("light"), exc = setOf("light")))
    @Test fun excludedDomains() = assertEquals(listOf("light.kitchen", "switch.kitchen_fan"), s("kitchen", exc = setOf("automation")))
}
