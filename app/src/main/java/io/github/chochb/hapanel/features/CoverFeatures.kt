package io.github.chochb.hapanel

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

// Kachelfunktionen: Rollladen und Ventile

object CoverOpenCloseFeature : FeatureType {
    override val types = setOf("cover-open-close")
    override val specs = mapOf(
        "cover-open-close" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            val g = buttons(listOf("mdi:arrow-up" to { call("cover.open_cover") }, "mdi:stop" to { call("cover.stop_cover") },
            "mdi:arrow-down" to { call("cover.close_cover") }))
            // Tasten deaktiviert wie canOpen/canClose/canStop (data/cover.ts)
            p.bind(id, own) {
                val st = st()
                val unav = st == null || st.state == "unavailable"
                val assumed = a().optBoolean("assumed_state")
                val pos = if (a().has("current_position")) a().optInt("current_position") else null
                val fullyOpen = CoverState.fullyOpen(st)
                val fullyClosed = pos?.let { it == 0 } ?: (st?.state == "closed")
                setDisabled(g.getChildAt(0), unav || !(assumed || (!fullyOpen && st?.state != "opening")))
                setDisabled(g.getChildAt(1), unav)
                setDisabled(g.getChildAt(2), unav || !(assumed || (!fullyClosed && st?.state != "closing")))
            }
            g
    } }
}

object CoverTiltFeature : FeatureType {
    override val types = setOf("cover-tilt")
    override val specs = mapOf(
        "cover-tilt" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            buttons(listOf("mdi:arrow-top-right" to { call("cover.open_cover_tilt") }, "mdi:stop" to { call("cover.stop_cover_tilt") },
            "mdi:arrow-bottom-left" to { call("cover.close_cover_tilt") }))
    } }
}

object CoverPositionFeature : FeatureType {
    override val types = setOf("cover-position")
    override val specs = mapOf(
        "cover-position" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            // wie hui-cover-position-card-feature (HA 2026.12): geschlossen in der Farbe von „offen“ statt grau
            // (--state-cover-inactive-color = openColor), Griff immer sichtbar (show-handle) – sonst fehlte bei 0 % die Spur (#25)
            HaSlider(ctx) { fr -> call("cover.set_cover_position", JSONObject().put("position", (fr * 100).roundToInt())) }.also { s ->
                s.showHandle = true
                p.bind(id, own) {
                    val st = st()
                    s.color = if (cfgColor.isNullOrEmpty() && st != null && st.state != "unavailable" && !StateColor.isActive(id, st))
                        StateColor.stateColor(id, EntityState("open", st.attrs)) ?: StateColor.ICON else col()
                    s.set(if (StateColor.isActive(id, st)) a().optDouble("current_position", 0.0).toFloat() / 100f else 0f)
                }
            }
    } }
}

object CoverTiltPositionFeature : FeatureType {
    override val types = setOf("cover-tilt-position")
    override val specs = mapOf(
        "cover-tilt-position" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            // ab 3.3.6b4 wie HA: Cursor statt Füllung, umgekehrt (offen links), Lamellen-Verlauf (computeTiltGradient), geschlossen in der Farbe von „offen“
            slider({ 1f - a().optDouble("current_tilt_position", 0.0).toFloat() / 100f }) { fr ->
            call("cover.set_cover_tilt_position", JSONObject().put("tilt_position", ((1f - fr) * 100).roundToInt()))
        }.also { s ->
            s.cursor = true
            p.bind(id, own) {
                if (st()?.state == "closed") StateColor.stateColor(id, EntityState("open", a()))?.let { s.color = it }
                s.slats = tiltSlats(a())
            }
        }
    } }
}

object CoverPositionFavoriteFeature : FeatureType {
    override val types = setOf("cover-position-favorite", "cover-tilt-favorite", "valve-position-favorite")
    override val specs = mapOf(
        "cover-position-favorite" to """[]""",
        "cover-tilt-favorite" to """[]""",
        "valve-position-favorite" to """[]""",
    )

    /** HA hui-…-favorite-card-feature: ha-control-select, Beschriftung „25%“, aktuelle Position ausgewählt, Farbe des Zustands. */
    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            val t = f.optString("type")
            val tilt = t == "cover-tilt-favorite"; val valve = t == "valve-position-favorite"
            val attr = if (tilt) "current_tilt_position" else "current_position"
            val seg = HaSegmented(ctx)
            var favs: List<Int> = emptyList()
            fun render() {
                val cur = a().takeIf { it.has(attr) }?.optInt(attr)?.toString()
                seg.set(favs.map { Triple(it.toString(), null, "$it%") }, cur, { col() }) { v ->
                    val pos = v.toInt()
                    when {
                        tilt -> call("cover.set_cover_tilt_position", JSONObject().put("tilt_position", pos))
                        valve -> call("valve.set_valve_position", JSONObject().put("position", pos))
                        else -> call("cover.set_cover_position", JSONObject().put("position", pos))
                    }
                }
            }
            val key = if (tilt) "favorite_tilt_positions" else "favorite_positions"
            p.subscription { cl ->
                cl.request(JSONObject().put("type", "config/entity_registry/get").put("entity_id", id)) { ok, msg ->
                    if (!ok) return@request
                    val arr = msg.optJSONObject("result")?.optJSONObject("options")?.optJSONObject(if (valve) "valve" else "cover")?.optJSONArray(key) ?: return@request
                    favs = (0 until arr.length()).mapNotNull { (arr.opt(it) as? Number)?.toInt() }
                    render()
                }
            }
            p.bind(id, own) { render() }
            seg
    } }
}

object ValveOpenCloseFeature : FeatureType {
    override val types = setOf("valve-open-close")
    override val specs = mapOf(
        "valve-open-close" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            // wie hui-valve-open-close-card-feature: Schalter (offen/zu); nur bei assumed_state oder unknown
            // Tasten Schließen, Stopp, Öffnen – jeweils nur, wenn das Ventil sie kann (OPEN 1, CLOSE 2, STOP 8)
            val box = android.widget.FrameLayout(ctx)
            val sw = HaSwitch(ctx, "mdi:valve-open", "mdi:valve-closed") {
                val open = st()?.state in setOf("open", "opening", "closing")
                call(if (open) "valve.close_valve" else "valve.open_valve")
            }
            var group: View? = null
            var groupKey = -1
            box.addView(sw, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
            p.bind(id, own) {
                val s = st(); val sf = a().optInt("supported_features")
                val asButtons = a().optBoolean("assumed_state") || s?.state == "unknown"
                sw.visibility = if (asButtons) View.GONE else View.VISIBLE
                sw.color = col(); sw.checked = s?.state in setOf("open", "opening", "closing")
                if (asButtons && groupKey != sf) {
                    group?.let { box.removeView(it) }
                    group = HaUi.group(ctx, listOfNotNull(
                        if (sf and 2 != 0) HaUi.button(ctx, "mdi:valve-closed") { call("valve.close_valve") } else null,
                        if (sf and 8 != 0) HaUi.button(ctx, "mdi:stop") { call("valve.stop_valve") } else null,
                        if (sf and 1 != 0) HaUi.button(ctx, "mdi:valve-open") { call("valve.open_valve") } else null,
                    )).also { box.addView(it, android.widget.FrameLayout.LayoutParams(MATCH, MATCH)) }
                    groupKey = sf
                }
                group?.visibility = if (asButtons) View.VISIBLE else View.GONE
            }
            box
    } }
}

object ValvePositionFeature : FeatureType {
    override val types = setOf("valve-position")
    override val specs = mapOf(
        "valve-position" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            slider({ a().optDouble("current_position", 0.0).toFloat() / 100f }) { fr ->
            call("valve.set_valve_position", JSONObject().put("position", (fr * 100).roundToInt()))
        }
    } }
}

/** HA computeTiltGradient (hui-cover-tilt-position-card-feature): 24 Lamellen, Breite 0,2 + 0,8 × Geschlossenheit; von links nach rechts. */
internal fun tiltSlats(a: JSONObject): FloatArray {
    val n = 24
    val start = if (a.has("tilt_start_angle") && !a.isNull("tilt_start_angle")) a.optDouble("tilt_start_angle") else null
    val end = if (a.has("tilt_end_angle") && !a.isNull("tilt_end_angle")) a.optDouble("tilt_end_angle") else null
    val open = if (a.has("open_tilt_position") && !a.isNull("open_tilt_position")) a.optDouble("open_tilt_position") else 100.0
    val out = FloatArray(n)
    for (i in 0 until n) {
        val tilt = (i + 0.5) / n * 100
        val angle = when {
            start != null && end != null -> start + (end - start) * tilt / 100
            tilt <= open -> if (open == 0.0) 0.0 else -90 * (open - tilt) / open
            else -> 90 * (tilt - open) / (100 - open)
        }
        val closedness = 1 - (1 - minOf(1.0, kotlin.math.abs(angle) / 90))
        // Gradient „to left“: Lamelle i liegt von rechts gezählt an Stelle i
        out[n - 1 - i] = (0.2 + 0.8 * closedness).toFloat()
    }
    return out
}

/** ab 3.4.9b2: isFullyOpen (data/cover.ts, HA-Frontend 20261230.0): mit Position nur bei 100; ohne Position nur „open“
 *  ohne Stopp-Funktion – ein unterwegs angehaltener Rollladen meldet auch „open“, Auf bleibt dann bedienbar. */
object CoverState {
    const val STOP = 8
    fun fullyOpen(state: String?, attrs: JSONObject?): Boolean {
        if (attrs != null && attrs.has("current_position")) return !attrs.isNull("current_position") && attrs.optDouble("current_position") == 100.0
        return state == "open" && ((attrs?.optInt("supported_features") ?: 0) and STOP) == 0
    }
    fun fullyOpen(st: EntityState?): Boolean = fullyOpen(st?.state, st?.attrs)
}
