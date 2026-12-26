package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** state_content volume_level wie HA computeAttributeValueDisplay (#86): Prozent, gerundet. */
class VolumeLevelContentTest {
    private fun c(v: Double) = Ha.stateContent("media_player.kitchen", EntityState("playing", JSONObject().put("volume_level", v)), JSONArray().put("volume_level"))

    @Test fun percentRounded() = assertEquals("37 %", c(0.36752137541770))
    @Test fun full() = assertEquals("100 %", c(1.0))
    @Test fun zero() = assertEquals("0 %", c(0.0))
}
