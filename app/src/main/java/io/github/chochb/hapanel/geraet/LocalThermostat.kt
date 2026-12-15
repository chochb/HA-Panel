package io.github.chochb.hapanel

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Thermostat auf dem Display (ab 1.93, HP-083; Integration ab 0.45.0, thermostat.py).
 *
 * Das Display regelt selbst, auch ohne HA: Messwert vom Bluetooth-Sensor (BleSensor), bis zum ersten Funkwert bzw.
 * nach 15 min ohne Funkwert der Zustand des Sensors in HA, zuletzt der eingebaute Sensor. Soll aus Zeitplan und
 * Voreinstellungen (comfort/eco/sleep); manuelle Änderung gilt bis zur nächsten Zeitplan-Grenze. Ohne Messwert oder
 * im Modus „aus“ bleibt das Relais aus. Konfiguration kommt per „set_thermostat_config“ und liegt in Prefs „thermo“;
 * Betrieb (Modus, Voreinstellung, manuelles Soll) ebenfalls dort. Am Display geänderter Zeitplan geht per
 * „hapanel/device/thermostat“ an die Integration (vorgemerkt, wenn getrennt).
 *
 * Für Karten und Dialoge gibt es die lokale Entität [LOCAL_ID] (und die HA-Entität aus der Konfiguration): Panel
 * liefert ihren Zustand von hier und leitet climate-Dienste hierher, damit die Thermostat-Karte auch offline geht.
 */
object LocalThermostat {
    const val LOCAL_ID = "climate.hapanel_thermostat"
    val PRESETS = listOf("comfort", "eco", "sleep")
    /** ab 1.97: „away“ (Abwesend) mit eigener Temperatur; gilt bis zur Aufhebung, nicht in Zeitplan-Blöcken. */
    const val AWAY = "away"
    val TEMPS = PRESETS + AWAY
    val MODES = listOf("schedule") + TEMPS
    val DAYS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
    private const val STALE_MS = 15 * 60_000L
    private const val TICK_MS = 30_000L

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var cfg = JSONObject()
    var mode = "heat"; private set
    var preset = "schedule"; private set
    private var manualTarget: Double? = null
    private var manualUntil = 0L
    private var heating = false
    private var lastSwitch = 0L
    /** Zustand des Sensors in HA (MainActivity setzt es, solange verbunden) */
    @Volatile var haTemp: (() -> Double?)? = null
    @Volatile var haHumidity: (() -> Double?)? = null
    private val listeners = mutableListOf<() -> Unit>()

    val enabled get() = cfg.optBoolean("enabled", false)
    val relay get() = cfg.optInt("relay", 0)
    val sensorEntity: String get() = cfg.optString("sensor")
    const val DISPLAY_SENSOR = "display"
    val haEntity: String get() = cfg.optString("entity_id")
    val offlineFront get() = enabled && cfg.optBoolean("offline_front", true)
    val scheduleEditable get() = cfg.optString("schedule_source", "own") == "own"
    fun config(): JSONObject = cfg

    fun ownsRelay(i: Int) = enabled && i == relay
    fun isEntity(id: String?) = id != null && (id == LOCAL_ID || (haEntity.isNotEmpty() && id == haEntity))

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    private fun prefs() = app?.getSharedPreferences("thermo", Context.MODE_PRIVATE)

    fun start(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        val p = prefs()
        cfg = try { JSONObject(p?.getString("config", null) ?: "{}") } catch (_: Exception) { JSONObject() }
        mode = p?.getString("mode", "heat") ?: "heat"
        preset = p?.getString("preset", "schedule") ?: "schedule"
        manualTarget = p?.getFloat("manual", Float.NaN)?.toDouble()?.takeIf { !it.isNaN() }
        manualUntil = p?.getLong("until", 0L) ?: 0L
        BleSensor.onReading = { main.post { regulate("Messwert") } }
        applyConfig()
        main.postDelayed(tick, 5_000)
    }

    private val tick = object : Runnable {
        override fun run() { BleSensor.retry(); regulate(null); main.postDelayed(this, TICK_MS) }
    }

    private fun saveRuntime() {
        prefs()?.edit()?.putString("mode", mode)?.putString("preset", preset)
            ?.putFloat("manual", manualTarget?.toFloat() ?: Float.NaN)?.putLong("until", manualUntil)?.apply()
    }

    /** Auftrag „set_thermostat_config“ der Integration. */
    fun setConfig(c: JSONObject) {
        val wasOn = enabled; val oldRelay = relay
        cfg = c
        prefs()?.edit()?.putString("config", c.toString())?.apply()
        AppLog.add("Thermostat: Konfiguration (${if (enabled) "an, Relais ${relay + 1}, ${c.optString("kind")} ${c.optString("mac")}" else "aus"})")
        if (wasOn && (!enabled || oldRelay != relay)) { Hardware.setRelayInternal(oldRelay, false); heating = false }
        applyConfig()
        regulate("Konfiguration")
    }

    private fun applyConfig() {
        val ctx = app ?: return
        if (enabled) BleSensor.follow(ctx, cfg.optString("mac"), cfg.optString("kind")) else BleSensor.follow(ctx, "", "")
    }

    // --- Messwert, Zeitplan, Soll ---

    data class Measure(val value: Double, val source: String, val ageS: Long?)

    /** ab 1.95: eingebauter Sensor des Displays als einzige Quelle (Auswahl „display“ in der Integration). */
    val useDisplaySensor get() = sensorEntity == DISPLAY_SENSOR

    /**
     * ab 2.53b1 (Int#34): Korrektur des Sensors in °C (Integration „temp_offset“), gilt für Regelung und Anzeige.
     * ab 3.3.2b7 (#53): −10 … +10; kommt zur Korrektur des eingebauten Sensors ([Hardware.tempOffset]) hinzu.
     */
    val tempOffset: Double get() = cfg.optDouble("temp_offset", 0.0).let { if (it.isNaN()) 0.0 else it.coerceIn(-10.0, 10.0) }

    fun current(): Measure? = rawCurrent()?.let { m -> if (tempOffset == 0.0) m else m.copy(value = m.value + tempOffset) }

    private fun rawCurrent(): Measure? {
        if (useDisplaySensor) return Hardware.displayTemperature()?.let { Measure(it, "display", null) }
        val age = BleSensor.ageSeconds()
        val t = BleSensor.temperature
        if (t != null && age != null && age * 1000 < STALE_MS) return Measure(t, "ble", age)
        haTemp?.invoke()?.let { return Measure(it, "ha", null) }
        if (t != null && age != null && age * 1000 < 4 * STALE_MS) return Measure(t, "ble", age)
        Hardware.displayTemperature()?.let { return Measure(it, "display", null) }
        return null
    }

    fun humidity(): Double? {
        if (useDisplaySensor) return Hardware.displayHumidity()
        val age = BleSensor.ageSeconds()
        if (BleSensor.humidity != null && age != null && age * 1000 < STALE_MS) return BleSensor.humidity
        return haHumidity?.invoke() ?: BleSensor.humidity ?: Hardware.displayHumidity()
    }

    private fun presetTemp(p: String): Double =
        cfg.optJSONObject("presets")?.optDouble(p, Double.NaN)?.takeIf { !it.isNaN() } ?: when (p) { "comfort" -> 22.0; "eco" -> 19.0; AWAY -> 16.0; else -> 18.0 }

    private fun minutes(s: String): Int = s.split(":").let { (it.getOrNull(0)?.toIntOrNull() ?: 0) * 60 + (it.getOrNull(1)?.toIntOrNull() ?: 0) }

    private fun dayIndex(c: Calendar) = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7  // Mo = 0

    fun blocks(day: String): List<Triple<String, String, String>> {
        val a = cfg.optJSONObject("schedule")?.optJSONArray(day) ?: return emptyList()
        return (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { b -> Triple(b.optString(0), b.optString(1), b.optString(2)) } }
    }

    /** Voreinstellung laut Zeitplan zum Zeitpunkt (Standard außerhalb der Blöcke). */
    fun schedulePreset(now: Long = System.currentTimeMillis()): String {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        for ((a, b, p) in blocks(DAYS[dayIndex(c)])) if (m >= minutes(a) && m < minutes(b)) return p
        return cfg.optString("default", "sleep")
    }

    /** Nächste Grenze im Zeitplan (Beginn/Ende eines Blocks), spätestens in 7 Tagen. */
    fun nextBoundary(now: Long = System.currentTimeMillis()): Long {
        val c = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val nowMin = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        for (d in 0..7) {
            val day = Calendar.getInstance().apply { timeInMillis = c.timeInMillis; add(Calendar.DAY_OF_YEAR, d); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0) }
            val marks = blocks(DAYS[dayIndex(day)]).flatMap { listOf(minutes(it.first), minutes(it.second)) }.filter { it in 0..1439 }.sorted()
            val next = marks.firstOrNull { d > 0 || it > nowMin } ?: continue
            return day.timeInMillis + next * 60_000L
        }
        return now + 24 * 3600_000L
    }

    /** Wirksame Voreinstellung (manual läuft an der nächsten Grenze ab). */
    fun effectivePreset(): String {
        if (preset == "manual" && System.currentTimeMillis() >= manualUntil) { preset = "schedule"; manualTarget = null; saveRuntime() }
        return preset
    }

    fun target(): Double? = when (val p = effectivePreset()) {
        "manual" -> manualTarget
        "schedule" -> presetTemp(schedulePreset())
        else -> presetTemp(p)
    }

    // --- Regelung ---

    /** ab 2.54b10 (HP-127): Auslöser der nächsten Schaltung (Bedienung) und letzter Sollwert (Wechsel = Zeitplan). */
    private var pendingCause: String? = null
    private var lastTarget: Double? = null

    fun regulate(reason: String?) {
        if (!enabled) { if (heating) { heating = false }; fireChanged(); return }
        val cur = current()
        val tgt = target()
        val cause = pendingCause ?: if (lastTarget != null && tgt != lastTarget) "schedule" else "sensor"
        pendingCause = null; lastTarget = tgt
        val hyst = cfg.optDouble("hysteresis", 0.3).coerceIn(0.05, 3.0)
        val want = when {
            mode == "off" || cur == null || tgt == null -> false
            cur.value <= tgt - hyst -> true
            cur.value >= tgt + hyst -> false
            else -> heating
        }
        val now = SystemClock.elapsedRealtime()
        // gegen Takten: höchstens alle 60 s schalten (Ausschalten aus Sicherheitsgründen sofort)
        if (want != heating && (!want || now - lastSwitch >= 60_000L || lastSwitch == 0L)) {
            if (Hardware.setRelayInternal(relay, want)) {
                heating = want; lastSwitch = now
                AppLog.add("Thermostat: Heizung ${if (want) "ein" else "aus"} (${cur?.value ?: "kein Messwert"} → ${tgt ?: "aus"}${reason?.let { ", $it" } ?: ""})")
                Trace.add("thermostat", if (want) "heating" else "idle", cause, reason,
                    "${cur?.value?.let { Math.round(it * 10) / 10.0 } ?: "–"} → ${tgt?.let { "$it °C" } ?: "aus"}")
            }
        } else if (want == heating && Hardware.relay(relay) != heating) {
            Hardware.setRelayInternal(relay, heating)  // Relais von außen verstellt (z. B. nach Neustart)
        }
        fireChanged()
    }

    private fun fireChanged() {
        Hardware.notifyChanged()
        listeners.toList().forEach { it() }
    }

    // --- Bedienung (HA-Auftrag „set_thermostat“, Karte, Einstellungsseite) ---

    fun set(newMode: String?, newPreset: String?, newTarget: Double?, source: String = "display"): Boolean {
        if (!enabled) return false
        if (newMode == "heat" || newMode == "off") mode = newMode
        if (newPreset != null && (newPreset == "schedule" || newPreset in TEMPS)) { preset = newPreset; manualTarget = null }
        if (newTarget != null) {
            val min = cfg.optDouble("min_temp", 5.0); val max = cfg.optDouble("max_temp", 30.0)
            manualTarget = newTarget.coerceIn(min, max)
            preset = "manual"
            manualUntil = nextBoundary()
            if (mode == "off") mode = "heat"
        }
        saveRuntime()
        // ab 2.54b10 (HP-127): Änderung mit Auslöser (Display oder HA) ins Ablaufprotokoll
        Trace.add("thermostat", "set", source, null, listOfNotNull(newMode, newPreset, newTarget?.let { "${manualTarget ?: it} °C" }).joinToString(", "))
        pendingCause = source
        regulate("Bedienung")
        return true
    }

    /** Zeitplan/Voreinstellungen am Display geändert: übernehmen und an die Integration melden. */
    fun editLocal(schedule: JSONObject?, presets: JSONObject?, default: String?) {
        if (schedule != null && scheduleEditable) cfg.put("schedule", schedule)
        if (presets != null) cfg.put("presets", presets)
        if (default != null && default in PRESETS) cfg.put("default", default)
        val pend = pending()
        if (schedule != null && scheduleEditable) pend.put("schedule", schedule)
        if (presets != null) pend.put("presets", presets)
        if (default != null) pend.put("default", default)
        prefs()?.edit()?.putString("config", cfg.toString())?.putString("pending", pend.toString())?.apply()
        regulate("Zeitplan")
        onLocalEdit?.invoke()
    }

    var onLocalEdit: (() -> Unit)? = null
    fun pending(): JSONObject = try { JSONObject(prefs()?.getString("pending", null) ?: "{}") } catch (_: Exception) { JSONObject() }
    fun clearPending() { prefs()?.edit()?.remove("pending")?.apply() }

    // --- Zustand für die Integration und die Karte ---

    fun action(): String = if (mode == "off") "off" else if (heating) "heating" else "idle"

    fun state(): JSONObject? {
        if (!enabled) return null
        val cur = current()
        val o = JSONObject().put("mode", mode).put("preset", effectivePreset()).put("action", action())
            .put("target", target() ?: JSONObject.NULL).put("current", cur?.value?.let { Math.round(it * 10) / 10.0 } ?: JSONObject.NULL)
            .put("source", cur?.source ?: "").put("humidity", humidity()?.let { Math.round(it).toDouble() } ?: JSONObject.NULL)
        BleSensor.ageSeconds()?.let { o.put("age", it) }
        BleSensor.problem?.let { o.put("problem", it) }
        if (preset == "manual") o.put("until", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", java.util.Locale.ROOT).format(java.util.Date(manualUntil)))
        return o
    }

    /** Zustand als Entität (Thermostat-Karte, Detail-Dialog). */
    fun entityState(): EntityState? {
        if (!enabled) return null
        val cur = current()
        val a = JSONObject()
            .put("hvac_modes", JSONArray(listOf("heat", "off")))
            .put("preset_modes", JSONArray(MODES))
            .put("preset_mode", effectivePreset())
            .put("hvac_action", action())
            .put("min_temp", cfg.optDouble("min_temp", 5.0)).put("max_temp", cfg.optDouble("max_temp", 30.0))
            .put("target_temp_step", 0.5)
            .put("supported_features", 1 or 16 or 128 or 256)
            .put("friendly_name", "Thermostat")
        cur?.let { a.put("current_temperature", Math.round(it.value * 10) / 10.0) }
        humidity()?.let { a.put("current_humidity", Math.round(it).toDouble()) }
        target()?.let { a.put("temperature", it) }
        return EntityState(mode, a, System.currentTimeMillis() / 1000.0)
    }

    /** climate-Dienst für die lokale Entität. */
    fun handleService(service: String, data: JSONObject, source: String = "display"): Boolean = when (service) {
        "set_temperature" -> data.optDouble("temperature", Double.NaN).takeIf { !it.isNaN() }?.let { set(null, null, it, source) } ?: false
        "set_hvac_mode" -> set(data.optString("hvac_mode"), null, null, source)
        "set_preset_mode" -> set(null, data.optString("preset_mode"), null, source)
        "turn_on" -> set("heat", null, null, source)
        "turn_off" -> set("off", null, null, source)
        "toggle" -> set(if (mode == "off") "heat" else "off", null, null, source)
        else -> false
    }
}
