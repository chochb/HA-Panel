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
                val fullyOpen = pos?.let { it == 100 } ?: (st?.state == "open")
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
            slider({ a().optDouble("current_tilt_position", 0.0).toFloat() / 100f }) { fr ->
            call("cover.set_cover_tilt_position", JSONObject().put("tilt_position", (fr * 100).roundToInt()))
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
            buttons(listOf("mdi:valve-open" to { call("valve.open_valve") }, "mdi:stop" to { call("valve.stop_valve") },
            "mdi:valve-closed" to { call("valve.close_valve") }))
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
