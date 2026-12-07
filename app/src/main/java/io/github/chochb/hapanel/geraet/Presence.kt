package io.github.chochb.hapanel

import org.json.JSONObject

/**
 * Anwesenheit (ab 2.47, HP-118; Integration ab 2.4.0 wertet Melder/Personen/Bereich aus und schickt „presence“).
 * Das Display entscheidet selbst:
 *  - niemand mehr da (nach der Wartezeit der Integration): „absent“ none | saver | off
 *  - wieder jemand da: „present_action“ none | saver | on (weckt wie Annäherung, nur aus „abwesend“ heraus)
 *  - „live“: Live-Aktivitäten nur bei Anwesenheit; sie laufen verborgen weiter und erscheinen bei Rückkehr.
 * Gehandelt wird nur beim Wechsel; der erste Stand nach dem Start handelt nur bei „abwesend“ (kein Wecken beim Verbinden).
 */
object Presence {
    /** null = unbekannt (aus oder nichts gewählt) */
    var present: Boolean? = null; private set
    private var absentAction = "none"
    private var presentAction = "none"
    private var liveOnly = false

    fun apply(ev: JSONObject) {
        val known = ev.optBoolean("known", false)
        absentAction = ev.optString("absent").takeIf { it in listOf("none", "saver", "off") } ?: "none"
        presentAction = ev.optString("present_action").takeIf { it in Screen.TARGETS } ?: "none"
        liveOnly = ev.optBoolean("live", false)
        val now: Boolean? = if (known) ev.optBoolean("present", true) else null
        val before = present
        present = now
        Notifications.setPresenceHides(liveOnly && now == false)
        if (now == before) return
        when (now) {
            false -> {
                AppLog.add("Anwesenheit: niemand da ($absentAction)")
                when (absentAction) {
                    "saver" -> if (Screen.on && !Screen.saverShown) Screen.showSaver("Abwesenheit")
                    "off" -> Screen.setOn(false, "Abwesenheit")
                }
            }
            true -> {
                AppLog.add("Anwesenheit: jemand da")
                if (before == false && presentAction != "none") {
                    // Schoner auch ohne steuerbare Helligkeit beenden (wake wirkt nur mit Backlight)
                    if (presentAction == "on" && Screen.saverShown) Screen.hideSaver("Anwesenheit")
                    Screen.wake(presentAction, "Anwesenheit")
                }
            }
            null -> AppLog.add("Anwesenheit: aus")
        }
    }
}
