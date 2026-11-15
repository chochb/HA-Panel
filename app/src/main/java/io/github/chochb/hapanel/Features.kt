package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** Tile-Features (Bedienelemente). Unbekannte Typen liefern null. */
object Features {
    fun create(f: JSONObject, id: String, p: Panel, own: MutableList<() -> Unit>? = null): View? {
        val ctx = p.act
        return when (f.optString("type")) {
            "light-brightness" -> Slider(ctx) { fr ->
                val pct = (fr * 100).roundToInt()
                if (pct <= 0) p.callEntity("light.turn_off", id)
                else p.callEntity("light.turn_on", id, JSONObject().put("brightness_pct", pct))
            }.also { s ->
                p.bind(id, own) {
                    val st = p.state(id)
                    s.set(if (st?.state == "on") (st.attrs.optDouble("brightness", 255.0) / 255.0).toFloat() else 0f)
                }
            }

            "cover-open-close" -> buttonRow(ctx, listOf(
                iconButton(ctx, "mdi:arrow-up") { p.callEntity("cover.open_cover", id) },
                iconButton(ctx, "mdi:stop") { p.callEntity("cover.stop_cover", id) },
                iconButton(ctx, "mdi:arrow-down") { p.callEntity("cover.close_cover", id) },
            ))

            "cover-position" -> Slider(ctx) { fr ->
                p.callEntity("cover.set_cover_position", id, JSONObject().put("position", (fr * 100).roundToInt()))
            }.also { s ->
                s.color = 0xFF9C7CF4.toInt()
                p.bind(id, own) { s.set((p.state(id)?.attrs?.optDouble("current_position", 0.0) ?: 0.0).toFloat() / 100f) }
            }

            "media-player-playback" -> {
                val ctrls = f.optJSONArray("controls")?.let { a -> (0 until a.length()).map { a.optString(it) } }
                    ?: listOf("previous", "play_pause", "next")
                val views = ArrayList<View>()
                for (c in ctrls) {
                    val (icon, svc) = when (c) {
                        "previous" -> "mdi:skip-previous" to "media_previous_track"
                        "next" -> "mdi:skip-next" to "media_next_track"
                        "play_pause" -> "mdi:play-pause" to "media_play_pause"
                        "play" -> "mdi:play" to "media_play"
                        "pause" -> "mdi:pause" to "media_pause"
                        "stop" -> "mdi:stop" to "media_stop"
                        "turn_on" -> "mdi:power" to "turn_on"
                        "turn_off" -> "mdi:power" to "turn_off"
                        "volume_up" -> "mdi:volume-plus" to "volume_up"
                        "volume_down" -> "mdi:volume-minus" to "volume_down"
                        else -> continue
                    }
                    val b = iconButton(ctx, icon) { p.callEntity("media_player.$svc", id) }
                    if (c == "play_pause") p.bind(id, own) {
                        b.text = Mdi.glyph(if (p.state(id)?.state == "playing") "mdi:pause" else "mdi:play")
                    }
                    views += b
                }
                buttonRow(ctx, views)
            }

            "media-player-volume-buttons" -> {
                val step = f.optInt("step", 5) / 100.0
                var local = Double.NaN
                fun vol(dir: Int) {
                    val cur = p.state(id)?.attrs?.optDouble("volume_level", Double.NaN) ?: Double.NaN
                    val base = if (!local.isNaN()) local else cur
                    if (base.isNaN()) { p.callEntity(if (dir > 0) "media_player.volume_up" else "media_player.volume_down", id); return }
                    local = (base + dir * step).coerceIn(0.0, 1.0)
                    p.callEntity("media_player.volume_set", id, JSONObject().put("volume_level", local))
                }
                p.bind(id, own) { local = Double.NaN }
                buttonRow(ctx, listOf(iconButton(ctx, "mdi:volume-minus") { vol(-1) }, iconButton(ctx, "mdi:volume-plus") { vol(1) }))
            }

            "media-player-volume-slider" -> Slider(ctx) { fr ->
                p.callEntity("media_player.volume_set", id, JSONObject().put("volume_level", fr.toDouble()))
            }.also { s ->
                s.color = 0xFF4FC3F7.toInt()
                p.bind(id, own) { s.set((p.state(id)?.attrs?.optDouble("volume_level", 0.0) ?: 0.0).toFloat()) }
            }

            "climate-hvac-modes" -> {
                val only = f.optJSONArray("hvac_modes")?.let { a -> (0 until a.length()).map { a.optString(it) } }
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                p.bind(id, own) {
                    val st = p.state(id)
                    val avail = st?.attrs?.optJSONArray("hvac_modes").toList()
                    row.removeAllViews()
                    for (m in (only ?: avail).filter { avail.isEmpty() || it in avail }) {
                        val b = iconButton(ctx, Ha.HVAC_ICON[m] ?: "mdi:thermostat") {
                            p.callEntity("climate.set_hvac_mode", id, JSONObject().put("hvac_mode", m))
                        }
                        if (st?.state == m) (Thermostat.MODE_COLOR[m] ?: C.BTN_ACTIVE).let { col -> b.background = pressBg(ctx, col, col) }
                        row.addView(b, LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (row.childCount > 0) marginStart = ctx.dpi(6) })
                    }
                }
                row
            }

            "target-temperature" -> targetTemp(id, p, own)

            "toggle" -> iconButton(ctx, "mdi:power") { p.toggle(id) }

            "cover-position-favorite", "cover-tilt-favorite" -> {
                // Favoriten stehen in der Entitaets-Registry (options.cover.favorite_positions)
                val tilt = f.optString("type") == "cover-tilt-favorite"
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                p.subscription { c ->
                    c.request(JSONObject().put("type", "config/entity_registry/get").put("entity_id", id)) { ok, msg ->
                        if (!ok) return@request
                        val favs = msg.optJSONObject("result")?.optJSONObject("options")?.optJSONObject("cover")
                            ?.optJSONArray(if (tilt) "favorite_tilt_positions" else "favorite_positions") ?: return@request
                        row.removeAllViews()
                        for (i in 0 until favs.length()) {
                            val pos = favs.optInt(i)
                            val b = TextView(ctx).apply {
                                text = "$pos %"; textSize = 14f; setTextColor(C.TEXT); gravity = Gravity.CENTER
                                background = pressBg(ctx, C.BTN, C.BTN_ACTIVE); isClickable = true
                                setOnClickListener {
                                    if (tilt) p.callEntity("cover.set_cover_tilt_position", id, JSONObject().put("tilt_position", pos))
                                    else p.callEntity("cover.set_cover_position", id, JSONObject().put("position", pos))
                                }
                            }
                            row.addView(b, LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (i > 0) marginStart = ctx.dpi(6) })
                        }
                    }
                }
                row
            }

            else -> null
        }
    }

    private fun targetTemp(id: String, p: Panel, own: MutableList<() -> Unit>?): View {
        val ctx = p.act
        val value = TextView(ctx).apply { textSize = 18f; setTextColor(C.TEXT); gravity = Gravity.CENTER }
        var target = Double.NaN
        var local = false
        val sender = Runnable {
            local = false
            if (!target.isNaN()) p.callEntity("climate.set_temperature", id, JSONObject().put("temperature", target))
        }
        fun render() { value.text = if (target.isNaN()) "–" else "${fmt1(target)} °C" }
        fun step(dir: Int) {
            val st = p.state(id) ?: return
            if (target.isNaN()) return
            val inc = st.attrs.optDouble("target_temp_step", 0.5)
            target = (target + dir * inc).coerceIn(st.attrs.optDouble("min_temp", 5.0), st.attrs.optDouble("max_temp", 30.0))
            local = true
            render()
            value.removeCallbacks(sender); value.postDelayed(sender, 800)
        }
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(iconButton(ctx, "mdi:minus") { step(-1) }, LinearLayout.LayoutParams(0, MATCH, 1f))
        row.addView(value, LinearLayout.LayoutParams(0, WRAP, 1.4f))
        row.addView(iconButton(ctx, "mdi:plus") { step(1) }, LinearLayout.LayoutParams(0, MATCH, 1f))
        p.bind(id, own) {
            if (!local) target = p.state(id)?.attrs?.optDouble("temperature", Double.NaN) ?: Double.NaN
            render()
        }
        return row
    }
}

fun JSONArray?.toList(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }
