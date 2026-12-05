package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LuxeConfigTest {
    private fun parse(s: String) = LuxeConfig.parse(JSONObject(s))
    @Test fun defaultsAndDashboardScope() {
        assertEquals("classic", parse("{}").mode)
        val cfg = parse("""{"version":1,"mode":"luxe","dashboard":"wall","rooms":{"kitchen":{"light":"light.main","shortcuts":["switch.fan"],"tiles":[{"entity":"weather.home"}]}}}""")
        assertNotNull(cfg.room(JSONObject("""{"path":"kitchen"}"""), "wall"))
        assertNull(cfg.room(JSONObject("""{"path":"kitchen"}"""), "other"))
        assertNull(cfg.room(JSONObject("""{"path":"bedroom"}"""), "wall"))
        assertEquals(setOf("light.main", "switch.fan", "weather.home", "sun.sun"), cfg.entities())
    }
    @Test fun preloadKeepsThreeRoomsWarmWithoutSettingsOrClassicPages() {
        val cfg = parse("""{"mode":"luxe","dashboard":"wall","rooms":{"a":{},"b":{},"c":{}}}""")
        val views = org.json.JSONArray("""[{"path":"a"},{"path":"b"},{"path":"c"},{"path":"classic"}]""")
        for (current in 0..2) {
            assertEquals((0..2).toSet() - current, cfg.preloadNeighbours(views, current, "wall") { true }!!.toSet())
        }
        assertNull(cfg.preloadNeighbours(views, -1, "wall") { true })
        assertNull(cfg.preloadNeighbours(views, 3, "wall") { true })
        assertNull(cfg.preloadNeighbours(views, 0, "other") { true })
        assertNull(LuxeConfig().preloadNeighbours(views, 0, "wall") { true })
    }
    @Test fun preloadIsBoundedAndRespectsHiddenViewsAndSubviews() {
        val cfg = parse("""{"mode":"luxe","rooms":{"a":{},"b":{},"c":{},"d":{},"e":{}}}""")
        val views = org.json.JSONArray("""[{"path":"a"},{"path":"b"},{"path":"c"},{"path":"d"},{"path":"e"}]""")
        assertEquals(listOf(1, 3), cfg.preloadNeighbours(views, 2, "wall") { true })
        views.getJSONObject(1).put("subview", true)
        assertEquals(listOf(0, 4), cfg.preloadNeighbours(views, 2, "wall") { it.optString("path") != "d" })
        assertNull(cfg.preloadNeighbours(views, 1, "wall") { true })
    }
    @Test fun rejectsMalformedDataWithoutSilentlyDroppingItems() {
        val invalid = listOf(
            """{"version":"1"}""", """{"version":true}""", """{"rooms":[]}""", """{"mode":"unknown"}""", """{"bogus":1}""",
            """{"rooms":{"room":{"shortcuts":[12]}}}""", """{"rooms":{"room":{"tiles":[null]}}}""",
            """{"rooms":{"room":{"image":123}}}""", """{"rooms":{"room":{"tiles":[{"entity":"light.a","brightness":"true"}]}}}""",
            """{"rooms":{"room":{"tiles":[{"entity":"bad"}]}}}""", """{"rooms":{"room":{"light":false}}}"""
        )
        invalid.forEach { value -> assertThrows(value, Exception::class.java) { parse(value) } }
        val tooMany = JSONObject().put("rooms", JSONObject().put("room", JSONObject().put("shortcuts", org.json.JSONArray(List(5) { "light.a" }))))
        assertThrows(Exception::class.java) { LuxeConfig.parse(tooMany) }
    }
    @Test fun imageUrlsAndStatePrecedence() {
        listOf("/local/room.webp", "https://example.org/room.webp", "").forEach { assertTrue(LuxeConfig.imageUrl(it)) }
        listOf("//evil.example/image", "javascript:alert(1)", "file:///etc/passwd", "https://user:pass@example.org/a", "/local/\\a", "https://example.org/\n").forEach { assertFalse(it, LuxeConfig.imageUrl(it)) }
        val room = JSONObject("""{"image":"day","image_on":"on","image_night":"night"}""")
        assertEquals("on", LuxeConfig.artwork(room, true, true))
        assertEquals("night", LuxeConfig.artwork(room, false, true))
        assertEquals("day", LuxeConfig.artwork(room, false, false))
        room.remove("image_on")
        assertEquals("day", LuxeConfig.artwork(room, true, true))
    }
    @Test fun derivedTilesRetainOrderAndActionsButDoNotExposeConditionalControls() {
        val view = JSONObject("""{"sections":[{"cards":[{"entity":"light.a","tap_action":{"action":"more-info"},"double_tap_action":{"action":"toggle"}},{"entities":["sensor.b",{"entity":"light.a"}]},{"type":"conditional","conditions":[],"cards":[{"entity":"lock.secret"}]}]}]}""")
        val tiles = LuxeConfig.tiles(view, JSONObject())
        assertEquals(listOf("light.a", "sensor.b"), tiles.map { it.getString("entity") })
        assertEquals("toggle", tiles[0].getJSONObject("double_tap_action").getString("action"))
        assertTrue(LuxeConfig.tiles(view, JSONObject("""{"tiles":[]}""")).isEmpty())
    }
}
