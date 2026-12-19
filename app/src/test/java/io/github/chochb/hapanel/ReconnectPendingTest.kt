package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** HA-Panel#70: offene Anfragen beim Verbindungsverlust beantworten, geteilte get_states-Anfrage mit Zeitgrenze. */
class ReconnectPendingTest {
    @Test fun pendingCallbacksGetAnError() {
        val cbs = HashMap<Int, (Boolean, JSONObject) -> Unit>()
        val got = ArrayList<String>()
        cbs[3] = { ok, m -> got += "3:$ok:${m.optJSONObject("error")?.optString("code")}" }
        cbs[1] = { ok, _ -> got += "1:$ok" }
        assertEquals(2, HaClient.failPending(cbs, "connection_lost"))
        assertEquals(listOf("1:false", "3:false:connection_lost"), got)
        assertTrue(cbs.isEmpty())
        assertEquals(0, HaClient.failPending(cbs, "connection_lost"))
    }

    @Test fun newRequestFromCallbackSurvives() {
        val cbs = HashMap<Int, (Boolean, JSONObject) -> Unit>()
        cbs[1] = { _, _ -> cbs[9] = { _, _ -> } }
        cbs[2] = { _, _ -> throw IllegalStateException("x") }
        cbs[4] = { _, _ -> cbs[10] = { _, _ -> } }
        HaClient.failPending(cbs, "connection_lost")
        assertEquals(setOf(9, 10), cbs.keys)
    }

    @Test fun sharedRequestAnswersAllWaitersOnce() {
        val r = SharedRequest<String?>()
        val got = ArrayList<String?>()
        val g = r.join { got += "a=$it" }
        assertEquals(1, g)
        assertNull(r.join { got += "b=$it" })
        assertEquals(2, r.pending)
        assertTrue(r.finish(g!!, "x"))
        assertEquals(listOf("a=x", "b=x"), got)
        assertFalse(r.finish(g, "late"))
        assertEquals(0, r.pending)
    }

    @Test fun timeoutFreesWaitersAndLateAnswerIsIgnored() {
        val r = SharedRequest<String?>()
        val got = ArrayList<String?>()
        val g1 = r.join { got += "1=$it" }!!
        assertTrue(r.finish(g1, null))              // Zeitgrenze
        val g2 = r.join { got += "2=$it" }!!         // neue Runde, eigene Anfrage
        assertFalse(r.finish(g1, "late"))           // späte Antwort der ersten Runde
        assertTrue(r.finish(g2, "ok"))
        assertEquals(listOf("1=null", "2=ok"), got)
    }
}
