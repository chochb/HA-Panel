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
            buttons(listOf("mdi:arrow-up" to { call("cover.open_cover") }, "mdi:stop" to { call("cover.stop_cover") },
            "mdi:arrow-down" to { call("cover.close_cover") }))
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
            slider({ a().optDouble("current_position", 0.0).toFloat() / 100f }) { fr ->
            call("cover.set_cover_position", JSONObject().put("position", (fr * 100).roundToInt()))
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

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            val t = f.optString("type")
            val tilt = t == "cover-tilt-favorite"; val valve = t == "valve-position-favorite"
            favorites(id, p, own, if (valve) "valve" else "cover", if (tilt) "favorite_tilt_positions" else "favorite_positions") { fav, _ ->
                val pos = (fav as? Number)?.toInt() ?: return@favorites null
                HaUi.button(ctx, null, "$pos %") {
                    when {
                        tilt -> call("cover.set_cover_tilt_position", JSONObject().put("tilt_position", pos))
                        valve -> call("valve.set_valve_position", JSONObject().put("position", pos))
                        else -> call("cover.set_cover_position", JSONObject().put("position", pos))
                    }
                }
            }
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
