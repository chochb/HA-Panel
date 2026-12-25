package io.github.chochb.hapanel

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** Kachelfunktionen nach HA (hui-*-card-feature), Aufbau über die [FeatureRegistry]. Unbekannte Typen liefern null. Farbe = Kachelfarbe (--feature-color), folgt dem Zustand. */
object Features {
    /** Typen, die die App darstellen kann. */
    val SUPPORTED: Set<String> get() = FeatureRegistry.types

    internal val PRESET_ICON = mapOf("none" to "mdi:circle-medium", "eco" to "mdi:leaf", "away" to "mdi:account-arrow-right",
        "boost" to "mdi:rocket-launch", "comfort" to "mdi:sofa", "home" to "mdi:home", "sleep" to "mdi:bed", "activity" to "mdi:motion-sensor",
        // ab 1.93 (HP-083): Thermostat des Displays
        "schedule" to "mdi:calendar-clock", "manual" to "mdi:hand-back-right")
    internal val PRESET_TEXT = mapOf("none" to "Keine", "eco" to "Eco", "away" to "Abwesend", "boost" to "Boost", "comfort" to "Komfort",
        "home" to "Zuhause", "sleep" to "Schlafen", "activity" to "Aktivität",
        "schedule" to "Zeitplan", "manual" to "Manuell")
    internal val FAN_ICON = mapOf("on" to "mdi:fan", "off" to "mdi:fan-off", "auto" to "mdi:fan-auto", "low" to "mdi:speedometer-slow",
        "medium" to "mdi:speedometer-medium", "middle" to "mdi:speedometer-medium", "high" to "mdi:speedometer", "focus" to "mdi:target", "diffuse" to "mdi:weather-windy", "top" to "mdi:fan-chevron-up")
    internal val FAN_TEXT = mapOf("on" to "An", "off" to "Aus", "auto" to "Auto", "low" to "Niedrig", "medium" to "Mittel", "middle" to "Mittel",
        "high" to "Hoch", "focus" to "Fokus", "diffuse" to "Diffus", "top" to "Oben")
    internal val SWING_ICON = mapOf("off" to "mdi:arrow-oscillating-off", "on" to "mdi:arrow-oscillating", "vertical" to "mdi:arrow-up-down",
        "horizontal" to "mdi:arrow-left-right", "both" to "mdi:arrow-all")
    /** ab 3.3.6b4: climate/icons.json swing_horizontal_mode (on = mdi:arrow-expand-horizontal). */
    internal val SWING_H_ICON = mapOf("off" to "mdi:arrow-oscillating-off", "on" to "mdi:arrow-expand-horizontal")
    internal val SWING_TEXT = mapOf("off" to "Aus", "on" to "An", "vertical" to "Vertikal", "horizontal" to "Horizontal", "both" to "Beide")
    internal val WH_ICON = mapOf("off" to "mdi:power", "eco" to "mdi:leaf", "electric" to "mdi:lightning-bolt", "gas" to "mdi:fire-circle",
        "heat_pump" to "mdi:heat-wave", "high_demand" to "mdi:finance", "performance" to "mdi:rocket-launch")
    internal val WH_TEXT = mapOf("off" to "Aus", "eco" to "Eco", "electric" to "Elektrisch", "gas" to "Gas", "heat_pump" to "Wärmepumpe",
        "high_demand" to "Hoher Bedarf", "performance" to "Leistung")
    internal val ALARM = linkedMapOf(
        "armed_home" to Triple("mdi:home", "Zuhause", "alarm_arm_home"), "armed_away" to Triple("mdi:lock", "Abwesend", "alarm_arm_away"),
        "armed_night" to Triple("mdi:moon-waning-crescent", "Nacht", "alarm_arm_night"), "armed_vacation" to Triple("mdi:airplane", "Urlaub", "alarm_arm_vacation"),
        "armed_custom_bypass" to Triple("mdi:shield", "Benutzerdefiniert", "alarm_arm_custom_bypass"), "disarmed" to Triple("mdi:shield-off", "Unscharf", "alarm_disarm"))

    internal fun cap(s: String) = s.replace('_', ' ').replaceFirstChar { it.uppercase() }

    /** ab 3.4.4b4 (#83): Stile der Karte für diese Funktion (card_mod/UIX) gelten wie CSS-Variablen am Element. */
    fun create(f: JSONObject, id: String, p: Panel, own: MutableList<() -> Unit>? = null, cfgColor: String? = null): View? {
        val type = f.optString("type")
        return Theme.withVars(CardMod.featureVars(type)) { FeatureRegistry.of(type)?.create(FeatureCtx(f, id, p, own, cfgColor)) }
    }

    /** Favoriten aus der Entitaets-Registry (options.<domain>.<key>), eine Taste je Eintrag. */
    internal fun favorites(id: String, p: Panel, own: MutableList<() -> Unit>?, domain: String, key: String,
                          defaults: (() -> JSONArray?)? = null, make: (Any, LinearLayout) -> View?): View {
        val ctx = p.act
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        p.subscription { c ->
            c.request(JSONObject().put("type", "config/entity_registry/get").put("entity_id", id)) { ok, msg ->
                // Ohne gespeicherte Favoriten: Vorgabe wie HA (computeDefaultFavoriteColors), sonst nichts
                val favs = (if (ok) msg.optJSONObject("result")?.optJSONObject("options")?.optJSONObject(domain)?.optJSONArray(key) else null)
                    ?: defaults?.invoke() ?: return@request
                row.removeAllViews()
                for (i in 0 until favs.length()) {
                    val v = make(favs.get(i), row) ?: continue
                    row.addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (row.childCount > 0) marginStart = ctx.dpi(HaUi.GAP) })
                }
            }
        }
        return row
    }

    /** Zielwert mit Minus/Plus, gesendet 1 s nach der letzten Aenderung (wie HA). attr null = Zustand. */
    internal fun numberButtons(id: String, p: Panel, own: MutableList<() -> Unit>?, attr: String?, minKey: String, maxKey: String,
                              minDef: Double, maxDef: Double, step: () -> Double, unit: () -> String, send: (Double) -> Unit): View {
        val ctx = p.act
        var value = Double.NaN
        var local = false
        lateinit var nb: HaNumberButtons
        fun render() {
            val s = step(); val dec = if (s >= 1.0) 0 else if (s >= 0.1) 1 else 2
            nb.value.text = if (value.isNaN()) "–" else Ha.noNegZero(String.format(I18n.locale, "%.${dec}f", value)) + unit().let { if (it.isEmpty()) "" else " $it" }
        }
        val sender = Runnable { local = false; if (!value.isNaN()) send(value) }
        nb = HaNumberButtons(ctx) { dir ->
            val a = p.state(id)?.attrs ?: return@HaNumberButtons
            if (value.isNaN()) return@HaNumberButtons
            value = (value + dir * step()).coerceIn(a.optDouble(minKey, minDef), a.optDouble(maxKey, maxDef))
            local = true; render()
            nb.removeCallbacks(sender); nb.postDelayed(sender, 1000)
        }
        p.bind(id, own) {
            if (!local) {
                val st = p.state(id)
                value = if (attr == null) st?.state?.toDoubleOrNull() ?: Double.NaN else st?.attrs?.optDouble(attr, Double.NaN) ?: Double.NaN
            }
            render()
        }
        return nb
    }

    /** Naeherung Farbtemperatur -> RGB fuer Favoriten-Kreise. */
    internal fun kelvin(k: Int): Int = kelvinRgb(k).let { Color.rgb(it[0], it[1], it[2]) }

    /** temperature2rgb (HA common/color/convert-light-color.ts), gerundet, ohne android.graphics. */
    internal fun kelvinRgb(k: Int): IntArray {
        val t = k / 100.0
        val r = if (t <= 66) 255.0 else 329.698727446 * Math.pow(t - 60, -0.1332047592)
        val g = if (t <= 66) 99.4708025861 * Math.log(t) - 161.1195681661 else 288.1221695283 * Math.pow(t - 60, -0.0755148492)
        val b = if (t >= 66) 255.0 else if (t <= 19) 0.0 else 138.5177312231 * Math.log(t - 10) - 305.0447927307
        return intArrayOf(Math.round(r.coerceIn(0.0, 255.0)).toInt(), Math.round(g.coerceIn(0.0, 255.0)).toInt(), Math.round(b.coerceIn(0.0, 255.0)).toInt())
    }
}

fun JSONArray?.toList(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }
