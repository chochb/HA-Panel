package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * Weitere bubble-card-Kartentypen (3.2.0): cover, climate, select, sub-buttons, empty-column.
 * Kopf (Symbol, Name, Zustand, Unterknöpfe) wie der Button (BubbleButton.create), dazu die Hauptknöpfe des Typs.
 */
object BubbleTypes {
    private const val C_OPEN = 1; private const val C_CLOSE = 2; private const val C_STOP = 8
    private const val C_OPEN_TILT = 16; private const val C_CLOSE_TILT = 32

    /** Runde Hauptknöpfe (36, Symbol 20) wie .bubble-cover-button / .bubble-button. */
    private fun mainButton(p: Panel, kind: String, icon: String, onClick: () -> Unit): IconView {
        val ctx = p.act
        return IconView(ctx, 20, false).apply {
            set(icon, C.TEXT, false); gravity = Gravity.CENTER
            val r = Theme.len("var(--bubble-$kind-buttons-border-radius, var(--bubble-border-radius, 18px))", 36f) ?: 18f
            background = pressBg(ctx, Theme.color(arrayOf("bubble-$kind-button-background-color", "bubble-main-buttons-background-color",
                "bubble-sub-button-background-color", "bubble-icon-background-color", "bubble-secondary-background-color", "card-background-color"), C.BTN),
                over(C.BTN, C.TEXT, 0.12f), r.coerceAtMost(18f))
            isClickable = true
            setOnClickListener { if (isEnabled) onClick() }
        }
    }

    // ------------------------------------------------------------------ cover

    /** bubble-card cover: Auf / Stopp / Zu (36, Abstand 8), icon_open/icon_close, icon_up/icon_down, eigene Dienste. */
    fun cover(card: JSONObject, p: Panel): View {
        val id = card.optString("entity").ifEmpty { null }
        val ctx = p.act
        lateinit var open: IconView; lateinit var stop: IconView; lateinit var close: IconView
        lateinit var tiltOpen: IconView; lateinit var tiltClose: IconView; lateinit var tiltRow: LinearLayout
        fun call(key: String, def: String) {
            val svc = card.optString(key).ifEmpty { def }
            if (id != null) p.call(svc, JSONObject().put("entity_id", id))
        }
        val curtain = { st: EntityState? -> st?.attrs?.optString("device_class") == "curtain" }
        val v = BubbleButton.create(card, p, "cover", main = { box ->
            open = mainButton(p, "cover", "mdi:arrow-up") { call("open_service", "cover.open_cover") }
            stop = mainButton(p, "cover", "mdi:stop") { call("stop_service", "cover.stop_cover") }
            close = mainButton(p, "cover", "mdi:arrow-down") { call("close_service", "cover.close_cover") }
            val mainRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            for (b in listOf(open, stop, close)) mainRow.addView(b, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)).apply { if (mainRow.childCount > 0) marginStart = ctx.dpi(8) })
            // Lamellen (.bubble-tilt-buttons-container, Abstand 4): tilt_buttons top (Standard) / bottom / left / right / hidden
            tiltOpen = mainButton(p, "cover", "mdi:arrow-top-right") { call("open_tilt_service", "cover.open_cover_tilt") }
            tiltClose = mainButton(p, "cover", "mdi:arrow-bottom-left") { call("close_tilt_service", "cover.close_cover_tilt") }
            tiltRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            tiltRow.addView(tiltOpen, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
            tiltRow.addView(tiltClose, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)).apply { marginStart = ctx.dpi(4) })
            when (card.optString("tilt_buttons", "top")) {
                "hidden" -> box.addView(mainRow)
                "left" -> { box.addView(tiltRow); box.addView(mainRow, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(8) }) }
                "right" -> { box.addView(mainRow); box.addView(tiltRow, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(8) }) }
                else -> box.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    val bottom = card.optString("tilt_buttons") == "bottom"
                    addView(if (bottom) mainRow else tiltRow)
                    addView(if (bottom) tiltRow else mainRow, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ctx.dpi(if (bottom) 8 else 4) })
                })
            }
        }, iconFor = { st ->
            val isOpen = st != null && st.state !in setOf("closed", "unavailable", "unknown")
            (if (isOpen) card.optString("icon_open") else card.optString("icon_close")).ifEmpty { null }
        }, defTapOverride = if (id != null) "more-info" else "none")
        p.bind(id) {
            val st = id?.let { p.state(it) }
            val sf = st?.attrs?.optInt("supported_features", 0) ?: 0
            val c = curtain(st)
            open.set(card.optString("icon_up").ifEmpty { if (c) "mdi:arrow-expand-horizontal" else "mdi:arrow-up" }, C.TEXT, false)
            close.set(card.optString("icon_down").ifEmpty { if (c) "mdi:arrow-collapse-horizontal" else "mdi:arrow-down" }, C.TEXT, false)
            val pos = st?.attrs?.optDouble("current_position", Double.NaN) ?: Double.NaN
            val assumed = st?.attrs?.optBoolean("assumed_state") == true
            // wie bubble-card/HA: Auf gesperrt, wenn ganz offen oder öffnet; Zu gesperrt, wenn zu oder schließt
            val canOpen = st != null && st.state != "unavailable" && (assumed || (st.state != "opening" && !(pos == 100.0 || (pos.isNaN() && st.state == "open"))))
            val canClose = st != null && st.state != "unavailable" && (assumed || (st.state != "closing" && !(pos == 0.0 || (pos.isNaN() && st.state == "closed"))))
            open.isEnabled = canOpen; open.alpha = if (canOpen) 1f else 0.3f
            close.isEnabled = canClose; close.alpha = if (canClose) 1f else 0.3f
            stop.visibility = if (sf and C_STOP != 0 || card.has("stop_service")) View.VISIBLE else View.GONE
            // Lamellen nur, wenn das Gerät sie kann oder eigene Dienste gesetzt sind (bubble-card getTiltSupport)
            val tOpen = sf and C_OPEN_TILT != 0 || card.optString("open_tilt_service").let { it.isNotEmpty() && it != "cover.open_cover_tilt" }
            val tClose = sf and C_CLOSE_TILT != 0 || card.optString("close_tilt_service").let { it.isNotEmpty() && it != "cover.close_cover_tilt" }
            tiltOpen.visibility = if (tOpen) View.VISIBLE else View.GONE
            tiltClose.visibility = if (tClose) View.VISIBLE else View.GONE
            tiltRow.visibility = if ((tOpen || tClose) && card.optString("tilt_buttons") != "hidden") View.VISIBLE else View.GONE
            val tilt = st?.attrs?.optDouble("current_tilt_position", Double.NaN) ?: Double.NaN
            val canTO = st != null && st.state != "unavailable" && (assumed || tilt.isNaN() || tilt < 100)
            val canTC = st != null && st.state != "unavailable" && (assumed || tilt.isNaN() || tilt > 0)
            tiltOpen.isEnabled = canTO; tiltOpen.alpha = if (canTO) 1f else 0.3f
            tiltClose.isEnabled = canTC; tiltClose.alpha = if (canTC) 1f else 0.3f
            if (sf != 0 && sf and C_OPEN == 0 && !card.has("open_service")) open.visibility = View.GONE
            if (sf != 0 && sf and C_CLOSE == 0 && !card.has("close_service")) close.visibility = View.GONE
        }
        return v
    }

    // ------------------------------------------------------------------ climate

    /**
     * bubble-card climate: Zieltemperatur als Pille (36 hoch, Fläche --bubble-climate-button-background-color …)
     * mit − Wert +; bei heat_cool Tief/Hoch (hide_target_temp_low/high), hide_temperature; Schritt step bzw.
     * target_temp_step (Standard 0,5 °C / 1 °F); Senden nach 1 s Ruhe wie bubble-card.
     */
    /** bubble-card getClimateColor (Thermostat): hvac_action heizt/kühlt immer, sonst nur mit state_color. */
    fun climateColor(card: JSONObject, st: EntityState?): Int? {
        st ?: return null
        val sc = card.optBoolean("state_color")
        val action = st.attrs.optString("hvac_action"); val s = st.state
        fun v(n: String, def: Int) = Theme.color(arrayOf("bubble-state-climate-$n-color", "state-climate-$n-color", "state-climate-active-color", "state-active-color"), def)
        val heating = action == "heating" || (s == "heat" && sc)
        val cooling = action == "cooling" || (s == "cool" && sc)
        val isOn = s != "off" && s != "unknown"
        return when {
            s == "fan_only" -> v("fan-only", 0xFF00BCD4.toInt())
            s == "dry" -> v("dry", 0xFFEFBD07.toInt())
            cooling -> v("cool", 0xFF2B9AF9.toInt())
            heating -> v("heat", 0xFFFF8100.toInt())
            isOn && sc && s == "auto" -> v("auto", 0xFF4CAF50.toInt())
            isOn && sc && s == "heat_cool" -> v("heat-cool", 0xFFFFA000.toInt())
            isOn && sc -> Theme.color(arrayOf("bubble-climate-accent-color", "bubble-accent-color", "accent-color"), C.PRIMARY)
            else -> null
        }
    }

    fun climate(card: JSONObject, p: Panel): View {
        val id = card.optString("entity").ifEmpty { null }
        val ctx = p.act
        val main = Handler(Looper.getMainLooper())
        class Pill(val attr: String) { lateinit var view: LinearLayout; lateinit var label: TextView; var value = Double.NaN; var pending: Runnable? = null }
        val pills = listOf(Pill("temperature"), Pill("target_temp_low"), Pill("target_temp_high"))
        fun st() = id?.let { p.state(it) }
        fun step(): Double = card.optDouble("step", st()?.attrs?.optDouble("target_temp_step", Double.NaN) ?: Double.NaN).takeIf { !it.isNaN() && it > 0 }
            ?: if (st()?.attrs?.optString("temperature_unit") == "°F") 1.0 else 0.5
        // formatTemperature: Zahl mit Einheit (°C/°F) und Leerzeichen
        fun fmt(v: Double) = if (v.isNaN()) "–" else Ha.fmtNum(String.format(java.util.Locale.US, if (step() < 1) "%.1f" else "%.0f", v)) + " " + (st()?.attrs?.optString("temperature_unit")?.ifEmpty { null } ?: "°C")
        fun send(pl: Pill) {
            val s = st() ?: return
            val data = JSONObject()
            if (pl.attr == "temperature") data.put("temperature", pl.value)
            else {
                val lo = pills[1].value.takeIf { !it.isNaN() } ?: s.attrs.optDouble("target_temp_low")
                val hi = pills[2].value.takeIf { !it.isNaN() } ?: s.attrs.optDouble("target_temp_high")
                data.put("target_temp_low", lo).put("target_temp_high", hi)
            }
            p.callEntity("climate.set_temperature", id!!, data)
        }
        fun change(pl: Pill, dir: Int) {
            val s = st() ?: return
            // bubble-card: min_temp/max_temp der Karte vor den Entitätsgrenzen
            val lo = card.optDouble("min_temp", s.attrs.optDouble("min_temp", 7.0)); val hi = card.optDouble("max_temp", s.attrs.optDouble("max_temp", 35.0))
            if (pl.value.isNaN()) pl.value = s.attrs.optDouble(pl.attr, lo)
            pl.value = (Math.round((pl.value + dir * step()) / step()) * step()).coerceIn(lo, hi)
            pl.label.text = fmt(pl.value)
            pl.pending?.let { main.removeCallbacks(it) }
            pl.pending = Runnable { pl.pending = null; send(pl) }.also { main.postDelayed(it, 1000) }
        }
        val v = BubbleButton.create(card, p, "climate", main = { box ->
            val split = card.optString("main_buttons_position") == "bottom" && card.optBoolean("main_buttons_full_width", true)
            for (pl in pills) {
                pl.view = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = GradientDrawable().apply {
                        setColor(Theme.color(arrayOf("bubble-climate-button-background-color", "bubble-secondary-background-color", "card-background-color", "ha-card-background"), C.BTN))
                        cornerRadius = ctx.dpf((Theme.len("var(--bubble-sub-button-border-radius, var(--bubble-border-radius, 18px))", 36f) ?: 18f).coerceAtMost(18f))
                    }
                }
                fun btn(icon: String, dir: Int) = IconView(ctx, 16, false).apply {
                    set(icon, C.TEXT, false); gravity = Gravity.CENTER; isClickable = true
                    background = pressBg(ctx, android.graphics.Color.TRANSPARENT, HaUi.alpha(C.TEXT, 0.12f), 17f)
                    setOnClickListener { change(pl, dir) }
                }
                pl.label = TextView(ctx).apply { textSize = 12f; setTextColor(C.TEXT); setPadding(ctx.dpi(4), 0, ctx.dpi(4), 0) }
                if (split) {
                    // volle Breite unten: −, Wert, + als drei gleich breite Flächen (Abstand 8), Behälter ohne Fläche
                    val bgCol = (pl.view.background as GradientDrawable)
                    pl.view.background = null
                    fun part(v: View) = FrameLayout(ctx).apply {
                        background = GradientDrawable().apply { setColor(Theme.color(arrayOf("bubble-climate-button-background-color", "bubble-secondary-background-color", "card-background-color", "ha-card-background"), C.BTN)); cornerRadius = bgCol.cornerRadius }
                        addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
                    }
                    pl.label.gravity = Gravity.CENTER
                    pl.view.addView(part(btn("mdi:minus", -1)), LinearLayout.LayoutParams(0, MATCH, 1f))
                    pl.view.addView(part(pl.label), LinearLayout.LayoutParams(0, MATCH, 1f).apply { marginStart = ctx.dpi(8) })
                    pl.view.addView(part(btn("mdi:plus", 1)), LinearLayout.LayoutParams(0, MATCH, 1f).apply { marginStart = ctx.dpi(8) })
                } else {
                pl.view.addView(btn("mdi:minus", -1), LinearLayout.LayoutParams(ctx.dpi(34), ctx.dpi(34)).apply { setMargins(ctx.dpi(2), ctx.dpi(1), ctx.dpi(2), ctx.dpi(1)) })
                pl.view.addView(pl.label)
                pl.view.addView(btn("mdi:plus", 1), LinearLayout.LayoutParams(ctx.dpi(34), ctx.dpi(34)).apply { setMargins(ctx.dpi(2), ctx.dpi(1), ctx.dpi(2), ctx.dpi(1)) })
                }
                box.addView(pl.view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ctx.dpi(36)).apply { if (box.childCount > 0) marginStart = ctx.dpi(8) })
            }
        }, defTapOverride = if (id != null) "more-info" else "none", colorFor = { climateColor(card, it) })
        p.bind(id) {
            val s = st()
            val a = s?.attrs ?: JSONObject()
            val off = s == null || s.state in setOf("off", "unavailable")
            for (pl in pills) {
                val has = a.has(pl.attr) && !a.isNull(pl.attr)
                val hidden = when (pl.attr) {
                    "temperature" -> card.optBoolean("hide_temperature")
                    "target_temp_low" -> card.optBoolean("hide_target_temp_low")
                    else -> card.optBoolean("hide_target_temp_high")
                }
                pl.view.visibility = if (has && !hidden && !off) View.VISIBLE else View.GONE
                if (pl.pending == null) { pl.value = a.optDouble(pl.attr, Double.NaN); pl.label.text = fmt(pl.value) }
            }
        }
        return v
    }

    // ------------------------------------------------------------------ select

    /** bubble-card select: Pfeil (36, --bubble-select-arrow-background-color …), Auswahl als Liste im bubble-Stil. */
    fun select(card: JSONObject, p: Panel, listStyle: () -> HaUi.ListStyle): View {
        val id = card.optString("entity").ifEmpty { null }
        val ctx = p.act
        fun openList() {
            val st = id?.let { p.state(it) } ?: return
            val opts = st.attrs.optJSONArray("options") ?: return
            val values = (0 until opts.length()).map { opts.optString(it) }
            HaUi.choose(ctx, card.optString("name").ifEmpty { Ha.friendly(st, id) }, values.map { Registry.translateState(id, it, "") ?: it },
                values.map { null }, values.indexOf(st.state), listStyle()) { i ->
                p.callEntity("${Ha.domain(id)}.select_option", id, JSONObject().put("option", values[i]))
            }
        }
        val c = JSONObject(card.toString())
        if (!c.has("state_content") && !c.has("show_state")) c.put("show_state", true)
        val v = BubbleButton.create(c, p, "select", main = { box ->
            box.addView(IconView(ctx, 20, false).apply {
                set("mdi:chevron-down", C.TEXT, false); gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(Theme.color(arrayOf("bubble-select-arrow-background-color", "bubble-icon-background-color", "bubble-secondary-background-color", "card-background-color", "ha-card-background"), C.BTN))
                    cornerRadius = ctx.dpf((Theme.len("var(--bubble-select-button-border-radius, var(--bubble-border-radius, 20px))", 36f) ?: 18f).coerceAtMost(18f))
                }
            }, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
        }, defTapOverride = "none")
        // ganze Karte öffnet die Liste (bubble-card: ha-select über der Karte)
        v.setOnClickListener { openList() }
        return v
    }

    // ------------------------------------------------------------------ sub-buttons, empty-column

    /** bubble-card sub-buttons: nur Unterknöpfe (sub_button.bottom bzw. main), ohne Kartenfläche. */
    fun subButtonsCard(card: JSONObject, p: Panel, bottom: (JSONObject, Panel) -> View?): View {
        val c = JSONObject(card.toString())
        val sb = c.opt("sub_button")
        if (sb is JSONObject && !sb.has("bottom") && sb.has("main")) sb.put("bottom", sb.optJSONArray("main"))
        if (sb is org.json.JSONArray) c.put("sub_button", JSONObject().put("bottom", sb))
        val host = p.footerHost
        if (card.optBoolean("footer_mode") && host != null && p.scope == null) {
            // footer_mode: schwebend am unteren Rand der Ansicht (fixed), Fläche wie .bubble-container mit Schatten
            // (2 2 40 rgba(0,0,0,.4) → Höhe 12), Raster-Zelle ohne Platz
            val ctx = p.act
            val row = bottom(c, p) ?: return View(ctx)
            val bg = Theme.color(arrayOf("bubble-sub-buttons-main-background-color", "bubble-main-background-color", "background-color-2", "secondary-background-color"), C.BTN)
            val r = Theme.len("var(--bubble-sub-buttons-border-radius, var(--bubble-border-radius, 32px))") ?: 32f
            val box = FrameLayout(ctx).apply {
                if (!card.optBoolean("hide_main_background")) { background = Bubble.surface(ctx, bg, r); elevation = ctx.dpf(12f) }
                setPadding(ctx.dpi(8), ctx.dpi(10), ctx.dpi(8), ctx.dpi(10))
                addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ctx.dpi(36)))
            }
            host(box, card)
            return View(ctx).apply { visibility = View.GONE }
        }
        return bottom(c, p) ?: View(p.act)
    }

    fun emptyColumn(p: Panel): View = View(p.act)
}
