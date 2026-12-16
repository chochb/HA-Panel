package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ab 3.3.4b4: card_mod-Bild an den Einträgen der m3-nav-card (Trenner vor dem letzten Eintrag). */
class M3NavItemStyleTest {
    private val css = ".item:last-child { background-image: linear-gradient(var(--divider-color, rgba(127,127,127,.6)), var(--divider-color, rgba(127,127,127,.6))); " +
        "background-size: 1px 60%; background-position: left center; background-repeat: no-repeat; }\n"

    @Test fun onlyLastItem() {
        assertTrue(M3NavItemStyle.declsFor(css, 0, 6).isEmpty())
        val d = M3NavItemStyle.declsFor(css, 5, 6)
        assertEquals("1px 60%", d["background-size"])
        val l = M3NavItemStyle.layer(d)!!
        assertEquals(listOf("var(--divider-color, rgba(127,127,127,.6))", "var(--divider-color, rgba(127,127,127,.6))"), l.colors)
        assertEquals("left center", l.position)
        assertEquals("no-repeat", l.repeat)
    }

    @Test fun nthChildAndBase() {
        val c = ".item { background-size: 2px } .item:nth-child(2) { background-image: linear-gradient(to right, red 10%, blue) }"
        assertTrue(M3NavItemStyle.declsFor(c, 0, 3).let { it["background-size"] == "2px" && it["background-image"] == null })
        val l = M3NavItemStyle.layer(M3NavItemStyle.declsFor(c, 1, 3))!!
        assertTrue(l.horizontal)
        assertEquals(listOf("red", "blue"), l.colors)
        assertNull(M3NavItemStyle.layer(mapOf("background-image" to "url(/local/x.png)")))
    }

    @Test fun sizeAndPosition() {
        assertEquals(2f, M3NavItemStyle.length("1px", 50f, 2f), 0.001f)
        assertEquals(30f, M3NavItemStyle.length("60%", 50f, 2f), 0.001f)
        assertEquals(50f, M3NavItemStyle.length("auto", 50f, 2f), 0.001f)
        // links, senkrecht mittig: (100−2)… x = 0, y = (50−30)/2
        assertEquals(0f to 10f, M3NavItemStyle.offset("left center", 100f, 50f, 2f, 30f, 2f))
        assertEquals(98f to 10f, M3NavItemStyle.offset("right", 100f, 50f, 2f, 30f, 2f))
        assertEquals(0f to 0f, M3NavItemStyle.offset(null, 100f, 50f, 2f, 30f, 2f))
    }
}
