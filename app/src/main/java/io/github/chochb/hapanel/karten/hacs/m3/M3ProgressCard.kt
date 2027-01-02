package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * m3-progress-card (src/m3-progress-card.ts): Geräte-Fortschritt (Waschmaschine …). Kopf 44/16 + Name 16/700 + Status 13,
 * darunter Wellenbalken (Höhe 24, Strich 6, Amplitude 3.5, Wellenlänge 24, Lücke 12, Endpunkt r3.5) + Prozent 15/700.
 * Kategorien running/preparing/done/ready aus Zustandslisten; ohne Prozent unbestimmter Balken (30 %, 3 s hin und her).
 */
object M3ProgressCard : CardType {
    override val types = setOf("custom:m3-progress-card")
    override val specs = mapOf("custom:m3-progress-card" to """{"keys": ["_done", "_preparing", "_ready", "accent_color", "active_fill", "animation", "card_background", "card_version", "corners", "detail_mode", "done_states", "dot_color", "entity", "glass_background", "hide_when_ready", "icon", "icon_background", "icon_background_opacity", "icon_color", "name", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "percentage_entity", "preparing_states", "radius", "remaining_entity", "running_states", "secondary_text_color", "shape_by_state", "state_colors", "state_colors.running", "status_text_done", "status_text_preparing", "status_text_ready", "status_text_running", "text_color", "track_color", "wave_style"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val RUNNING = listOf("wash", "waschen", "spin", "schleudern", "rinse", "spülen", "run")
    private val PREPARING = listOf("beladungserkennung")
    private val DONE = listOf("end", "beenden", "finish", "finished")

    private fun states(card: JSONObject, k: String, def: List<String>) =
        card.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it).lowercase() } } ?: def

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val id = M3.str(card, "entity") ?: return null
        val f = M3Frame(p, card)
        val header = M3Header(ctx)
        header.name.textSize = 16f
        header.sub.textSize = 13f
        f.add(header)
        val bar = WaveProgress(ctx)
        val pct = M3.text(ctx, 15f, 700)
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(bar, LinearLayout.LayoutParams(0, ctx.dpi(24), 1f))
            addView(pct, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) }) }
        f.add(row)
        header.setOnClickListener { M3.run(p, card.optJSONObject("tap_action"), id, JSONObject().put("action", "more-info"), card = card) }
        val running = states(card, "running_states", RUNNING)
        val preparing = states(card, "preparing_states", PREPARING)
        val done = states(card, "done_states", DONE)
        val sc = card.optJSONObject("state_colors")
        val flatStyle = card.optString("wave_style", "wavy") != "wavy"
        val animOff = card.optString("animation", "auto") == "off"
        var lastMin: Long = -1

        fun render() {
            val st = p.state(id)
            if (st == null) { header.bind("mdi:alert-circle-outline", M3.ALERT, 18f, id, M3.t(ctx, "unavailable")); row.visibility = View.GONE; return }
            val s = st.state.lowercase()
            var cat = when { s in running -> "running"; s in preparing -> "preparing"; s in done -> "done"; else -> "ready" }
            if (cat == "ready" && M3.bool(card, "hide_when_ready", false)) { f.visibility = View.GONE; return }
            f.visibility = View.VISIBLE
            val pSt = M3.str(card, "percentage_entity")?.let { p.state(it) }
            val raw = pSt?.state?.toDoubleOrNull()
            val percent = raw?.let { min(100.0, max(0.0, it)) }
            val remSt = M3.str(card, "remaining_entity")?.let { p.state(it) }
            val remaining = remSt?.let { M3.remainingMinutes(it.state, it.attrs) }
            lastMin = remaining?.roundToLong() ?: -1
            if (cat == "running" && percent != null && percent >= 100 && (remaining ?: 0.0) < 1) cat = "done"
            val status = when (cat) {
                "running" -> if (remaining != null) (M3.str(card, "status_text_running") ?: M3.t(ctx, "progress_status_running")).replace("{remaining}", remaining.roundToInt().toString())
                    else M3.t(ctx, "progress_status_running_no_remaining")
                "preparing" -> M3.str(card, "status_text_preparing") ?: M3.t(ctx, "progress_status_preparing")
                "done" -> M3.str(card, "status_text_done") ?: M3.t(ctx, "progress_status_done")
                else -> M3.str(card, "status_text_ready") ?: M3.t(ctx, "progress_status_ready")
            }
            val accent = M3.color(sc?.opt(cat).takeIf { cat != "ready" }) ?: M3.color(card.opt("accent_color")) ?: M3.HOME
            val iconCol = M3.color(card.opt("icon_color")) ?: accent
            val active = cat == "running" || cat == "preparing"
            header.bind(M3.str(card, "icon") ?: "mdi:washing-machine", iconCol, 18f, M3.name(card, id, st), status)
            M3.color(card.opt("icon_background"))?.let { header.swatchBg.setColor(it) }
            if (card.optBoolean("shape_by_state") && active) f.setCorner(ctx.dpf(16f))
            f.bindSurface(if (card.optBoolean("active_fill") && active) M3.tint(accent, 45f) else null, null)
            val showBar = cat != "ready"
            row.visibility = if (showBar) View.VISIBLE else View.GONE
            val indet = active && percent == null
            val disp = if (cat == "done") 100.0 else percent ?: 0.0
            bar.accent = accent
            bar.track = M3.color(card.opt("track_color")) ?: M3.tint(C.TEXT, 12f)
            bar.dot = M3.color(card.opt("dot_color")) ?: M3.tint(C.TEXT, 70f)
            bar.set((disp / 100).toFloat(), indet, wavy = !flatStyle && active, animate = !flatStyle && !animOff && active)
            pct.visibility = if (indet) View.GONE else View.VISIBLE
            pct.text = "${disp.roundToInt()}%"; pct.setTextColor(accent)
        }
        p.bind(id) { render() }
        M3.str(card, "percentage_entity")?.let { p.bind(it) { render() } }
        M3.str(card, "remaining_entity")?.let { p.bind(it) { render() } }
        // Fertig-Zeitstempel zählt ohne Zustandswechsel herunter: minütlich neu
        val tick = object : Runnable { override fun run() {
            val remSt = M3.str(card, "remaining_entity")?.let { p.state(it) }
            val m = remSt?.let { M3.remainingMinutes(it.state, it.attrs) }?.roundToLong() ?: -1
            if (m != lastMin) render()
            f.postDelayed(this, 30_000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.postDelayed(tick, 30_000) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        return f
    }

    private fun Double.roundToLong() = Math.round(this)

    /** Wellenbalken mit Endpunkt; unbestimmt = wanderndes Segment. */
    class WaveProgress(ctx: Context) : View(ctx) {
        var accent = M3.HOME; var track = 0x1FFFFFFF; var dot = 0xB3FFFFFF.toInt()
        private var frac = 0f; private var indet = false; private var wavy = true; private var animate = true
        private var amp = 0f; private var targetAmp = 3.5f; private var phase = 0f
        private val pnt = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val dp = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        fun set(f: Float, indeterminate: Boolean, wavy: Boolean, animate: Boolean) {
            frac = f.coerceIn(0f, 1f); indet = indeterminate; this.wavy = wavy; this.animate = animate
            targetAmp = if (wavy) 3.5f else 0f; invalidate()
        }
        private fun wave(x0: Float, w: Float, mid: Float, d: Float) {
            path.reset(); val a = amp * d; val wl = 24f * d
            var x = x0; path.moveTo(x, mid + a * sin((x / wl) * 2 * Math.PI.toFloat() + phase))
            while (x < x0 + w) { x = min(x0 + w, x + 2f); path.lineTo(x, mid + a * sin((x / wl) * 2 * Math.PI.toFloat() + phase)) }
        }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val w = width.toFloat(); val mid = height / 2f
            pnt.strokeWidth = 6f * d
            val r = 3.5f * d; val trackEnd = w - r
            if (indet) {
                val seg = w * 0.3f; val travel = max(0f, w - seg - 2 * r)
                val t = (SystemClock.uptimeMillis() % 3000) / 3000f
                val tri = if (t < 0.5f) t * 2 else (1 - t) * 2
                val s0 = tri * travel; val s1 = s0 + seg
                pnt.color = track
                if (s0 > 0) c.drawLine(0f, mid, s0, mid, pnt)
                pnt.color = accent; wave(s0, seg, mid, d); c.drawPath(path, pnt)
                pnt.color = track
                if (s1 < trackEnd) c.drawLine(s1, mid, trackEnd, mid, pnt)
            } else {
                val avail = max(0f, w - 12f * d - 2 * r)
                val aw = avail * frac
                val has = aw > d
                val ts = if (has) aw + 12f * d else 0f
                if (has) { pnt.color = accent; wave(0f, aw, mid, d); c.drawPath(path, pnt) }
                if (trackEnd > ts) { pnt.color = track; c.drawLine(ts, mid, trackEnd, mid, pnt) }
            }
            dp.color = dot; c.drawCircle(trackEnd, mid, r, dp)
            val easing = abs(amp - targetAmp) > 0.01f
            if (easing) amp += (targetAmp - amp) * 0.12f else amp = targetAmp
            val waving = (indet && animate) || (animate && wavy)
            if (animate && wavy) phase = IdleAnim.wavePhase(0.09f)
            // ab 3.4.12b5: laufende Welle/Sweep im Takt (20/10 Bilder/s) statt jedes vsync
            if (isShown) { if (easing) IdleAnim.redraw(this) else if (waving) IdleAnim.loop(this) }
        }
    }
}
