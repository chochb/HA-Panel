package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class CameraRtcTest {
    @Test fun missingMidUsesIndexWithoutPassingNullToJni() {
        assertEquals("", candidateMid(JSONObject()))
        assertEquals("", candidateMid(JSONObject().put("sdpMid", JSONObject.NULL)))
        assertEquals("video", candidateMid(JSONObject().put("sdpMid", "video")))
    }

    private fun supported(vararg names: String) = CameraTransports.from(
        JSONObject().put("frontend_stream_types", JSONArray(names.toList()))
    )

    @Test fun legacyServersKeepHls() {
        assertEquals(CameraTransports(false, true), CameraTransports.from(null))
        assertEquals(CameraTransports(false, true), CameraTransports.from(JSONObject()))
        assertEquals(CameraTransports(false, true), supported("hls"))
    }

    @Test fun useOnlyAdvertisedTransports() {
        assertEquals(CameraTransports(true, true), supported("hls", "web_rtc"))
        assertEquals(CameraTransports(true, false), supported("web_rtc"))
        assertEquals(CameraTransports(false, false), supported())
        assertEquals(CameraTransports(false, false), supported("mjpeg"))
    }

    @Test fun hlsIsDefaultAndExplicitWebRtcChoicesAreRespected() {
        val both = supported("web_rtc", "hls")
        assertEquals(CameraMode.HLS, both.fromPreference(null))
        assertEquals(CameraMode.HLS, both.fromPreference("unknown"))
        for (mode in CameraMode.entries) assertEquals(mode, both.fromPreference(mode.name))
    }

    @Test fun aMissingOrUnsupportedPreferenceCannotForceAnUnavailableTransport() {
        for (mode in CameraMode.entries) {
            assertEquals(null, supported().select(mode))
            assertEquals(CameraMode.HLS, supported("hls").select(mode))
            assertEquals(CameraMode.HLS, CameraTransports.from(null).select(mode))
        }
        val rtc = supported("web_rtc")
        assertEquals(CameraMode.WEB_RTC, rtc.select(CameraMode.HLS))
        assertEquals(CameraMode.COMPATIBILITY, rtc.select(CameraMode.COMPATIBILITY))
    }

    @Test fun candidatesWaitForSessionAndRemoteDescriptionIndependently() {
        val local = IceQueue<String>()
        val remote = IceQueue<String>()
        val delivered = mutableListOf<String>()
        local.add("a")
        remote.add("b")
        local.add("c")
        assertEquals(emptyList<String>(), delivered)
        local.ready { delivered.add(it) }
        local.add("d")
        assertEquals(listOf("a", "c", "d"), delivered)
        remote.ready { delivered.add(it) }
        remote.add("e")
        assertEquals(listOf("a", "c", "d", "b", "e"), delivered)
    }
}
