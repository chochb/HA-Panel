package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ab 3.3.5rc1: devices der m3-pet-card (m3-cards 2.19, shared/pet-devices.ts). */
class M3PetDevicesTest {
    private fun st(state: String, vararg a: Pair<String, Any>) = M3PetDevices.St(state, JSONObject().apply { a.forEach { put(it.first, it.second) } })
    private fun e(dev: String?, cat: String? = null, hidden: Boolean = false) = M3PetDevices.Entry(dev, cat, hidden)

    @Test fun feederSorted() {
        val states = mapOf(
            "select.feeder_manual_feed" to st("1", "options" to JSONArray().put("1").put("2").put("")),
            "sensor.feeder_status" to st("normal"),
            "sensor.feeder_food_level" to st("40", "unit_of_measurement" to "%"),
            "sensor.feeder_times_dispensed" to st("3"),
            "sensor.feeder_total_dispensed" to st("40"),
            "sensor.feeder_planned_dispensed" to st("60"),
            "sensor.feeder_battery" to st("80", "device_class" to "battery", "unit_of_measurement" to "%"),
            "sensor.feeder_rssi" to st("-60"),
            "binary_sensor.feeder_food_low" to st("on"),
            "binary_sensor.feeder_door" to st("on"),
            "button.feeder_reset_desiccant" to st("unknown"),
            "camera.feeder" to st("idle"),
            "sensor.feeder_error" to st("no_error"),
            "sensor.feeder_hidden" to st("1"))
        val reg = states.keys.associateWith { e("dev1") }.toMutableMap()
        reg["sensor.feeder_hidden"] = e("dev1", hidden = true)
        val plan = M3PetDevices.plan(JSONObject().put("device", "dev1"), states::get, reg)
        assertEquals("feeder", plan.kind)
        assertEquals("camera.feeder", plan.camera)
        assertEquals("sensor.feeder_status", plan.status)
        assertEquals(listOf("binary_sensor.feeder_food_low"), plan.problems)
        assertEquals(listOf("sensor.feeder_food_level"), plan.levels)
        assertEquals("sensor.feeder_battery", plan.battery)
        assertEquals(listOf("sensor.feeder_times_dispensed", "sensor.feeder_total_dispensed"), plan.stats)
        assertEquals(1, plan.actions.size)
        assertEquals("feed_select", plan.actions[0].kind)
        assertEquals(listOf("1", "2"), plan.actions[0].options)
        assertEquals(false, plan.entities.contains("sensor.feeder_hidden"))
    }

    @Test fun litterBoxAndErrors() {
        val states = mapOf("vacuum.box_litter_box" to st("docked"), "sensor.box_waste_drawer" to st("80", "unit_of_measurement" to "%"),
            "sensor.box_error_code" to st("E3"), "button.box_clean_now" to st("unknown"), "script.box_visit" to st("off"))
        val reg = states.keys.associateWith { e("lr") }
        val plan = M3PetDevices.plan(JSONObject().put("device", "lr"), states::get, reg)
        assertEquals("litter_box", plan.kind)
        assertEquals("vacuum.box_litter_box", plan.status)
        assertEquals(listOf("sensor.box_error_code"), plan.problems)
        assertEquals(listOf("clean", "clean", "button"), plan.actions.map { it.kind })
        assertEquals("litter", M3PetDevices.tickTask(JSONObject(), plan.kind))
        assertNull(M3PetDevices.tickTask(JSONObject().put("tick_task", false), plan.kind))
        assertEquals("water", M3PetDevices.tickTask(JSONObject().put("tick_task", "water"), plan.kind))
    }

    @Test fun entitiesByHandAndExclude() {
        val states = mapOf("sensor.fountain_water_level" to st("55", "unit_of_measurement" to "%"), "sensor.fountain_filter_days_remaining" to st("12"),
            "switch.fountain_pump" to st("on"))
        val cfg = JSONObject().put("entities", JSONArray().put("sensor.fountain_water_level").put("switch.fountain_pump").put("sensor.missing"))
            .put("exclude", JSONArray().put("switch.fountain_pump")).put("stats", JSONArray().put("sensor.fountain_filter_days_remaining"))
        val plan = M3PetDevices.plan(cfg, states::get, null)
        assertEquals(listOf("sensor.fountain_water_level"), plan.entities)
        assertEquals("fountain", plan.kind)
        assertEquals(listOf("sensor.fountain_filter_days_remaining"), plan.stats)
        assertEquals("feeder", M3PetDevices.plan(JSONObject(cfg.toString()).put("kind", "feeder"), states::get, null).kind)
    }

    @Test fun configCategorySkipped() {
        val states = mapOf("button.feeder_feed" to st("unknown"), "button.feeder_light" to st("unknown"), "sensor.feeder_weight" to st("20"))
        val reg = mapOf("button.feeder_feed" to e("d"), "button.feeder_light" to e("d", "config"), "sensor.feeder_weight" to e("d", "config"))
        val plan = M3PetDevices.plan(JSONObject().put("device", "d"), states::get, reg)
        assertEquals(listOf("feed_button"), plan.actions.map { it.kind })
        assertEquals(emptyList<String>(), plan.stats)
    }

    @Test fun shortNames() {
        assertEquals("Food level", M3PetDevices.shortName("FRESH ELEMENT SOLO1 Food level", "FRESH ELEMENT SOLO1", "x"))
        assertEquals("Feeder", M3PetDevices.shortName("Feeder", "Feeder", "x"))
        assertEquals("x", M3PetDevices.shortName(null, "Feeder", "x"))
    }
}
