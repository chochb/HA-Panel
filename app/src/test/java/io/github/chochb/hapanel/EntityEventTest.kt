package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntityEventTest {
    private fun ev(s: String) = EntityEvent.parse(JSONObject(s))

    @Test fun zerlegtAlleTeile() {
        val e = ev("""{"a":{"light.a":{"s":"on","a":{"brightness":5},"lc":1.0}},"c":{"light.b":{"+":{"s":"off"}}},"r":["light.c"]}""")
        assertEquals(setOf("light.a"), e.adds.keys); assertEquals("on", e.adds["light.a"]!!.state)
        assertEquals(setOf("light.b"), e.changes.keys)
        assertEquals(listOf("light.c"), e.removes)
    }

    @Test fun leeresEreignis() {
        val e = ev("{}")
        assertTrue(e.adds.isEmpty()); assertTrue(e.changes.isEmpty()); assertTrue(e.removes.isEmpty())
        assertTrue(e.applyTo(HashMap()).isEmpty())
    }

    @Test fun anwendenAddChangeRemove() {
        val states = HashMap<String, EntityState>()
        ev("""{"a":{"light.a":{"s":"off","a":{"friendly_name":"A"}},"light.b":{"s":"on"}}}""").applyTo(states)
        val ch = ev("""{"c":{"light.a":{"+":{"s":"on","lc":9.0,"a":{"brightness":100}}}},"r":["light.b"]}""").applyTo(states)
        assertEquals(setOf("light.a", "light.b"), ch)
        assertEquals("on", states["light.a"]!!.state); assertEquals(9.0, states["light.a"]!!.lc, 0.0)
        assertEquals(100, states["light.a"]!!.attrs.getInt("brightness")); assertEquals("A", states["light.a"]!!.attrs.getString("friendly_name"))
        assertNull(states["light.b"])
    }

    @Test fun aenderungUnbekannterEntitaetIgnoriert() {
        val states = HashMap<String, EntityState>()
        val ch = ev("""{"c":{"sensor.x":{"+":{"s":"1"}}}}""").applyTo(states)
        assertTrue(ch.isEmpty()); assertFalse(states.containsKey("sensor.x"))
    }

    @Test fun addErsetztVorhandene() {
        val states = hashMapOf("sensor.t" to EntityState("20", JSONObject("""{"unit":"°C"}""")))
        ev("""{"a":{"sensor.t":{"s":"21"}}}""").applyTo(states)
        assertEquals("21", states["sensor.t"]!!.state); assertFalse(states["sensor.t"]!!.attrs.has("unit"))
    }

    @Test fun kaputteTeileUebersprungen() {
        val e = ev("""{"a":{"x.y":"kein Objekt"},"c":{"x.z":5},"r":["",null]}""")
        assertTrue(e.adds.isEmpty()); assertTrue(e.changes.isEmpty()); assertTrue(e.removes.isEmpty())
    }

    @Test fun attributEntfernen() {
        val states = hashMapOf("light.a" to EntityState("on", JSONObject("""{"color_mode":"hs","b":1}""")))
        ev("""{"c":{"light.a":{"-":{"a":["color_mode"]}}}}""").applyTo(states)
        assertFalse(states["light.a"]!!.attrs.has("color_mode")); assertEquals(1, states["light.a"]!!.attrs.getInt("b"))
    }
}
