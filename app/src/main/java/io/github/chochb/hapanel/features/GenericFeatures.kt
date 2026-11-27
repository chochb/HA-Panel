package io.github.chochb.hapanel

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

// Kachelfunktionen: Allgemein (Schalter, Zähler, Timer, Update, Taste, Auswahl, Zahl, Verlauf)

object ToggleFeature : FeatureType {
    override val types = setOf("toggle")
    override val specs = mapOf(
        "toggle" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            // Symbole je Domäne wie hui-toggle-card-feature (DOMAIN_ICONS), sonst Ein/Aus
            val (on, off) = when (d) {
                "light" -> "mdi:lightbulb-on" to "mdi:lightbulb-off"; "fan" -> "mdi:fan" to "mdi:fan-off"
                "siren" -> "mdi:volume-high" to "mdi:volume-off"; else -> "mdi:power" to "mdi:power-off"
            }
            HaSwitch(ctx, on, off) { p.toggle(id) }.also { s ->
            p.bind(id, own) { s.color = col(); s.checked = StateColor.isActive(id, st()) }
        }
    } }
}

object CounterActionsFeature : FeatureType {
    override val types = setOf("counter-actions")
    override val specs = mapOf(
        "counter-actions" to """["actions"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            val acts = cfgList("actions") ?: listOf("decrement", "reset", "increment")
            HaUi.group(ctx, acts.mapNotNull { c ->
                when (c) {
                    "increment" -> HaUi.button(ctx, "mdi:plus") { call("counter.increment") }
                    "decrement" -> HaUi.button(ctx, "mdi:minus") { call("counter.decrement") }
                    "reset" -> HaUi.button(ctx, "mdi:restore") { call("counter.reset") }
                    else -> null
                }
            })
    } }
}

object TimerActionsFeature : FeatureType {
    override val types = setOf("timer-actions")
    override val specs = mapOf(
        "timer-actions" to """["actions"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            // actions: Auswahl/Reihenfolge aus start_pause, cancel, finish (HA-Standard alle drei)
            val acts = f.optJSONArray("actions")?.toList() ?: listOf("start_pause", "cancel", "finish")
            HaUi.group(ctx, acts.mapNotNull { a0 -> when (a0) {
                "start_pause", "start", "pause" -> HaUi.button(ctx, "mdi:play") { call(if (st()?.state == "active") "timer.pause" else "timer.start") }.also { b ->
                    p.bind(id, own) { b.text = Mdi.glyph(if (st()?.state == "active") "mdi:pause" else "mdi:play") } }
                "cancel" -> HaUi.button(ctx, "mdi:stop") { call("timer.cancel") }
                "finish" -> HaUi.button(ctx, "mdi:check") { call("timer.finish") }
                else -> null
            } })
    } }
}

object UpdateActionsFeature : FeatureType {
    override val types = setOf("update-actions")
    override val specs = mapOf(
        "update-actions" to """["backup"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            // backup: yes = mit Sicherung (nur wenn das Update es kann, Funktion 8), no/ask = ohne (ask fragt im Detaildialog)
            val backup = f.optString("backup", "ask")
            HaUi.group(ctx, listOf(HaUi.button(ctx, null, I18n.s(R.string.install)) {
                if (backup == "ask" && (a().optInt("supported_features") and 8) != 0) MoreInfo.show(p, id)
                else call("update.install", if (backup == "yes" && (a().optInt("supported_features") and 8) != 0) JSONObject().put("backup", true) else JSONObject())
            }.also { b ->
            p.bind(id, own) { val on = st()?.state == "on"; b.isEnabled = on; b.alpha = if (on) 1f else 0.5f }
        }))
    } }
}

object ButtonFeature : FeatureType {
    override val types = setOf("button")
    override val specs = mapOf(
        "button" to """["action_name", "data"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            val svc = when (d) { "script" -> "script.turn_on"; "scene" -> "scene.turn_on"; "input_button" -> "input_button.press"; "button" -> "button.press"; else -> "homeassistant.toggle" }
            HaUi.group(ctx, listOf(HaUi.button(ctx, null, f.optString("action_name").ifEmpty { if (d == "button" || d == "input_button") I18n.s(R.string.press) else I18n.s(R.string.run) }) { call(svc, f.optJSONObject("data") ?: JSONObject()) }))
    } }
}

object SelectOptionsFeature : FeatureType {
    override val types = setOf("select-options")
    override val specs = mapOf(
        "select-options" to """["options", "style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.option), "options", { st()?.state }, "options", false, emptyMap(), emptyMap(), "mdi:format-list-bulleted") {
            call("$d.select_option", JSONObject().put("option", it))
        }
    } }
}

object NumericInputFeature : FeatureType {
    override val types = setOf("numeric-input")
    override val specs = mapOf(
        "numeric-input" to """["style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            if (f.optString("style") == "slider") slider({
                val lo = a().optDouble("min", 0.0); val hi = a().optDouble("max", 100.0)
                val v = st()?.state?.toDoubleOrNull() ?: lo
                if (hi > lo) ((v - lo) / (hi - lo)).toFloat() else 0f
            }) { fr ->
                val lo = a().optDouble("min", 0.0); val hi = a().optDouble("max", 100.0); val step = a().optDouble("step", 1.0)
                val v = (Math.round((lo + fr * (hi - lo)) / step) * step).coerceIn(lo, hi)
                call("$d.set_value", JSONObject().put("value", v))
            } else numberButtons(id, p, own, null, "min", "max", 0.0, 100.0, { a().optDouble("step", 1.0) },
                { a().optString("unit_of_measurement") }) { v -> call("$d.set_value", JSONObject().put("value", v)) }
    } }
}

object TrendGraphFeature : FeatureType {
    override val types = setOf("trend-graph")
    override val specs = mapOf(
        "trend-graph" to """["hours_to_show", "detail"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            if (d == "sensor") TrendGraph(p, id, f) { col() } else null
    } }
}
