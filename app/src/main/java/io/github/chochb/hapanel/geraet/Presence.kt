package io.github.chochb.hapanel

import org.json.JSONObject

/**
 * Anwesenheit (ab 2.47, HP-118; Integration ab 2.4.0 wertet Melder/Personen/Bereich aus und schickt „presence“).
 * Das Display entscheidet selbst:
 *  - niemand mehr da (nach der Wartezeit der Integration): „absent“ none | saver | off
 *  - jemand da: „present_action“ none | saver | on – weckt und hält den Bildschirm, solange jemand da ist, mindestens
 *    dort (saver: nicht aus, on: weder Schoner noch aus; ab 2.47, vorher nur Wecken beim Wechsel von abwesend)
 *  - „live“: Live-Aktivitäten nur bei Anwesenheit; sie laufen verborgen weiter und erscheinen bei Rückkehr.
 *    Ab 2.54b4 hebt jedes Einschalten, das nicht von der Anwesenheit kommt (Hand, Automation, Berührung), die Sperre
 *    auf, bis der Bildschirm wieder aus ist: wer das Display einschaltet, will es ansehen.
 */
object Presence {
    /** null = unbekannt (aus oder nichts gewählt) */
    var present: Boolean? = null; private set
    private var absentAction = "none"
    private var presentAction = "none"
    private var liveOnly = false
    private var screenOverride = false

    fun apply(ev: JSONObject) {
        val known = ev.optBoolean("known", false)
        absentAction = ev.optString("absent").takeIf { it in listOf("none", "saver", "off") } ?: "none"
        presentAction = ev.optString("present_action").takeIf { it in Screen.TARGETS } ?: "none"
        liveOnly = ev.optBoolean("live", false)
        val now: Boolean? = if (known) ev.optBoolean("present", true) else null
        val before = present
        present = now
        updateLive()
        // ab 2.47: solange jemand da ist, fällt der Bildschirm nicht unter „Bei Rückkehr“ (vorher nur Wecken beim Wechsel,
        // ging der Bildschirm per Zeitablauf aus, während der Melder an blieb, kam nichts mehr)
        Screen.presenceFloor = if (now == true) presentAction else "none"
        if (now == true && presentAction != "none") ensure(presentAction)
        if (now == before) return
        when (now) {
            false -> {
                AppLog.add("Anwesenheit: niemand da ($absentAction)")
                when (absentAction) {
                    "saver" -> if (Screen.on && !Screen.saverShown) Screen.showSaver("Abwesenheit")
                    "off" -> Screen.setOn(false, "Abwesenheit")
                }
                // ab 3.4.9a7: Benutzer beenden „Wenn niemand da ist“ (Karte Benutzer) → wieder kein Benutzer
                if (OpMode.indicator.optString("reset") == "absent" && OpMode.person?.id?.let { it != "guest" } == true) OpMode.setPerson("guest")
            }
            true -> AppLog.add("Anwesenheit: jemand da ($presentAction)")
            null -> AppLog.add("Anwesenheit: aus")
        }
    }

    /** Aus Screen.setOn: eingeschaltet ohne Anwesenheit → Live-Aktivitäten zeigen, bis der Bildschirm aus ist. */
    fun onScreen(on: Boolean, why: String?) {
        val o = on && why != "Anwesenheit"
        if (o == screenOverride) return
        screenOverride = o
        updateLive()
    }

    private fun updateLive() = Notifications.setPresenceHides(liveOnly && present == false && !screenOverride)

    /** Bildschirm mindestens auf [target] bringen (Schoner auch ohne steuerbare Helligkeit beenden). */
    private fun ensure(target: String) {
        if (target == "on") { if (Screen.saverShown) Screen.hideSaver("Anwesenheit"); if (!Screen.on) Screen.wake("on", "Anwesenheit") }
        else if (!Screen.on) Screen.wake("saver", "Anwesenheit")
    }
}
