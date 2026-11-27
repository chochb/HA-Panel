package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class EntityStateTest {
    @Test fun ausKomprimiertemFormat() {
        val s = EntityState.fromCompressed(JSONObject("""{"s":"on","a":{"brightness":10},"lc":1700000000.5}"""))
        assertEquals("on", s.state); assertEquals(10, s.attrs.getInt("brightness")); assertEquals(1700000000.5, s.lc, 0.0)
    }

    @Test fun fehlendeAttributeSindLeer() = assertEquals(0, EntityState.fromCompressed(JSONObject("""{"s":"off"}""")).attrs.length())

    @Test fun diffPlusUndMinus() {
        val s = EntityState("off", JSONObject("""{"brightness":10,"color_mode":"hs","friendly_name":"Flur"}"""), 1.0)
        s.applyDiff(JSONObject("""{"+":{"s":"on","lc":2.0,"a":{"brightness":200}},"-":{"a":["color_mode"]}}"""))
        assertEquals("on", s.state); assertEquals(2.0, s.lc, 0.0)
        assertEquals(200, s.attrs.getInt("brightness"))
        assertFalse(s.attrs.has("color_mode"))
        assertEquals("Flur", s.attrs.getString("friendly_name"))
    }

    @Test fun diffNurAttributLaesstZustand() {
        val s = EntityState("on", JSONObject(), 5.0)
        s.applyDiff(JSONObject("""{"+":{"a":{"x":1}}}"""))
        assertEquals("on", s.state); assertEquals(5.0, s.lc, 0.0)
    }

    @Test fun kopieIstUnabhaengig() {
        val s = EntityState("on", JSONObject("""{"a":1}"""))
        val c = s.copy(); c.attrs.put("a", 2); c.state = "off"
        assertEquals(1, s.attrs.getInt("a")); assertEquals("on", s.state)
    }
}
