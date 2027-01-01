package io.github.chochb.hapanel

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject

// ab 3.4b1: voice timers on the display ("set a timer for 10 minutes"). The integration (3.2.0b1+) registers the
// display as a timer device in HA and forwards every change as "voice_timer" {event: started|updated|cancelled|finished,
// timer: {id, name, total, left, active}}. ab 3.4.6rc2 a running timer is a local live activity (Notifications.putLocal):
// it follows the display's live settings (bar under the header or live badge, screensaver, swipe = collapse) instead of
// its own pill top right that covered the dashboard. The end comes from the integration (3.2.6b9+) as a normal
// notification with timer buttons (+5 min, choose duration, done), the same buttons any automation can send.
// ab 3.4.6rc3 the running timer carries buttons too (+5 min, set remaining time, stop); tapping it shows them.
// ab 3.4.6rc4 local timers (id "local-…"): started by gesture, key or the settings page, run entirely in the app without
// HA (buttons act locally, survive an app restart). At the end the app shows the end notification itself with the
// display's timer settings (notification, sound, ringing, glowing edge) and reports it to the integration if reachable
// (event hapanel_timer_finished).
// ab 3.4.7b5 the display's timer list in HA is the one central place for timers (integration 3.2.8b3+): "Start timer"
// (gesture, key, settings page) creates the timer there (ws hapanel/device/timer op create), it comes back like a voice
// timer and is visible everywhere (timer cards, phone). Only without a connection or without a timer list (HA before
// 2026.12) the timer runs locally as before. Tapping a timer with a list opens what the display is set to
// (Tap on the timer: buttons, card, page, more info – TapOpen kind "timer").
// ab 3.4.7b7 the running timer also carries Pause / Resume (integration 3.2.8b5+ pauses the timer in its timer list;
// local timers pause in the app and are reported as paused to the mirroring displays).
object VoiceTimers {
    private class T(val id: String, var name: String, var total: Int, var left: Int, var active: Boolean, var at: Long,
                    val local: Boolean = false, var origin: String = "", var entity: String = "",
                    var controls: Set<String>? = null)

    private val timers = LinkedHashMap<String, T>()
    private val handler = Handler(Looper.getMainLooper())
    private const val TAG = "voice_timer:"
    /** ab 3.4.7b9: so lang gilt der Lautsprecher nach einem Timer-Ende als belegt (Gong + Ansage). */
    private const val SPEAKER_END_MS = 30_000L
    const val ACT_ADD = "HAPANEL_TIMER_ADD"
    const val ACT_SET = "HAPANEL_TIMER_SET"
    const val ACT_CANCEL = "HAPANEL_TIMER_CANCEL"
    const val ACT_PAUSE = "HAPANEL_TIMER_PAUSE"
    const val ACT_RESUME = "HAPANEL_TIMER_RESUME"
    const val LOCAL = "local-"
    private const val END_TAG = "timer_"
    private const val ALERT = "#ff9f1a"
    private var ctx: Context? = null
    /** Stand eines lokalen Timers an die Integration melden (op started|updated|cancelled|finished, id, name, total, left,
     *  läuft); sie gibt ihn an Displays mit „Timer anderer Displays zeigen“ weiter und löst beim Ablauf hapanel_timer_finished aus. */
    var onReport: ((String, String, String, Int, Int, Boolean) -> Unit)? = null
    private fun report(op: String, t: T) { runCatching { onReport?.invoke(op, t.id, t.name, t.total, (leftMs(t) / 1000).toInt().coerceAtLeast(0), t.active) } }
    /** Zuletzt gewählte Dauer (s) für „Timer starten“. */
    private var lastDuration = 300
    /** ab 3.4.7b5: Timer in der Timer-Liste des Displays anlegen (Dauer, Name, Antwort ok). null = keine Verbindung. */
    var onCreate: ((Int, String, (Boolean) -> Unit) -> Unit)? = null
    internal const val CREATE_TIMEOUT_MS = 5_000L

    /** ab 3.4.7b8: true = der Lautsprecher übernimmt das Klingeln (Timer-Ende „Lautsprecher“, mit HA verbunden).
     *  Spielt er nicht, schickt die Integration die Ablaufmeldung mit Ton. */
    var speakerRings: () -> Boolean = { false }

    fun onEvent(a: Activity, ev: JSONObject) {
        if (ev.optString("event") == "sync") { sync(ev); return }
        val t = ev.optJSONObject("timer") ?: return
        val id = t.optString("id").ifEmpty { return }
        val name = cleanName(t.optString("name"))
        // ab 3.4.6rc4: Timer eines anderen Displays (Integration spiegelt ihn, origin = dessen Name)
        val origin = ev.optString("origin")
        // ab 3.4.7b5: Timer-Liste, in der der Timer liegt (Integration 3.2.8b3+); eigene ESPHome-Timer: die des Displays
        val entity = ev.optString("entity").ifEmpty { if (origin.isEmpty()) Voice.timerEntity else "" }
        if (timers[id]?.local == true) return  // eigener lokaler Timer kommt nie gespiegelt zurück
        when (ev.optString("event")) {
            "cancelled" -> { timers.remove(id); Notifications.clear(TAG + id) }
            "finished" -> { timers.remove(id); Notifications.clear(TAG + id); speakerEnd() }
            else -> {
                val x = timers.getOrPut(id) { T(id, name, 0, 0, true, 0) }
                x.name = name; x.total = t.optInt("total"); x.left = t.optInt("left"); x.active = t.optBoolean("active", true)
                x.at = SystemClock.elapsedRealtime(); x.origin = origin; x.entity = entity
                // ab 3.4.7rc3: Timer anderer Dienste (Integration 3.2.8rc4) nennen, was die Quelle kann
                // (add/set/pause/cancel); ohne Feld alle Tasten wie bisher
                x.controls = t.optJSONArray("controls")?.let { arr -> (0 until arr.length()).map { arr.optString(it) }.toSet() }
                publish(x)
            }
        }
        AppLog.add("Timer ${ev.optString("event")}: ${name.ifEmpty { id.take(6) }} (${t.optInt("left")} s)")
        schedule()
    }

    /** ab 3.4.7b5: Abgleich nach dem Verbinden (Integration 3.2.8b3+): Timer der Liste [entity], die es dort nicht mehr
     *  gibt (abgelaufen oder gestoppt, während das Display getrennt war, HA neu gestartet), verschwinden. */
    internal fun sync(ev: JSONObject) {
        val entity = ev.optString("entity").ifEmpty { return }
        val ids = ev.optJSONArray("ids")?.let { arr -> (0 until arr.length()).map { arr.optString(it) }.toSet() } ?: return
        val gone = timers.values.filter { !it.local && it.entity == entity && it.id !in ids }.map { it.id }
        gone.forEach { timers.remove(it); Notifications.clear(TAG + it) }
        if (gone.isNotEmpty()) AppLog.add("Timer abgeglichen: ${gone.size} nicht mehr in $entity")
        schedule()
    }

    private fun left(t: T): Int =
        if (!t.active) t.left else (t.left - ((SystemClock.elapsedRealtime() - t.at) / 1000).toInt()).coerceAtLeast(0)

    private fun fmt(s: Int): String {
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    private fun label(name: String) = cleanName(name).ifEmpty { I18n.s(R.string.timer_default) }

    /** ab 3.4.7b7: Artikel/Possessivwort als ganzer Name („den Timer auf 3 Minuten“ → Assist-Name „Den“) = namenlos.
     *  Gleiche Liste wie timer_names.py der Integration; „Den Pizza“ bleibt. */
    private val FILLERS = setOf(
        "der", "die", "das", "den", "dem", "des", "ein", "eine", "einen", "einem", "einer",
        "mein", "meine", "meinen", "meinem", "meiner", "dein", "deine", "deinen", "unser", "unseren",
        "the", "a", "an", "my", "your", "our",
        "le", "la", "les", "l", "un", "une", "mon", "ma", "mes",
        "de", "het", "een", "mijn",
        "el", "los", "las", "una", "mi",
        "il", "lo", "gli", "uno", "mio", "mia")

    fun cleanName(name: String?): String {
        val text = name.orEmpty().trim()
        return if (text.trim(' ', '.', ',', '!', '?', ':', ';', '"', '\'', '„', '“', '”', '«', '»').lowercase() in FILLERS) "" else text
    }

    /** Timer as live activity in the format of the notify service (live_update, chronometer + when_ms, progress). */
    internal fun liveItem(id: String, name: String, total: Int, left: Int, active: Boolean, now: Long = System.currentTimeMillis(),
                          local: Boolean = id.startsWith(LOCAL), origin: String = "", entity: String = "",
                          controls: Set<String>? = null): JSONObject {
        val d = JSONObject().put("live_update", true).put("importance", "low")
            .put("notification_icon", if (active) "mdi:timer-outline" else "mdi:timer-pause-outline")
        if (total > 0) d.put("progress", (left.coerceIn(0, total) * 100L / total).toInt()).put("progress_max", 100)
        // ab 3.4.6rc3: Tasten auch im laufenden Timer (Tippen auf die Aktivität blendet sie ein); die Integration
        // (ab 3.2.7b1) erkennt die Kennung voice_timer:<id> und ändert den laufenden HA-Timer
        fun can(c: String) = controls == null || c in controls
        val acts = org.json.JSONArray()
        if (can("add")) acts.put(JSONObject().put("action", ACT_ADD).put("title", I18n.s(R.string.timer_plus5)).put("duration", 300))
        if (can("set")) acts.put(JSONObject().put("action", ACT_SET).put("title", I18n.s(R.string.timer_remaining) + " …").put("behavior", "duration").put("duration", left.coerceAtLeast(60)))
        // ab 3.4.7b7: anhalten bzw. weiterlaufen lassen (Integration ab 3.2.8b5, lokale Timer in der App)
        if (can("pause")) acts.put(if (active) JSONObject().put("action", ACT_PAUSE).put("title", I18n.s(R.string.timer_pause))
                 else JSONObject().put("action", ACT_RESUME).put("title", I18n.s(R.string.timer_resume)))
        if (can("cancel")) acts.put(JSONObject().put("action", ACT_CANCEL).put("title", I18n.s(R.string.timer_stop)))
        d.put("voice_timer_id", id)
        if (acts.length() > 0) d.put("actions", acts)
        // ab 3.4.7b5: Timer-Liste für „Tippen auf den Timer“ (Karte/Seite/Mehr-Infos); lokale Timer haben keine
        if (entity.isNotEmpty() && !local) d.put("timer_entity", entity)
        val n = JSONObject().put("tag", TAG + id).put("title", label(name)).put("data", d)
        // ab 3.4.7b8: Badge mit Sekunden auch im Lauf (wie angehalten)
        if (active) { d.put("chronometer", true).put("badge_text", "auto").put("badge_seconds", true); n.put("when_ms", now + left * 1000L) }
        else d.put("badge_text", fmt(left))
        // ab 3.4.7b5: Timer aus der Timer-Liste (Geste, Automation, …) zeigen die Dauer statt „Sprach-Timer“
        val running = if (origin.isNotEmpty()) origin else if (local || entity.isNotEmpty()) Notifications.durationLabel(total) else I18n.s(R.string.timer_voice)
        return n.put("message", if (active) running else I18n.s(R.string.timer_paused) + " · " + fmt(left))
    }

    private fun publish(t: T) = Notifications.putLocal(liveItem(t.id, t.name, t.total, left(t), t.active, origin = t.origin, entity = t.entity, controls = t.controls))

    private fun leftMs(t: T): Long = if (!t.active) t.left * 1000L else t.left * 1000L - (SystemClock.elapsedRealtime() - t.at)

    // the bar under the header ticks by itself (chronometer); the progress and the minutes of a badge follow every 10 s;
    // a local timer ends here (exactly on time: the next step waits at most until its end)
    private val step = Runnable {
        timers.values.filter { it.local && it.active && leftMs(it) <= 0 }.toList().forEach { finishLocal(it) }
        timers.values.filter { it.active }.forEach { publish(it) }
        schedule()
    }
    private fun schedule() {
        handler.removeCallbacks(step)
        if (timers.values.none { it.active }) return
        val end = timers.values.filter { it.local && it.active }.minOfOrNull { leftMs(it) } ?: Long.MAX_VALUE
        handler.postDelayed(step, end.coerceIn(50, 10_000))
    }

    // --- lokale Timer (ab 3.4.6rc4) -----------------------------------------------------------------------------

    /** Nach dem Start der App: Einstellungen und laufende lokale Timer laden (abgelaufene enden sofort). */
    fun restore(c: Context) {
        ctx = c.applicationContext
        val p = prefs() ?: return
        lastDuration = p.getInt("last", 300)
        val arr = runCatching { org.json.JSONArray(p.getString("local", "[]")) }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").takeIf { it.startsWith(LOCAL) } ?: continue
            if (timers.containsKey(id)) continue
            // ab 3.4.7b7: angehaltener Timer speichert die Restzeit statt des Endes
            val paused = o.optBoolean("paused")
            val left = if (paused) o.optInt("left") else ((o.optLong("end") - now) / 1000).toInt()
            val t = T(id, o.optString("name"), o.optInt("total"), left.coerceAtLeast(0), !paused, SystemClock.elapsedRealtime(), local = true)
            timers[id] = t
            if (left > 0) { publish(t); report("updated", t) }
        }
        schedule()
    }

    private fun prefs() = ctx?.getSharedPreferences("timers", Context.MODE_PRIVATE)

    /** Nach dem (Neu-)Verbinden: laufende lokale Timer erneut melden (Spiegel-Displays holen sie nach). */
    fun resend() { timers.values.filter { it.local }.forEach { report("updated", it) } }

    private fun save() {
        val now = System.currentTimeMillis()
        val arr = org.json.JSONArray()
        for (t in timers.values.filter { it.local })
            arr.put(JSONObject().put("id", t.id).put("name", t.name).put("total", t.total).apply {
                if (t.active) put("end", now + leftMs(t)) else put("paused", true).put("left", (leftMs(t) / 1000).toInt()) })
        prefs()?.edit()?.putString("local", arr.toString())?.putInt("last", lastDuration)?.apply()
    }

    /** ab 3.4.12a1: lokale Timer für die Lokale Steuerung (id, Name, Restsekunden, läuft). */
    data class Local(val id: String, val name: String, val left: Int, val active: Boolean)
    fun locals(): List<Local> = timers.values.filter { it.local }.map { Local(it.id, label(it.name), (leftMs(it) / 1000).toInt().coerceAtLeast(0), it.active) }
    fun timeText(s: Int): String = fmt(s)

    /** Lokalen Timer starten (Geste, Taste, Einstellungsseite, Test). */
    fun startLocal(seconds: Int, name: String = ""): String {
        val s = seconds.coerceIn(1, 24 * 3600)
        val id = LOCAL + java.lang.Long.toString(System.currentTimeMillis(), 36)
        val t = T(id, name, s, s, true, SystemClock.elapsedRealtime(), local = true)
        timers[id] = t
        lastDuration = s
        publish(t)
        save()
        schedule()
        report("started", t)
        AppLog.add("Timer lokal gestartet: ${label(name)} (${Notifications.durationLabel(s)})")
        return id
    }

    /** „Timer starten“: Dauer per Schieberegler wählen (wie die Timer-Tasten), dann starten. */
    fun pickLocal() {
        Notifications.durationDialog(I18n.s(R.string.timer_start_title), "", lastDuration, R.string.timer_start) { s -> start(s) }
    }

    /** ab 3.4.12a1: Dauer wählen und sicher lokal starten (Lokale Steuerung, auch ohne HA). */
    fun pickLocalOnly() {
        Notifications.durationDialog(I18n.s(R.string.timer_start_title), "", lastDuration, R.string.timer_start) { s -> startLocal(s) }
    }

    /** ab 3.4.7b5: Timer starten – in der Timer-Liste des Displays in HA (zentrale Stelle); ohne Verbindung, ohne
     *  Timer-Liste, bei Fehler oder ohne Antwort binnen [CREATE_TIMEOUT_MS] lokal. */
    fun start(seconds: Int, name: String = "") {
        val s = seconds.coerceIn(1, 24 * 3600)
        lastDuration = s
        save()
        val create = onCreate ?: run { startLocal(s, name); return }
        var done = false
        val fallback = Runnable { if (!done) { done = true; AppLog.add("Timer: keine Antwort von HA → lokal"); startLocal(s, name) } }
        handler.postDelayed(fallback, CREATE_TIMEOUT_MS)
        create(s, name) { ok ->
            handler.post {
                if (done) return@post
                done = true
                handler.removeCallbacks(fallback)
                if (ok) AppLog.add("Timer in HA angelegt: ${label(name)} (${Notifications.durationLabel(s)})")
                else { AppLog.add("Timer: keine Timer-Liste in HA → lokal"); startLocal(s, name) }
            }
        }
    }

    /** Taste an der Live-Aktivität eines lokalen Timers (true = erledigt, nichts an HA). */
    fun localAction(id: String, key: String, duration: Int?): Boolean {
        val t = timers[id]?.takeIf { it.local } ?: return false  // gespiegelter Timer → Integration → Ursprungs-App
        val left = (leftMs(t) / 1000).toInt().coerceAtLeast(0)
        when (key) {
            ACT_ADD -> { val add = (duration ?: 300).coerceIn(1, 4 * 3600); t.left = left + add; t.total += add }
            ACT_SET -> { val d = (duration ?: left).coerceIn(1, 24 * 3600); t.left = d; t.total = maxOf(t.total, d) }
            ACT_PAUSE -> { if (!t.active) return true; t.left = left; t.active = false }
            ACT_RESUME -> { if (t.active) return true; t.left = left; t.active = true }
            ACT_CANCEL -> { report("cancelled", t); timers.remove(id); Notifications.clear(TAG + id); save(); schedule(); AppLog.add("Timer lokal gestoppt: ${label(t.name)}"); return true }
            else -> return false
        }
        t.at = SystemClock.elapsedRealtime()
        publish(t); save(); schedule(); report("updated", t)
        AppLog.add("Timer lokal geändert: ${label(t.name)} (${fmt(t.left)})")
        return true
    }

    /** Ablaufmeldung eines lokalen Timers im Format der Integration (voice_timer_end.end_data). */
    internal fun endItem(id: String, name: String, total: Int, end: Boolean = Voice.timerEnd, sound: String = Voice.timerSound,
                         ring: String = Voice.timerRing, edge: Boolean = Voice.timerEdge): JSONObject? {
        if (!end) return null
        val d = JSONObject().put("live_update", true).put("importance", "high")
            .put("notification_icon", "mdi:timer-alert-outline").put("color", ALERT).put("badge_text", "0:00")
            .put("timer_name", cleanName(name)).put("voice_timer", true)
        // ab 3.4.7rc1: Klingeltöne, eigene Datei, Klingeldauer wie die Integration (timer_sounds.display_data)
        TimerTones.soundData(sound, ring, Voice.timerSoundUrl, d)
        if (edge) d.put("edge_glow", ALERT)
        return JSONObject().put("tag", END_TAG + id.takeLast(8).lowercase()).put("title", I18n.s(R.string.timer_finished_name, label(name)))
            .put("message", if (total > 0) Notifications.durationLabel(total) else "").put("created", System.currentTimeMillis()).put("data", d)
    }

    private fun finishLocal(t: T) {
        timers.remove(t.id)
        Notifications.clear(TAG + t.id)
        save()
        AppLog.add("Timer lokal abgelaufen: ${label(t.name)}")
        endItem(t.id, t.name, t.total, sound = if (speakerRings()) "off" else Voice.timerSound)?.let { n ->
            Notifications.addLocalAlert(n)
            val tag = n.optString("tag")
            handler.postDelayed({ Notifications.clear(tag) }, 600_000)  // wie die Integration: nach 10 min weg
        }
        report("finished", t)
        speakerEnd()
    }

    /** ab 3.4.7b9: Timer-Ende spielt die Integration auf dem Lautsprecher – Gong/Ansage nicht als Musik im Schoner werten. */
    private fun speakerEnd() {
        if (Voice.speakerTimer != "display") AnnounceGuard.block(Voice.speakerEntity, SPEAKER_END_MS)
    }

    /** Test without HA (adb --es voice_timer "90:Nudeln" starts, "done:Nudeln" finishes, "clear" removes all,
     *  ab 3.4.6rc4 "local:90:Nudeln" starts a local timer). */
    fun test(a: Activity, arg: String) {
        val p = arg.split(":", limit = 2)
        val name = p.getOrNull(1).orEmpty()
        when {
            p[0] == "clear" -> { timers.keys.forEach { Notifications.clear(TAG + it) }; timers.clear(); save(); schedule() }
            p[0] == "local" -> startLocal(name.substringBefore(":").toIntOrNull() ?: 60, name.substringAfter(":", ""))
            p[0] == "done" -> onEvent(a, JSONObject().put("event", "finished").put("timer", JSONObject().put("id", "test-$name").put("name", name)))
            else -> p[0].toIntOrNull()?.let { s ->
                onEvent(a, JSONObject().put("event", "started").put("timer",
                    JSONObject().put("id", "test-$name").put("name", name).put("total", s).put("left", s).put("active", true)))
            }
        }
    }
}
