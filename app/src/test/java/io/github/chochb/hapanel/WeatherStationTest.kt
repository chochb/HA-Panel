package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeatherStationTest {
    @Test fun regenBinaer() {
        assertEquals(true, WeatherStation.rain("binary_sensor.regen", "on"))
        assertEquals(false, WeatherStation.rain("binary_sensor.regen", "off"))
        assertNull(WeatherStation.rain("binary_sensor.regen", "unavailable"))
    }

    @Test fun regenMenge() {
        assertEquals(true, WeatherStation.rain("sensor.regen_rate", "0.4"))
        assertEquals(false, WeatherStation.rain("sensor.regen_rate", "0"))
        assertNull(WeatherStation.rain("sensor.regen_rate", "unknown"))
        assertNull(WeatherStation.rain("sensor.regen_rate", "trocken"))
    }

    @Test fun trockenStattRegen() {
        assertEquals("cloudy", WeatherStation.condition("rainy", false))
        assertEquals("cloudy", WeatherStation.condition("pouring", false))
        assertEquals("lightning", WeatherStation.condition("lightning-rainy", false))
        assertEquals("snowy", WeatherStation.condition("snowy-rainy", false))
        assertEquals("snowy", WeatherStation.condition("snowy", false))
        assertEquals("sunny", WeatherStation.condition("sunny", false))
    }

    @Test fun regenStattTrocken() {
        assertEquals("rainy", WeatherStation.condition("sunny", true))
        assertEquals("rainy", WeatherStation.condition("clear-night", true))
        assertEquals("lightning-rainy", WeatherStation.condition("lightning", true))
        assertEquals("pouring", WeatherStation.condition("pouring", true))
        assertEquals("hail", WeatherStation.condition("hail", true))
    }

    @Test fun ohneStation() {
        assertEquals("rainy", WeatherStation.condition("rainy", null))
        assertNull(WeatherStation.condition(null, true))
    }
}
