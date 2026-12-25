package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

/** ab 3.4.4b1: Darstellungen „Termine & To-dos“ im Schoner – Gruppen, Zeitspalte, „jetzt“-Stelle. */
class SaverAgendaTest {
    private val zone = ZoneId.of("UTC")
    private val h = 3_600_000L
    private val day = Agenda.dayStart(System.currentTimeMillis(), zone)
    private val now = day + 12 * h

    private fun ev(s: Long, e: Long, allDay: Boolean = false) = Agenda.Item("event", "calendar.a", "u$s", "T", "", s, e, allDay)

    @Test fun style() {
        assertEquals("list", SaverAgenda.style(null))
        assertEquals("list", SaverAgenda.style("xyz"))
        assertEquals("tiles", SaverAgenda.style("tiles"))
        assertEquals("timeline", SaverAgenda.style("timeline"))
    }

    @Test fun groups() {
        assertEquals(day, SaverAgenda.groupDay(ev(now - h, now + h), now, zone))           // läuft
        assertEquals(day, SaverAgenda.groupDay(ev(now + 2 * h, now + 3 * h), now, zone))   // heute später
        assertEquals(day + Agenda.DAY, SaverAgenda.groupDay(ev(day + Agenda.DAY, day + 2 * Agenda.DAY, true), now, zone))
        val overdue = Agenda.Item("todo", "todo.a", "t", "T", "", day - Agenda.DAY, day - Agenda.DAY, false).apply { this.overdue = true }
        assertEquals(day, SaverAgenda.groupDay(overdue, now, zone))
        assertEquals(day, SaverAgenda.groupDay(Agenda.Item("todo", "todo.a", "t", "T", "", null, null, false), now, zone))
    }

    @Test fun timeColumn() {
        val overdue = Agenda.Item("todo", "todo.a", "t", "T", "", now - h, now - h, false).apply { this.overdue = true }
        assertEquals("!", SaverAgenda.timeLabel(overdue, now, zone))
        assertEquals("", SaverAgenda.timeLabel(Agenda.Item("todo", "todo.a", "t", "T", "", null, null, false), now, zone))
        assertEquals(Agenda.t(3), SaverAgenda.timeLabel(ev(day, day + Agenda.DAY, true), now, zone))
        // Uhrzeiten über HaTime (ICU) nur auf dem Gerät/Emulator prüfbar
    }

    @Test fun nowMarker() {
        val running = ev(now - h, now + h); val later = ev(now + 2 * h, now + 3 * h)
        assertEquals(1, SaverAgenda.nowIndex(listOf(running, later), now))
        assertEquals(0, SaverAgenda.nowIndex(listOf(later), now))
        assertEquals(1, SaverAgenda.nowIndex(listOf(running), now))
    }
}
