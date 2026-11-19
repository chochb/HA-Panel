package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * Weitere bubble-card-Kartentypen (3.2.0): cover, climate, select, sub-buttons, empty-column.
 * Kopf (Symbol, Name, Zustand, Unterknöpfe) wie der Button (BubbleButton.create), dazu die Hauptknöpfe des Typs.
 */
object BubbleTypes {
    private const val C_OPEN = 1; private const val C_CLOSE = 2; private const val C_STOP = 8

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
        fun call(key: String, def: String) {
            val svc = card.optString(key).ifEmpty { def }
            if (id != null) p.call(svc, JSONObject().put("entity_id", id))
        }
        val curtain = { st: EntityState? -> st?.attrs?.optString("device_class") == "curtain" }
        val v = BubbleButton.create(card, p, "cover", main = { box ->
            open = mainButton(p, "cover", "mdi:arrow-up") { call("open_service", "cover.open_cover") }
            stop = mainButton(p, "cover", "mdi:stop") { call("stop_service", "cover.stop_cover") }
            close = mainButton(p, "cover", "mdi:arrow-down") { call("close_service", "cover.close_cover") }
            for (b in listOf(open, stop, close)) box.addView(b, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)).apply { if (box.childCount > 0) marginStart = ctx.dpi(8) })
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
    fun climate(card: JSONObject, p: Panel): View {
        val id = card.optString("entity").ifEmpty { null }
        val ctx = p.act
        val main = Handler(Looper.getMainLooper())
        class Pill(val attr: String) { lateinit var view: LinearLayout; lateinit var label: TextView; var value = Double.NaN; var pending: Runnable? = null }
        val pills = listOf(Pill("temperature"), Pill("target_temp_low"), Pill("target_temp_high"))
        fun st() = id?.let { p.state(it) }
        fun step(): Double = card.optDouble("step", st()?.attrs?.optDouble("target_temp_step", Double.NaN) ?: Double.NaN).takeIf { !it.isNaN() && it > 0 }
            ?: if (st()?.attrs?.optString("temperature_unit") == "°F") 1.0 else 0.5
        fun fmt(v: Double) = if (v.isNaN()) "–" else Ha.fmtNum(String.format(java.util.Locale.US, if (step() < 1) "%.1f" else "%.0f", v)) + "°"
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
            val lo = s.attrs.optDouble("min_temp", 7.0); val hi = s.attrs.optDouble("max_temp", 35.0)
            if (pl.value.isNaN()) pl.value = s.attrs.optDouble(pl.attr, lo)
            pl.value = (Math.round((pl.value + dir * step()) / step()) * step()).coerceIn(lo, hi)
            pl.label.text = fmt(pl.value)
            pl.pending?.let { main.removeCallbacks(it) }
            pl.pending = Runnable { pl.pending = null; send(pl) }.also { main.postDelayed(it, 1000) }
        }
        val v = BubbleButton.create(card, p, "climate", main = { box ->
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
                pl.view.addView(btn("mdi:minus", -1), LinearLayout.LayoutParams(ctx.dpi(34), ctx.dpi(34)).apply { setMargins(ctx.dpi(2), ctx.dpi(1), ctx.dpi(2), ctx.dpi(1)) })
                pl.view.addView(pl.label)
                pl.view.addView(btn("mdi:plus", 1), LinearLayout.LayoutParams(ctx.dpi(34), ctx.dpi(34)).apply { setMargins(ctx.dpi(2), ctx.dpi(1), ctx.dpi(2), ctx.dpi(1)) })
                box.addView(pl.view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ctx.dpi(36)).apply { if (box.childCount > 0) marginStart = ctx.dpi(8) })
            }
        }, defTapOverride = if (id != null) "more-info" else "none")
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
        return bottom(c, p) ?: View(p.act)
    }

    fun emptyColumn(p: Panel): View = View(p.act)
}
