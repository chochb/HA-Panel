package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ThermostatTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    // Shelly BLU H&T: Info 0x44 (v2, Trigger), Paket-ID, Akku 100 %, Feuchte 0x2E 45 %, Temperatur 0x45 21,5 °C
    @Test fun btHomeShellyBlu() {
        val r = BleSensor.parseBtHome(bytes(0x44, 0x00, 0x12, 0x01, 0x64, 0x2E, 0x2D, 0x45, 0xD7, 0x00))!!
        assertEquals(21.5, r.temperature!!, 0.001)
        assertEquals(45.0, r.humidity!!, 0.001)
        assertEquals(100, r.battery)
    }

    @Test fun btHomeTemperatur001UndNegativ() {
        // 0x02 sint16·0,01: -5,25 °C = -525 = 0xFDF3; 0x03 uint16·0,01: 55,10 %
        val r = BleSensor.parseBtHome(bytes(0x40, 0x02, 0xF3, 0xFD, 0x03, 0x86, 0x15))!!
        assertEquals(-5.25, r.temperature!!, 0.001)
        assertEquals(55.1, r.humidity!!, 0.001)
    }

    @Test fun btHomeVerschluesseltNicht() = assertNull(BleSensor.parseBtHome(bytes(0x41, 0x02, 0x00, 0x00)))

    @Test fun switchBotDienstdaten() {
        // Meter: Typ 'T', Status, Akku 90, 0x05 (0,5), 0x96 (positiv, 22) → 22,5 °C, Feuchte 48
        val r = BleSensor.parseSwitchBotService(bytes(0x54, 0x00, 0x5A, 0x05, 0x96, 0x30))!!
        assertEquals(22.5, r.temperature!!, 0.001)
        assertEquals(48.0, r.humidity!!, 0.001)
        assertEquals(90, r.battery)
    }

    @Test fun switchBotNegativ() {
        val r = BleSensor.parseSwitchBotService(bytes(0x54, 0x00, 0x5A, 0x03, 0x02, 0x30))!!
        assertEquals(-2.3, r.temperature!!, 0.001)
    }

    @Test fun switchBotHerstellerdaten() {
        val r = BleSensor.parseSwitchBotMfr(bytes(0xEB, 0x6B, 0x03, 0x86, 0x09, 0x37, 0x01, 0x00, 0x08, 0x95, 0x2A))!!
        assertEquals(21.8, r.temperature!!, 0.001)
        assertEquals(42.0, r.humidity!!, 0.001)
    }

    @Test fun zeitplanSortiertUndPrueft() {
        val s = JSONObject().put("mon", JSONArray().put(JSONArray(listOf("17:00", "22:00", "comfort"))).put(JSONArray(listOf("05:30", "08:00", "comfort"))))
        assertNull(cleanSchedule(s))
        assertEquals("05:30", s.getJSONArray("mon").getJSONArray(0).getString(0))
        assertNotNull(cleanSchedule(JSONObject().put("tue", JSONArray().put(JSONArray(listOf("08:00", "08:00", "eco"))))))
        assertNotNull(cleanSchedule(JSONObject().put("wed", JSONArray().put(JSONArray(listOf("06:00", "09:00", "eco"))).put(JSONArray(listOf("08:00", "10:00", "eco"))))))
    }
}
