package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ab 3.3.8b5 (HA-Panel#74): Rest von M3 Cards 2.20 – Logik wie shared/dynamic-prices.ts, plants.ts, untracked-power.ts, room-categories.ts. */
class M3Cards220Test {
    private val H = M3DynamicPrices.HOUR

    @Test fun parsesNordPoolNumbersOverTheDay() {
        val s = M3DynamicPrices.parseList(JSONArray((0 until 24).map { it / 100.0 }), 0L)
        assertEquals(24, s.size)
        assertEquals(H, s[1].start); assertEquals(2 * H, s[1].end); assertEquals(0.01, s[1].price, 1e-9)
    }

    @Test fun parsesObjectsWithOwnKeysAndFillsEnds() {
        val l = JSONArray("""[{"startsAt": 7200, "total": "0.3"}, {"startsAt": 0, "total": 0.1}, {"startsAt": 3600, "total": 0.2}, {"startsAt": 10800, "x": 1}]""")
        val s = M3DynamicPrices.parseList(l, 0L)
        assertEquals(listOf(0L, 3_600_000L, 7_200_000L), s.map { it.start })
        assertEquals(3_600_000L, s[0].end); assertEquals(10_800_000L, s[2].end)
        val own = M3DynamicPrices.parseList(JSONArray("""[{"t": 0, "p": 5}]"""), 0L, priceKey = "p", startKey = "t")
        assertEquals(5.0, own.single().price, 1e-9)
    }

    @Test fun findsPricesInServiceResponse() {
        val r = JSONObject("""{"prices": {"home": [{"start_time": 0, "price": 0.25}, {"start_time": 3600, "price": 0.3}]}}""")
        assertEquals(2, M3DynamicPrices.fromResponse(r, 0L).size)
    }

    @Test fun levelsWindowsAndRuns() {
        val r = M3DynamicPrices.Rule(false)
        assertEquals("negative", M3DynamicPrices.level(-1.0, 10.0, r))
        assertEquals("cheap", M3DynamicPrices.level(8.9, 10.0, r))
        assertEquals("average", M3DynamicPrices.level(10.5, 10.0, r))
        assertEquals("expensive", M3DynamicPrices.level(11.0, 10.0, r))
        val fx = M3DynamicPrices.Rule(true, cheapBelow = 5.0, expensiveAbove = 20.0)
        assertEquals("cheap", M3DynamicPrices.level(5.0, null, fx)); assertEquals("average", M3DynamicPrices.level(10.0, null, fx))
        val prices = listOf(5.0, 4.0, 1.0, 2.0, 3.0, 9.0, 8.0, 7.0)
        val s = prices.mapIndexed { i, p -> M3DynamicPrices.Slot(i * H, (i + 1) * H, p) }
        val w = M3DynamicPrices.bestWindow(s, 2.0, 0L)!!
        assertEquals(2, w.index); assertEquals(1.5, w.average, 1e-9)
        assertEquals(5, M3DynamicPrices.bestWindow(s, 2.0, 0L, cheapest = false)!!.index)
        // nur Slots ab from: ab 4 h nicht mehr 2..3
        assertEquals(3, M3DynamicPrices.bestWindow(s, 2.0, 4 * H - 1)!!.index)
        val lv = listOf("a", "a", "b")
        assertEquals(2 * H, M3DynamicPrices.levelRunEnd(s.take(3), lv, 0))
        assertNull(M3DynamicPrices.levelRunEnd(s.take(3), lv, 2))
    }

    @Test fun unitsAndDecimals() {
        assertEquals(100.0 to "ct", M3DynamicPrices.displayUnit("EUR/kWh", null, null))
        assertEquals(1.0 to "SEK", M3DynamicPrices.displayUnit("SEK/kWh", null, null))
        val mwh = listOf(M3DynamicPrices.Slot(0, H, 95.0))
        assertEquals(0.1 to "ct", M3DynamicPrices.displayUnit(null, null, null, mwh))
        assertEquals(2.0 to "x", M3DynamicPrices.displayUnit("EUR/kWh", 2.0, "x"))
        assertEquals(1, M3DynamicPrices.defaultDecimals(listOf(M3DynamicPrices.Slot(0, H, 0.25)), 100.0))
        assertEquals(3, M3DynamicPrices.defaultDecimals(listOf(M3DynamicPrices.Slot(0, H, 0.25)), 1.0))
    }

    @Test fun quarterHoursToHours() {
        val q = (0 until 8).map { M3DynamicPrices.Slot(it * 900_000L, (it + 1) * 900_000L, it.toDouble()) }
        assertTrue(M3DynamicPrices.isSubHourly(q))
        val h = M3DynamicPrices.toHourly(q)
        assertEquals(2, h.size); assertEquals(1.5, h[0].price, 1e-9); assertEquals(5.5, h[1].price, 1e-9)
    }

    @Test fun plantLogic() {
        assertEquals(42.0, M3PlantCard.moistureOf("sensor.m", "42", null)!!, 1e-9)
        assertEquals(17.0, M3PlantCard.moistureOf("plant.x", "problem", JSONObject("""{"moisture": 17}"""))!!, 1e-9)
        assertNull(M3PlantCard.moistureOf("sensor.m", "unavailable", null))
        // trocken seit dem letzten Unterschreiten
        val rows = listOf("40" to 100.0, "25" to 200.0, "20" to 300.0, null to 350.0)
        assertEquals(200_000L, M3PlantCard.drySince(rows, 30.0, 0L))
        assertEquals(5L, M3PlantCard.drySince(listOf("10" to null), 30.0, 5L))
        val day = 86_400_000L
        assertEquals("overdue", M3PlantCard.state(10.0, 30.0, null, 0L, day, day))
        assertEquals("dry", M3PlantCard.state(10.0, 30.0, null, 0L, day, day - 1))
        assertEquals("wet", M3PlantCard.state(80.0, 30.0, 70.0, null, day, 0L))
        assertEquals("unknown", M3PlantCard.state(null, 30.0, null, null, day, 0L))
        assertEquals("valve.open_valve", M3PlantCard.waterService("valve.v", true))
        assertEquals("switch.turn_off", M3PlantCard.waterService("switch.v", false))
        assertEquals("script.turn_on", M3PlantCard.waterService("script.v", false))
        assertEquals(5, M3PlantCard.wateringMinutesLeft(JSONObject("""{"remaining_time": "0:04:30"}"""), 0L))
        assertNull(M3PlantCard.wateringMinutesLeft(JSONObject("""{"remaining": 270}"""), 0L))
    }

    @Test fun plantThirstOrder() {
        fun r(n: String, m: Double?, s: String, since: Long? = null) = M3PlantCard.Row(n, n, "", null, m, 30.0, false, s, since, null)
        val sorted = M3PlantCard.sort(listOf(r("ok", 50.0, "ok"), r("dry", 20.0, "dry"), r("od2", 5.0, "overdue", 200), r("od1", 10.0, "overdue", 100),
            r("wet", 90.0, "wet"), r("unk", null, "unknown"), r("ok2", 35.0, "ok")), "thirst")
        assertEquals(listOf("od1", "od2", "dry", "wet", "ok2", "ok", "unk"), sorted.map { it.name })
    }

    @Test fun untrackedPower() {
        val kids = M3PowerListCard.childPowerSensors(listOf(Triple("main", "sensor.main_w", null), Triple("a", "sensor.a_w", "main"), Triple("b", "sensor.b_w", "main"), Triple("c", null, "main")))
        assertEquals(mapOf("sensor.main_w" to listOf("sensor.a_w", "sensor.b_w")), kids)
        assertEquals(100.0, M3PowerListCard.untracked(300.0, listOf(120.0, 80.0)), 1e-9)
        assertEquals(0.0, M3PowerListCard.untracked(100.0, listOf(80.0, 40.0)), 1e-9)
        assertEquals(70.0, M3PowerListCard.untracked(100.0, listOf(Double.NaN, 30.0)), 1e-9)
    }

    @Test fun roomAddEntities() {
        val area = listOf("climate.bad", "light.bad", "switch.heater_plug")
        val g = M3RoomCard.groupByCategory(area, listOf(JSONObject("""{"domain": "climate", "add_entities": ["switch.heater_plug", "fan.other_room"]}""")), emptySet())
        assertEquals(listOf("climate.bad", "switch.heater_plug", "fan.other_room"), g["climate"])
        assertNull(g["switch"])
        val own = M3RoomCard.groupByCategory(area, listOf(JSONObject("""{"domain": "heaters", "add_entities": ["switch.heater_plug"]}"""),
            JSONObject("""{"domain": "climate", "add_entities": ["switch.heater_plug"]}""")), setOf("light.bad"))
        assertEquals(listOf("switch.heater_plug"), own["heaters"])
        assertEquals(listOf("climate.bad"), own["climate"])
    }
}
