package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** ab 3.3.5b6 (#67): Rechnung der power-flow-card-plus wie card-state/solve.ts, flows.ts und format.ts. */
class PowerFlowTest {
    private fun cfg(json: String = "{}") = PowerFlow.Cfg(JSONObject(json))

    @Test fun readsWattsWithUnitsAndPipes() {
        val s = FakeStates(
            "sensor.a" to ("1.5" to """{"unit_of_measurement": "kW"}"""),
            "sensor.b" to ("500" to """{"unit_of_measurement": "W"}"""),
            "sensor.c" to ("unavailable" to "{}"),
        )
        assertEquals(1500.0, PowerFlow.watts(s, "sensor.a")!!, 1e-9)
        // mehrere Entitäten: Summe, Einheit der ersten
        assertEquals(501500.0, PowerFlow.watts(s, "sensor.a | sensor.b")!!, 1e-6)
        assertNull(PowerFlow.watts(s, "sensor.c"))
        assertNull(PowerFlow.watts(s, "sensor.missing"))
        assertEquals(1e-3, PowerFlow.unitFactor("mW")!!, 1e-12)
        assertNull(PowerFlow.unitFactor("%"))
    }

    /** solver-regression aus dem Original: Bezug 200, Einspeisung 600, Solar 500, Entladen 150, Laden 200. */
    @Test fun solvesLikeEnergyDashboard() {
        val f = PowerFlow.solve(PowerFlow.Totals(200.0, 600.0, 500.0, 200.0, 150.0, null, 0.0))
        assertEquals(150.0, f.gridToBattery, 1e-9)
        assertEquals(50.0, f.solarToBattery, 1e-9)
        assertEquals(450.0, f.solarToGrid, 1e-9)
        assertEquals(150.0, f.batteryToGrid, 1e-9)
        assertEquals(0.0, f.solarToHome, 1e-9)
        assertEquals(50.0, f.gridToHome, 1e-9)
        assertEquals(50.0, f.home, 1e-9)
    }

    @Test fun gridChargesBatteryOnlyBeyondHome() {
        val f = PowerFlow.solve(PowerFlow.Totals(1000.0, 0.0, 0.0, 600.0, 0.0, null, 0.0))
        assertEquals(400.0, f.gridToHome, 1e-9)
        assertEquals(600.0, f.gridToBattery, 1e-9)
    }

    @Test fun batteryHubRoutesThroughBattery() {
        val f = PowerFlow.solve(PowerFlow.Totals(100.0, 0.0, 300.0, 0.0, 0.0, null, 0.0), "battery_hub")
        assertEquals(0.0, f.solarToHome, 1e-9)
        assertEquals(0.0, f.gridToHome, 1e-9)
        assertEquals(300.0, f.solarToBattery, 1e-9)
        assertEquals(100.0, f.gridToBattery, 1e-9)
        assertEquals(400.0, f.batteryToHome, 1e-9)
        val iso = PowerFlow.solve(PowerFlow.Totals(1000.0, 0.0, 0.0, 600.0, 0.0, null, 0.0), "isolated_battery")
        assertEquals(0.0, iso.gridToBattery, 1e-9)
    }

    @Test fun formatsWithThresholdsAndDecimals() {
        val c = cfg()
        val de = Locale.GERMANY
        assertEquals("200\u2009W", PowerFlow.format(c, 200.4, locale = de))
        assertEquals("1,2\u2009kW", PowerFlow.format(c, 1200.0, locale = de))
        assertEquals("1,2\u2009kW", PowerFlow.format(c, -1200.0, locale = de))
        assertEquals("-1,2\u2009kW", PowerFlow.format(c, -1200.0, PowerFlow.Fmt(negative = true), de))
        assertEquals("0\u2009W", PowerFlow.format(c, null, locale = de))
        assertEquals("on", PowerFlow.format(c, "on", locale = de))
        assertEquals("1.0kW", PowerFlow.format(cfg("""{"keep_trailing_zeros": true}"""), 1000.0, PowerFlow.Fmt(whiteSpace = false), Locale.US))
        // eigene Einheit beim Messwert: Faktor der Einheit
        assertEquals("1,5\u2009kW", PowerFlow.format(c, 1500.0, PowerFlow.Fmt(unit = "kW", reading = true), de))
        assertEquals("85\u2009%", PowerFlow.format(c, 85.4, PowerFlow.Fmt(unit = "%", decimals = 0), de))
        assertEquals("2,36\u2009MW", PowerFlow.format(cfg("""{"mega_decimals": 2}"""), 2_356_000.0, locale = de))
    }

    @Test fun flowRateModels() {
        val c = cfg()
        assertEquals(6.0, PowerFlow.flowRate(c, 0.01, 0.0), 1e-9)
        assertEquals(0.75, PowerFlow.flowRate(c, 3000.0, 0.0), 1e-9)
        assertTrue(PowerFlow.flowRate(c, 1000.0, 0.0) in 3.3..3.5)
        assertEquals(0.75, PowerFlow.flowRate(cfg("""{"flow_rate_model": "relative"}"""), 500.0, 500.0), 1e-9)
        assertEquals(1.66, PowerFlow.configured(false, 3.0), 1e-9)
        assertEquals(2.0, PowerFlow.configured(2, 3.0), 1e-9)
        assertEquals(3.0, PowerFlow.configured(null, 3.0), 1e-9)
        assertEquals(2.0, PowerFlow.lineDuration(1.0, 700.0), 1e-9)
    }

    @Test fun watchesAllEntities() {
        val card = JSONObject("""{"type": "custom:power-flow-card-plus", "entities": {
            "grid": {"entity": {"consumption": "sensor.imp", "production": "sensor.exp"}, "power_outage": {"entity": "binary_sensor.out", "entity_generator": "sensor.gen"}},
            "battery": {"entity": "sensor.bat", "state_of_charge": "sensor.soc"},
            "solar": {"entity": "sensor.pv1 | sensor.pv2", "secondary_info": {"entity": "sensor.yield"}},
            "individual": [{"entity": "sensor.car", "visibility": [{"condition": "state", "entity": "binary_sensor.plugged", "state": "on"}]}]}}""")
        val w = PowerFlow.watched(card)
        for (id in listOf("sensor.imp", "sensor.exp", "binary_sensor.out", "sensor.gen", "sensor.bat", "sensor.soc", "sensor.pv1", "sensor.pv2", "sensor.yield", "sensor.car", "binary_sensor.plugged"))
            assertTrue(id, id in w)
    }

    @Test fun entityIdsLikeHa() {
        for (ok in listOf("sensor.wc_power", "light.a1", "binary_sensor.x_2")) assertTrue(ok, EntityIds.valid(ok))
        for (bad in listOf("sensor.a|sensor.b", "sensor.a | sensor.b", "Sensor.A", "sensor._a", "sensor.a_", "sensor.a__b", "sensor", "[[[ x ]]]", ""))
            assertTrue(bad, !EntityIds.valid(bad))
        val card = JSONObject("""{"entities": {"grid": {"entity": "sensor.relais_2_power_l2|sensor.wc_power"}}}""")
        assertTrue(PowerFlow.watched(card) == setOf("sensor.relais_2_power_l2", "sensor.wc_power"))
    }
}
