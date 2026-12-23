package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regeln der Karte „Termine & To-dos“ – gleiche Fälle wie der Node-Test der Web-Karte (Integration). */
class AgendaCardTest {
    private val now = 1_800_000_000_000L
    private val h = 3_600_000L

    private fun ev(s: Double, e: Double, d: String = "") =
        AgendaCard.Item("event", "calendar.a", "u$s", "T", d, now + (s * h).toLong(), now + (e * h).toLong(), false)

    private fun todo(due: Double?, status: String = "needs_action", d: String = "") =
        AgendaCard.Item("todo", "todo.a", "t$due", "T", d, due?.let { now + (it * h).toLong() }, due?.let { now + (it * h).toLong() }, false, status = status)

    @Test fun duration() {
        assertEquals(1560.0, AgendaCard.duration("1d 2h")!!, 0.01)
        assertEquals(90.0, AgendaCard.duration("01:30")!!, 0.01)
        assertEquals(60.0, AgendaCard.duration(JSONObject().put("hours", 1))!!, 0.01)
        assertEquals(120.0, AgendaCard.duration("2std")!!, 0.01)
        assertEquals(1440.0, AgendaCard.duration("1t")!!, 0.01)
        assertEquals(45.0, AgendaCard.duration(45)!!, 0.01)
    }

    @Test fun tag() {
        val t = AgendaCard.tag("Bring Müll\n[anzeige -12h +1h]")
        assertEquals(720.0, t.before!!, 0.01); assertEquals(60.0, t.after!!, 0.01); assertEquals("Bring Müll", t.rest)
        assertTrue(AgendaCard.tag("[show always]").always)
    }

    @Test fun events() {
        val c = AgendaCard.cfg(JSONObject("""{"calendars":["calendar.a"],"show_before":{"hours":1}}"""))
        val v = AgendaCard.visible(listOf(ev(0.5, 1.0), ev(2.0, 3.0), ev(-2.0, -0.5), ev(13.0, 14.0, "[anzeige -1d]")), emptyList(), c, now)
        assertEquals(listOf(now + h / 2, now + 13 * h), v.map { it.start })
        assertEquals(now + h, AgendaCard.nextChange(listOf(ev(2.0, 3.0)), c, now))
    }

    @Test fun untilStart() {
        val c = AgendaCard.cfg(JSONObject("""{"until":"start","show_after":"30m"}"""))
        assertEquals(1, AgendaCard.visible(listOf(ev(-0.25, 2.0)), emptyList(), c, now).size)
        assertEquals(0, AgendaCard.visible(listOf(ev(-1.0, 2.0)), emptyList(), c, now).size)
    }

    @Test fun todos() {
        val list = listOf(todo(null), todo(-5.0), todo(5.0), todo(0.5, "completed"))
        val v = AgendaCard.visible(emptyList(), list, AgendaCard.cfg(JSONObject()), now)
        assertEquals(1, v.size); assertTrue(v[0].overdue)
        val v2 = AgendaCard.visible(emptyList(), list, AgendaCard.cfg(JSONObject("""{"todo_without_due":"show","keep_overdue":false}""")), now)
        assertEquals(1, v2.size); assertEquals(null, v2[0].start)
    }
}
