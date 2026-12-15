package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * m3-timer-card (src/m3-timer-card.ts): Timer einer timer_list (HA 2026.12, timer_list.get_timers). Je Timer Fläche 18,
 * Symbol 32/12, Name 15/600, Status 12, Restzeit 28/700, Wellenlinie (wie Fortschritt), Knöpfe Pause (40/14), +1 Min.-Chip (36),
 * Abbrechen rund. Abgelaufene oben in Solar-Farbe 5 min mit „Entfernen“. Abruf bei Zustandswechsel, nach Aktion, alle 15 s.
 */
object M3TimerCard : CardType {
    override val types = setOf("custom:m3-timer-card")
    override val specs = mapOf("custom:m3-timer-card" to """{"keys": ["animation", "card_background", "card_version", "color", "corners", "detail_mode", "detail_options", "entity", "glass_background", "hide_when_empty", "icon", "name", "radius", "secondary_text_color", "show_controls", "show_finished", "show_header", "text_color", "wave_style"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private class T(val id: String, val name: String?, val status: String, val created: Double, val total: Double,
                    val finishesAt: Long?, val pausedRemaining: Double?, val endedAt: Long?, val remaining: Double)

    private fun time(s: String?): Long? = s?.takeIf { it.isNotEmpty() && it != "null" }?.let { WeatherMoreInfo.parseIso(it)?.time }
    private fun remaining(t: T, now: Long): Double = when (t.status) {
        "finished", "cancelled" -> 0.0
        "paused" -> max(0.0, t.pausedRemaining ?: t.remaining)
        else -> t.finishesAt?.let { max(0.0, (it - now) / 1000.0) } ?: max(0.0, t.remaining)
    }
    private fun progress(t: T, now: Long): Float {
        if (t.status == "finished") return 1f
        val tot = if (t.total > 0) t.total else t.created
        if (tot <= 0) return 0f
        return min(1.0, max(0.0, 1 - remaining(t, now) / tot)).toFloat()
    }
    fun countdown(sec: Double): String {
        val s = max(0, ceil(sec).toInt()); val h = s / 3600; val m = (s % 3600) / 60; val ss = (s % 60).toString().padStart(2, '0')
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$ss" else "$m:$ss"
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val accent = M3.color(card.opt("color")) ?: 0xFF5DCAA5.toInt()
        val done = M3.SOLAR
        val header = M3Header(ctx)
        if (M3.bool(card, "show_header", true)) f.add(header)
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val empty = M3.text(ctx, 12f, 400).apply { alpha = 0.6f }
        f.add(list); f.add(empty)
        fun entity(): String? = M3.str(card, "entity") ?: p.client?.states?.keys?.toList()?.firstOrNull { it.startsWith("timer_list.") }
        var timers: List<T> = emptyList()
        var loaded = false; var failed = false; var fetching = false; var lastFetch = 0L; var busy: String? = null
        val flat = card.optString("wave_style") == "flat"; val animOff = card.optString("animation") == "off"
        val rowViews = HashMap<String, Triple<android.widget.TextView, M3ProgressCard.WaveProgress, android.widget.TextView>>()
        var sig = ""

        lateinit var refresh: () -> Unit
        fun act(t: T, svc: String, data: JSONObject = JSONObject()) {
            val id = entity() ?: return
            busy = t.id
            data.put("timer_id", t.id)
            p.call("timer_list.$svc", JSONObject().put("entity_id", id), data)
            f.postDelayed({ refresh() }, 400)
        }
        fun visible(now: Long): List<T> {
            val rank = mapOf("finished" to 0, "active" to 1, "paused" to 2, "cancelled" to 3)
            val showFin = M3.bool(card, "show_finished", true)
            return timers.filter { t -> t.status != "cancelled" && (t.status != "finished" || (showFin && (t.endedAt == null || now - t.endedAt < 300_000))) }
                .sortedWith(compareBy<T>({ rank[it.status] ?: 3 }, { remaining(it, now) }))
        }
        fun render() {
            val now = System.currentTimeMillis()
            val id = entity()
            val st = id?.let { p.state(it) }
            val shown = visible(now)
            if (M3.bool(card, "hide_when_empty", false) && loaded && shown.isEmpty()) { f.visibility = View.GONE; return }
            f.visibility = View.VISIBLE
            val active = shown.count { it.status == "active" }
            val anyDone = shown.any { it.status == "finished" }
            val hc = if (anyDone) done else accent
            val msg = when { id == null || st == null -> M3.t(ctx, "timer_no_entity")
                st.state == "unavailable" || (failed && timers.isEmpty()) -> M3.t(ctx, "timer_unavailable")
                loaded && shown.isEmpty() -> M3.t(ctx, "timer_none"); else -> null }
            header.bind(M3.str(card, "icon") ?: if (anyDone) "mdi:timer-check-outline" else "mdi:timer-outline", hc, if (active > 0 || anyDone) 24f else 14f,
                M3.str(card, "name") ?: st?.let { M3.name(card, id, it) } ?: M3.t(ctx, "timer_default_name"),
                if (msg != null && shown.isEmpty()) msg else M3.t(ctx, "timer_summary").replace("{n}", "$active"))
            header.setOnClickListener { if (id != null && st != null) M3DetailSheet.open(p, card, id) }
            empty.text = msg ?: ""
            empty.visibility = if (shown.isEmpty() && !M3.bool(card, "show_header", true) && msg != null) View.VISIBLE else View.GONE
            val newSig = shown.joinToString("|") { "${it.id}:${it.status}:${it.name}:${it.id == busy}" }
            if (newSig != sig) {
                sig = newSig; list.removeAllViews(); rowViews.clear()
                for (t in shown) {
                    val col = when (t.status) { "finished" -> done; "paused" -> C.TEXT; else -> accent }
                    val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(14), ctx.dpi(12), ctx.dpi(14), ctx.dpi(12))
                        background = M3.rounded(M3.tint(col, if (t.status == "finished") 16f else 6f), 18f, ctx); alpha = if (t.id == busy) 0.6f else 1f }
                    val wellBg = M3.tint(col, 18f)
                    val well = FrameLayout(ctx).apply { background = M3.rounded(wellBg, if (t.status == "paused") 16f else 12f, ctx)
                        addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER
                            set(when (t.status) { "finished" -> "mdi:bell-ring-outline"; "paused" -> "mdi:timer-pause-outline"; else -> "mdi:timer-sand" }, col, false) }, FrameLayout.LayoutParams(-1, -1)) }
                    val nm = M3.text(ctx, 15f, 600).apply { text = t.name ?: M3.t(ctx, "timer_unnamed").replace("{d}", countdown(t.created)) }
                    val meta = M3.text(ctx, 12f, 400).apply { alpha = 0.65f
                        text = M3.t(ctx, when (t.status) { "finished" -> "timer_finished"; "paused" -> "timer_paused"; else -> "timer_running" }) }
                    val clock = M3.text(ctx, 28f, 700, col).apply { includeFontPadding = false; letterSpacing = -0.5f / 28f; fontFeatureSettings = "tnum" }
                    box.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        addView(well, LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32)))
                        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(nm); addView(meta) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                        addView(clock, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) }) })
                    val bar = M3ProgressCard.WaveProgress(ctx).apply { this.accent = col; track = M3.tint(C.TEXT, 12f); dot = M3.tint(C.TEXT, 70f) }
                    box.addView(bar, LinearLayout.LayoutParams(-1, ctx.dpi(24)).apply { topMargin = ctx.dpi(8) })
                    if (M3.bool(card, "show_controls", true)) {
                        val ctl = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                        fun chip(icon: String?, label: String, onClick: () -> Unit) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                            setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
                            background = GradientDrawable().apply { cornerRadius = ctx.dpf(M3.R_CHIP); setStroke(ctx.dpi(1), M3.tint(C.TEXT, 20f)) }
                            icon?.let { addView(IconView(ctx, 18, false).apply { set(it, C.TEXT, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(6) }) }
                            addView(M3.text(ctx, 13f, 600).apply { text = label }); setOnClickListener { if (busy == null) onClick() } }
                        fun round(icon: String, primary: Boolean, onClick: () -> Unit): View {
                            val bg = GradientDrawable().apply { cornerRadius = ctx.dpf(if (primary) 14f else 20f); setColor(if (primary) col else M3.tint(C.TEXT, 8f)) }
                            return FrameLayout(ctx).apply { background = bg
                                addView(IconView(ctx, 20, false).apply { gravity = Gravity.CENTER; set(icon, if (primary) 0xFF1C1C1C.toInt() else C.TEXT, false) }, FrameLayout.LayoutParams(-1, -1))
                                setOnClickListener { if (busy == null) onClick() }
                                setOnTouchListener { _, e -> when (e.actionMasked) { MotionEvent.ACTION_DOWN -> bg.cornerRadius = ctx.dpf(10f)
                                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> bg.cornerRadius = ctx.dpf(if (primary) 14f else 20f) }; false } }
                        }
                        if (t.status == "finished") ctl.addView(chip("mdi:close", M3.t(ctx, "timer_dismiss")) { act(t, "remove_timer") }, LinearLayout.LayoutParams(-2, ctx.dpi(36)))
                        else {
                            val paused = t.status == "paused"
                            ctl.addView(round(if (paused) "mdi:play" else "mdi:pause", true) { act(t, if (paused) "unpause_timer" else "pause_timer") }, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
                            ctl.addView(chip(null, M3.t(ctx, "timer_add")) { act(t, "add_time", JSONObject().put("duration", 60)) }, LinearLayout.LayoutParams(-2, ctx.dpi(36)).apply { marginStart = ctx.dpi(8) })
                            ctl.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                            ctl.addView(round("mdi:close", false) { act(t, "cancel_timer") }, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
                        }
                        box.addView(ctl, M3.lp().apply { topMargin = ctx.dpi(8) })
                    }
                    list.addView(box, M3.lp().apply { if (list.childCount > 0) topMargin = ctx.dpi(8) })
                    rowViews[t.id] = Triple(clock, bar, meta)
                }
                list.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
            }
            for (t in shown) rowViews[t.id]?.let { (clock, bar, _) ->
                clock.text = countdown(remaining(t, now))
                val run = t.status == "active"
                bar.set(progress(t, now), false, wavy = run && !flat, animate = run && !flat && !animOff)
            }
        }
        refresh = r@{
            val id = entity() ?: run { loaded = true; render(); return@r }
            val c = p.client?.takeIf { it.ready } ?: run { f.postDelayed({ refresh() }, 2000); return@r }
            if (fetching) return@r
            fetching = true; lastFetch = System.currentTimeMillis()
            c.request(JSONObject().put("type", "call_service").put("domain", "timer_list").put("service", "get_timers").put("service_data", JSONObject())
                .put("target", JSONObject().put("entity_id", id)).put("return_response", true)) { ok, msg ->
                f.post {
                    fetching = false; loaded = true; busy = null
                    if (!ok) failed = true else {
                        failed = false
                        val arr = msg.optJSONObject("result")?.optJSONObject("response")?.optJSONObject(id)?.optJSONArray("timers")
                        timers = M3.objs(arr).filter { it.optString("timer_id").isNotEmpty() }.map { o ->
                            T(o.optString("timer_id"), o.optString("name").takeIf { it.isNotEmpty() && it != "null" }, o.optString("status"),
                                o.optDouble("created_duration", 0.0), o.optDouble("total_duration", 0.0), time(o.optString("finishes_at")),
                                if (o.isNull("paused_remaining")) null else o.optDouble("paused_remaining"), time(o.optString("ended_at")), o.optDouble("remaining", 0.0)) }
                    }
                    render()
                }
            }
        }
        val tick = object : Runnable { override fun run() {
            val now = System.currentTimeMillis()
            val due = timers.filter { it.status == "active" }.mapNotNull { it.finishesAt }.filter { it > now - 60_000 }.minOrNull()
            if (loaded && (now - lastFetch > 15_000 || (due != null && now > due + 800 && lastFetch < due + 800))) refresh()
            render()
            f.postDelayed(this, if (timers.any { it.status == "active" }) 1000 else 10_000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.post(tick) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        val eid = entity()
        if (eid != null) p.bind(eid) { refresh() } else { loaded = true; render() }
        return f
    }
}
