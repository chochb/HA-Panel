package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** custom:xiaomi-vacuum-map-card (#99): Vorlagen, Kalibrierung, Raumauswahl, Platzhalter und Presets wie das Original. */
class XiaomiVacuumMapCardTest {
    private val all = JSONObject(File("src/main/assets/xvmc-platforms.json").readText())
    private fun tr(k: String) = k
    private fun st(state: String, attrs: JSONObject = JSONObject()) = EntityState(state, attrs)

    // Beispiel aus #99 (gekürzt): Dreame, Kamera-Kalibrierung, zwei Presets per select-Bedingung
    private val cfg = JSONObject("""{"type":"custom:xiaomi-vacuum-map-card","preset_name":"EG","entity":"vacuum.p50",
        "map_source":{"camera":"camera.p50_map"},"calibration_source":{"camera":true},"vacuum_platform":"Tasshack/dreame-vacuum",
        "map_modes":[{"template":"vacuum_clean_segment","predefined_selections":[
          {"id":"1","icon":{"name":"mdi:home-outline","x":9375,"y":-425},"label":{"text":"Garten","x":9375,"y":-425,"offset_y":35},"outline":[[7400,-3500],[11750,-3500],[11750,3250],[7400,3250]]},
          {"id":"3","outline":[[-1100,2150],[450,2150],[450,3700],[-1100,3700]]}]},
          {"template":"vacuum_clean_zone"},{"template":"vacuum_goto"}],
        "map_locked":true,"conditions":[{"entity":"select.p50_map","value":"EG"}],
        "additional_presets":[{"preset_name":"DG","entity":"vacuum.p50","map_source":{"camera":"camera.p50_map"},"calibration_source":{"camera":true},
          "vacuum_platform":"Tasshack/dreame-vacuum","map_modes":[{"template":"vacuum_clean_segment","predefined_selections":[{"id":"7","outline":[[0,0],[1,0],[1,1]]}]}],
          "conditions":[{"entity":"select.p50_map","value":"DG"}]}]}""")

    @Test fun allPlatformTemplatesLoaded() {
        assertEquals(20, all.length())
        for (k in all.keys()) assertNotNull(k, all.getJSONObject(k).optJSONObject("map_modes"))
        assertEquals("Xiaomi Miio", Xvmc.platformName(null))
        assertEquals("Xiaomi Miio", Xvmc.platformName("default"))
    }

    @Test fun modesFromTemplates() {
        val m = Xvmc.modes(cfg, all, ::tr)
        assertEquals(3, m.size)
        assertEquals("ROOM", m[0].selection)
        assertEquals("map_mode.vacuum_clean_segment", m[0].name)
        assertEquals("EXTERNAL", m[0].repeatsType)
        assertEquals(3, m[0].maxRepeats)
        assertTrue(m[0].supported)
        assertTrue(m[1].supported)    // Zone seit Stufe 2 (3.4.10b3)
        // ohne map_modes: default_templates der Plattform (Dreame: Zone, Punkt, Hinfahren)
        val d = Xvmc.modes(JSONObject().put("vacuum_platform", "Tasshack/dreame-vacuum"), all, ::tr)
        assertEquals(listOf("MANUAL_RECTANGLE", "MANUAL_POINT", "MANUAL_POINT"), d.map { it.selection })
        // leere map_modes = keine Modi
        assertEquals(0, Xvmc.modes(JSONObject().put("map_modes", JSONArray()), all, ::tr).size)
    }

    @Test fun dreameRoomServiceCall() {
        val m = Xvmc.modes(cfg, all, ::tr)[0]
        val sel = Xvmc.roomSelection(listOf("1", "3"), m, 2)
        assertEquals("""["1","3"]""", sel.toString())
        val c = Xvmc.serviceCall(m, "vacuum.p50", sel, 2, emptyMap())!!
        assertEquals("dreame_vacuum", c.domain); assertEquals("vacuum_clean_segment", c.service)
        assertEquals("""["1","3"]""", c.data!!.getJSONArray("segments").toString())
        assertEquals(2, c.data.getInt("repeats"))
        assertEquals("vacuum.p50", c.data.getString("entity_id"))
    }

    @Test fun xiaomiMiioRepeatAndNumberIds() {
        val m = Xvmc.modes(JSONObject().put("map_modes", JSONArray().put(JSONObject().put("template", "vacuum_clean_segment"))), all, ::tr)[0]
        assertEquals("REPEAT", m.repeatsType); assertEquals("number", m.idType)
        val sel = Xvmc.roomSelection(listOf("16", 17), m, 2)
        assertEquals("[16,17,16,17]", sel.toString())
        val c = Xvmc.serviceCall(m, "vacuum.x", sel, 2, emptyMap())!!
        assertEquals("xiaomi_miio", c.domain)
        assertEquals("[16,17,16,17]", c.data!!.getJSONArray("segments").toString())
    }

    @Test fun deebotUnwrappedAndValetudoStringTemplate() {
        val deebot = Xvmc.modes(JSONObject().put("vacuum_platform", "DeebotUniverse/Deebot-4-Home-Assistant")
            .put("map_modes", JSONArray().put(JSONObject().put("template", "vacuum_clean_segment"))), all, ::tr)[0]
        val c = Xvmc.serviceCall(deebot, "vacuum.d", Xvmc.roomSelection(listOf(1, 4), deebot, 1), 1, emptyMap())!!
        assertEquals("1,4", c.data!!.getJSONObject("params").getString("rooms"))
        val val_ = Xvmc.modes(JSONObject().put("vacuum_platform", "Hypfer/Valetudo")
            .put("map_modes", JSONArray().put(JSONObject().put("template", "vacuum_clean_segment"))), all, ::tr)[0]
        val v = Xvmc.serviceCall(val_, "vacuum.v", Xvmc.roomSelection(listOf("2"), val_, 3), 3, mapOf("topic" to "valetudo/robot"))!!
        assertEquals("valetudo/robot/MapSegmentationCapability/clean/set", v.data!!.getString("topic"))
        assertEquals("""{"segment_ids": ["2"], "iterations": 3, "customOrder": true}""", v.data.getString("payload"))
    }

    @Test fun placeholders() {
        val vars = mapOf("a" to 3, "list" to JSONArray("[1,2]"), "d" to 2.0)
        assertEquals(3, Xvmc.replaced("[[a]]", vars))
        assertEquals("x3-[1,2]-2", Xvmc.replaced("x[[a]]-[[list]]-[[d]]", vars))
        assertEquals(JSONArray("[1,2,3]").toString(), Xvmc.replaced("[1,2,[[a]]]|[[jsonify]]", vars).toString())
        assertEquals("[[unknown]]", Xvmc.replaced("[[unknown]]", vars))
    }

    @Test fun affineCalibration() {
        // Karte = Sauger / 50 + 400 (y gespiegelt) – wie Xiaomi Cloud Map Extractor
        val pts = JSONArray("""[{"vacuum":{"x":25500,"y":25500},"map":{"x":400,"y":400}},{"vacuum":{"x":26500,"y":25500},"map":{"x":420,"y":400}},{"vacuum":{"x":25500,"y":26500},"map":{"x":400,"y":380}}]""")
        val c = Xvmc.Converter.of(pts)!!
        val m = c.vacuumToMap(27500.0, 24500.0)
        assertEquals(440.0, m[0], 1e-6); assertEquals(420.0, m[1], 1e-6)
        val v = c.mapToVacuum(440.0, 420.0)
        assertEquals(27500.0, v[0], 1e-6); assertEquals(24500.0, v[1], 1e-6)
    }

    @Test fun perspectiveCalibration() {
        val pts = JSONArray("""[{"vacuum":{"x":0,"y":0},"map":{"x":10,"y":10}},{"vacuum":{"x":100,"y":0},"map":{"x":110,"y":20}},
            {"vacuum":{"x":100,"y":100},"map":{"x":100,"y":120}},{"vacuum":{"x":0,"y":100},"map":{"x":5,"y":105}}]""")
        val c = Xvmc.Converter.of(pts)!!
        for (i in 0 until 4) {
            val p = pts.getJSONObject(i)
            val m = c.vacuumToMap(p.getJSONObject("vacuum").getDouble("x"), p.getJSONObject("vacuum").getDouble("y"))
            assertEquals(p.getJSONObject("map").getDouble("x"), m[0], 1e-6); assertEquals(p.getJSONObject("map").getDouble("y"), m[1], 1e-6)
        }
        assertNull(Xvmc.Converter.of(JSONArray("[]")))
    }

    @Test fun calibrationSources() {
        val cal = JSONArray("""[{"vacuum":{"x":0,"y":0},"map":{"x":0,"y":0}},{"vacuum":{"x":1,"y":0},"map":{"x":2,"y":0}},{"vacuum":{"x":0,"y":1},"map":{"x":0,"y":2}}]""")
        val states = mapOf("camera.p50_map" to st("idle", JSONObject().put("calibration_points", cal)), "sensor.cal" to st(cal.toString()))
        assertEquals(cal.toString(), Xvmc.calibrationPoints(cfg, all) { states[it] }.toString())
        assertEquals(cal.toString(), Xvmc.calibrationPoints(JSONObject().put("calibration_source", JSONObject().put("entity", "sensor.cal")), all) { states[it] }.toString())
        assertEquals(3, Xvmc.calibrationPoints(JSONObject().put("calibration_source", JSONObject().put("identity", true)), all) { null }!!.length())
        assertNull(Xvmc.calibrationPoints(cfg, all) { null })
        // Plattform mit Standardkalibrierung (Roomba)
        assertNotNull(Xvmc.calibrationPoints(JSONObject().put("vacuum_platform", "Roomba"), all) { null })
    }

    @Test fun presetsByCondition() {
        val ps = Xvmc.presets(cfg)
        assertEquals(2, ps.size)
        val eg = mapOf("select.p50_map" to st("EG"))
        val dg = mapOf("select.p50_map" to st("DG"))
        assertTrue(Xvmc.conditionsMet(ps[0], emptyMap()) { eg[it] })
        assertFalse(Xvmc.conditionsMet(ps[1], emptyMap()) { eg[it] })
        assertTrue(Xvmc.conditionsMet(ps[1], emptyMap()) { dg[it] })
        assertTrue(Xvmc.conditionMet(JSONObject().put("internal_variable", "mode").put("value_not", "turbo"), mapOf("mode" to "eco")) { null })
        assertEquals(setOf("vacuum.p50", "camera.p50_map", "select.p50_map"), Xvmc.watched(cfg))
    }

    @Test fun imageKeyFollowsAttributes() {
        val a = JSONObject().put("entity_picture", "/api/camera_proxy/camera.map?token=1").put("rooms", JSONObject().put("1", "EG"))
        val k1 = Xvmc.imageKey("/api/camera_proxy/camera.map?token=1", a)
        assertEquals(k1, Xvmc.imageKey("/api/camera_proxy/camera.map?token=1", JSONObject(a.toString())))
        a.put("rooms", JSONObject().put("1", "DG"))
        assertNotEquals(k1, Xvmc.imageKey("/api/camera_proxy/camera.map?token=1", a))
    }

    // #99 (3.4.10b2): map_locked: true zeigte das offene Schloss, bis man zweimal tippte – setPreset muss das Overlay nachziehen
    @Test fun setPresetSyncsLockOverlay() {
        val src = File("src/main/java/io/github/chochb/hapanel/karten/hacs/XiaomiVacuumMapCard.kt").readText()
        val body = src.substringAfter("private fun setPreset(").substringBefore("private fun setMode(")
        val lock = body.indexOf("locked = preset().optBoolean(\"map_locked\"")
        assertTrue(lock >= 0)
        assertTrue(body.indexOf("stage.syncOverlay()") > lock)
    }

    private fun dreameMode(tpl: String): Xvmc.Mode {
        val all = JSONObject(File("src/main/assets/xvmc-platforms.json").readText())
        val pf = all.getJSONObject("Tasshack/dreame-vacuum").getJSONObject("map_modes").getJSONObject("templates")
        return Xvmc.mode(JSONObject().put("template", tpl), pf.getJSONObject(tpl), ::tr)
    }

    @Test fun stage2ModesSupported() {
        val all = JSONObject(File("src/main/assets/xvmc-platforms.json").readText())
        val modes = Xvmc.modes(JSONObject().put("vacuum_platform", "Tasshack/dreame-vacuum"), all, ::tr)
        assertEquals(listOf("MANUAL_RECTANGLE", "MANUAL_POINT", "MANUAL_POINT"), modes.map { it.selection })
        assertTrue(modes.all { it.supported })
        assertFalse(dreameMode("vacuum_follow_path").supported)
    }

    @Test fun manualZoneServiceCall() {
        val m = dreameMode("vacuum_clean_zone")
        val sel = Xvmc.zoneSelection(listOf(doubleArrayOf(1000.0, -500.0, 200.0, 300.0)), m, 2)
        assertEquals("[[200,-500,1000,300]]", sel.toString())
        val call = Xvmc.serviceCall(m, "vacuum.p50", sel, 2, emptyMap())!!
        assertEquals("dreame_vacuum.vacuum_clean_zone", call.domain + "." + call.service)
        assertEquals("[[200,-500,1000,300]]", call.data!!.get("zone").toString())
        assertEquals(2, call.data!!.get("repeats"))
    }

    @Test fun gotoUsesPointXY() {
        val m = dreameMode("vacuum_goto")
        val sel = Xvmc.pointSelection(Xvmc.round(doubleArrayOf(1234.4, -56.6), m), m, 1)
        assertEquals("[1234,-57]", sel.toString())
        val call = Xvmc.serviceCall(m, "vacuum.p50", sel, 1, emptyMap())!!
        assertEquals(1234L, call.data!!.get("x"))
        assertEquals(-57L, call.data!!.get("y"))
        assertEquals("[]", Xvmc.pointSelection(null, m, 1).toString())
    }

    @Test fun internalAndRepeatRepeats() {
        val internal = Xvmc.mode(JSONObject().put("selection_type", "MANUAL_RECTANGLE").put("repeats_type", "INTERNAL"), null, ::tr)
        assertEquals("[[0,0,10,10,3]]", Xvmc.zoneSelection(listOf(doubleArrayOf(0.0, 0.0, 10.0, 10.0)), internal, 3).toString())
        val rep = Xvmc.mode(JSONObject().put("selection_type", "MANUAL_POINT").put("repeats_type", "REPEAT"), null, ::tr)
        assertEquals("[1,2,1,2]", Xvmc.pointSelection(doubleArrayOf(1.0, 2.0), rep, 2).toString())
    }

    @Test fun dimensionsAndRounding() {
        val m = Xvmc.mode(JSONObject().put("selection_type", "MANUAL_RECTANGLE").put("coordinates_rounding", false), null, ::tr)
        assertEquals(1.5, Xvmc.round(doubleArrayOf(1.5, 2.0), m)[0], 0.0)
        assertEquals("1.2m x 3.5m", Xvmc.dimensions(doubleArrayOf(0.0, 0.0, 1234.0, 3456.0), m, "m"))
        val off = Xvmc.mode(JSONObject().put("selection_type", "MANUAL_RECTANGLE").put("coordinates_to_meters_divider", -1), null, ::tr)
        assertEquals("", Xvmc.dimensions(doubleArrayOf(0.0, 0.0, 1.0, 1.0), off, "m"))
    }

    @Test fun predefinedZonesAndPoints() {
        val zm = Xvmc.mode(JSONObject("""{"selection_type":"PREDEFINED_RECTANGLE","predefined_selections":[
            {"zones":[[0,0,10,10],[20,20,30,30]],"icon":{"x":5,"y":5,"name":"mdi:sofa"},"label":{"text":"Sofa","x":5,"y":5}},
            {"zones":"sensor.zones.attributes.list"}]}"""), null, ::tr)
        val zs = Xvmc.predefinedZones(zm) { id -> if (id == "sensor.zones") st("x", JSONObject().put("list", JSONArray("[[100,100,200,300]]"))) else null }
        assertEquals(2, zs.size)
        assertEquals("mdi:broom", zs[0].icon!!.getString("name"))
        assertEquals(150.0, zs[0].icon!!.getDouble("x"), 0.0)
        assertEquals(2, zs[1].zones.size)
        assertEquals("[[0,0,10,10],[20,20,30,30]]", Xvmc.zoneSelection(zs[1].zones, zm, 1).toString())
        val pm = Xvmc.mode(JSONObject("""{"selection_type":"PREDEFINED_POINT","predefined_selections":[{"position":[25,-5]},{"position":"sensor.pts"}]}"""), null, ::tr)
        val ps = Xvmc.predefinedPoints(pm) { id -> if (id == "sensor.pts") st("[[1,2],[3,4]]") else null }
        assertEquals(3, ps.size)
        assertEquals("mdi:map-marker", ps[2].icon!!.getString("name"))
        assertEquals("[25,-5]", Xvmc.pointSelection(ps[2].position, pm, 1).toString())
    }
}
