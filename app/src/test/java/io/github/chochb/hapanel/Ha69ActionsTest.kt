package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 3.3.6b5 (HA-Panel#69): navigation_replace-Verlauf, url, assist, computeShowUnavailableInfo. */
class Ha69ActionsTest {
    @Test fun historyPushSkipsDuplicatesAndCaps() {
        val h = ArrayDeque<String>()
        NavHistory.push(h, "/db/0"); NavHistory.push(h, "/db/0"); NavHistory.push(h, "/db/a")
        assertEquals(listOf("/db/0", "/db/a"), h.toList())
        repeat(30) { NavHistory.push(h, "/db/$it") }
        assertEquals(NavHistory.MAX, h.size)
        assertEquals("/db/29", h.last())
    }

    @Test fun urlRelativeToHa() {
        assertEquals("https://example.org/x", NavHistory.absoluteUrl(" https://example.org/x ", "http://ha:8123/"))
        assertEquals("tel:123", NavHistory.absoluteUrl("tel:123", "http://ha:8123"))
        assertEquals("http://ha:8123/config/areas", NavHistory.absoluteUrl("/config/areas", "http://ha:8123/"))
        assertEquals("http://ha:8123/local/a.pdf", NavHistory.absoluteUrl("local/a.pdf", "http://ha:8123"))
    }

    @Test fun assistPipelineParam() {
        assertNull(AssistDialog.pipelineParam(null))
        assertNull(AssistDialog.pipelineParam(""))
        assertNull(AssistDialog.pipelineParam("preferred"))
        assertNull(AssistDialog.pipelineParam("last_used"))
        assertEquals("01abc", AssistDialog.pipelineParam("01abc"))
    }

    @Test fun assistSpeech() {
        val d = JSONObject("""{"intent_output":{"conversation_id":"c1","response":{"speech":{"plain":{"speech":"Turned on the light"}}}}}""")
        assertEquals("Turned on the light", AssistDialog.speechOf(d))
        assertNull(AssistDialog.speechOf(JSONObject()))
        assertNull(AssistDialog.speechOf(null))
    }

    @Test fun showUnavailableInfoLikeHa() {
        assertTrue(UnavailableInfo.applies(null))
        assertTrue(UnavailableInfo.applies(EntityState("unavailable", JSONObject().put("restored", true))))
        // nur unavailable ohne restored: Integration liefert die Entität, HA zeigt die normale Mehr-Info
        assertFalse(UnavailableInfo.applies(EntityState("unavailable", JSONObject())))
        assertFalse(UnavailableInfo.applies(EntityState("on", JSONObject())))
    }

    @Test fun unavailableReason() {
        assertEquals(R.string.unavail_not_found_title, UnavailableInfo.describe(null, false, null).second)
        val e = JSONObject().put("platform", "mqtt")
        assertEquals(R.string.unavail_no_longer_provided, UnavailableInfo.describe(e, true, "loaded").third)
        assertEquals(R.string.unavail_not_provided, UnavailableInfo.describe(e, false, null).third)
        assertEquals(R.string.unavail_setup_retry, UnavailableInfo.describe(e, true, "setup_retry").third)
        assertEquals(R.string.unavail_not_loaded, UnavailableInfo.describe(e, true, "failed_unload").third)
        val dis = JSONObject().put("platform", "mqtt").put("disabled_by", "device")
        assertEquals("mdi:cancel", UnavailableInfo.describe(dis, true, null).first)
        assertEquals(R.string.unavail_disabled_device, UnavailableInfo.describe(dis, true, null).third)
        assertEquals(R.string.unavail_not_provided_title, UnavailableInfo.describe(JSONObject().put("disabled_by", JSONObject.NULL), true, null).second)
    }

    @Test fun lastKnownState() {
        val h = JSONArray("""[{"s":"on","lc":100.0},{"s":"off","lu":200.0},{"s":"unavailable","lc":300.5},{"s":"unknown","lc":400.0}]""")
        assertEquals("off" to 300_500L, UnavailableInfo.lastKnown(h, 999_000L))
        assertEquals("on" to 999_000L, UnavailableInfo.lastKnown(JSONArray("""[{"s":"on","lc":1.0}]"""), 999_000L))
        assertNull(UnavailableInfo.lastKnown(JSONArray("""[{"s":"unavailable","lc":1.0}]"""), 0L))
        assertEquals("Template x", UnavailableInfo.fallbackName("template_x"))
    }
}
