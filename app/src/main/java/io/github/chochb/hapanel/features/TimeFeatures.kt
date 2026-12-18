package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.time.LocalTime

// Kachelfunktionen aus HA-Frontend dev (nach 20261125): time-set, timer-progress

/** hui-time-set-card-feature: Stunde, Minute (und AM/PM) als Auswahlmenüs; time, datetime, input_datetime mit has_time. */
object TimeSetFeature : FeatureType {
    override val types = setOf("time-set")
    override val specs = mapOf("time-set" to """["time_format"]""")

    /** Uhrzeit der Entität (datetime in der Zeitzone von HA), null = unbekannt. */
    internal fun timeOf(d: String, state: String?, a: JSONObject, zone: java.time.ZoneId): LocalTime? = when (d) {
        "input_datetime" -> if (a.has("hour")) runCatching { LocalTime.of(a.optInt("hour"), a.optInt("minute"), a.optInt("second")) }.getOrNull() else null
        "time" -> runCatching { LocalTime.parse(state) }.getOrNull()
        else -> runCatching { java.time.OffsetDateTime.parse(state).atZoneSameInstant(zone).toLocalTime() }.getOrNull()
    }

    /** time_format der Konfiguration (12/24/language/system) vor dem Profil. */
    internal fun use12(f: JSONObject): Boolean = !I18n.is24(f.optString("time_format").ifEmpty { I18n.timeFormat }, I18n.locale) { I18n.is24() }

    override fun create(c: FeatureCtx): View? = with(c) {
        if (!(d == "time" || d == "datetime" || (d == "input_datetime" && a().optBoolean("has_time")))) return null
        val ampm = use12(f)
        fun box(title: String): Pair<LinearLayout, TextView> {
            val v = HaUi.label(ctx, "–", 14f, C.TEXT, false).apply { gravity = Gravity.CENTER_VERTICAL }
            val b = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; contentDescription = title
                background = HaUi.pressable(ctx, HaUi.BUTTON, HaUi.BUTTON_A); setPadding(ctx.dpi(10), 0, ctx.dpi(4), 0)
                addView(v, LinearLayout.LayoutParams(0, -2, 1f)); addView(HaUi.iconText(ctx, "mdi:menu-down", 20f, C.DIM)) }
            return b to v
        }
        val (hb, hv) = box(I18n.s(R.string.time_hour)); val (mb, mv) = box(I18n.s(R.string.time_minute)); val (pb, pv) = box(I18n.s(R.string.time_period))
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_LTR
            addView(hb, LinearLayout.LayoutParams(0, ctx.dpi(HaUi.HEIGHT), 1f))
            addView(HaUi.label(ctx, ":", 18f, C.DIM, false).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(ctx.dpi(12), -2))
            addView(mb, LinearLayout.LayoutParams(0, ctx.dpi(HaUi.HEIGHT), 1f))
            if (ampm) addView(pb, LinearLayout.LayoutParams(0, ctx.dpi(HaUi.HEIGHT), 1f).apply { marginStart = ctx.dpi(4) }) }
        var cur: LocalTime? = null
        fun write(t: LocalTime) {
            cur = t
            val s = st() ?: return
            val v = String.format(java.util.Locale.US, "%02d:%02d:%02d", t.hour, t.minute, t.second)
            when (d) {
                "datetime" -> {
                    val zone = HaTime.zone()
                    val old = runCatching { java.time.OffsetDateTime.parse(s.state).atZoneSameInstant(zone) }.getOrNull() ?: java.time.ZonedDateTime.now(zone)
                    call("datetime.set_value", JSONObject().put("datetime", old.with(t).toOffsetDateTime().toString()))
                }
                "input_datetime" -> call("input_datetime.set_datetime", JSONObject().put("time", v).apply {
                    if (a().optBoolean("has_date")) put("date", s.state.substringBefore(' ')) })
                else -> call("time.set_value", JSONObject().put("time", v))
            }
        }
        fun pick(title: String, labels: List<String>, sel: Int, onPick: (Int) -> Unit) = HaUi.choose(ctx, title, labels, labels.map { null }, sel, onPick = onPick)
        val hours = if (ampm) (1..12).toList() else (0..23).toList()
        hb.setOnClickListener { val t = cur ?: LocalTime.MIDNIGHT
            val h = if (ampm) (t.hour % 12).let { if (it == 0) 12 else it } else t.hour
            pick(I18n.s(R.string.time_hour), hours.map { it.toString() }, hours.indexOf(h)) { i ->
                val nh = if (ampm) (hours[i] % 12) + (if (t.hour >= 12) 12 else 0) else hours[i]; write(t.withHour(nh)) } }
        mb.setOnClickListener { val t = cur ?: LocalTime.MIDNIGHT
            pick(I18n.s(R.string.time_minute), (0..59).map { String.format(java.util.Locale.US, "%02d", it) }, t.minute) { i -> write(t.withMinute(i)) } }
        pb.setOnClickListener { val t = cur ?: LocalTime.MIDNIGHT
            pick(I18n.s(R.string.time_period), listOf("AM", "PM"), if (t.hour >= 12) 1 else 0) { i -> write(t.withHour(t.hour % 12 + 12 * i)) } }
        p.bind(id, own) {
            val s = st()
            val t = timeOf(d, s?.state, a(), HaTime.zone()); cur = t
            val off = s == null || s.state == "unavailable" || s.state == "unknown"
            for (b in listOf(hb, mb, pb)) { b.isEnabled = !off; b.alpha = if (off) 0.5f else 1f }
            hv.text = t?.let { (if (ampm) (it.hour % 12).let { h -> if (h == 0) 12 else h } else it.hour).toString() } ?: "–"
            mv.text = t?.let { String.format(java.util.Locale.US, "%02d", it.minute) } ?: "–"
            pv.text = t?.let { if (it.hour >= 12) "PM" else "AM" } ?: "–"
        }
        row
    }
}

/** hui-timer-progress-card-feature: Balken mit dem Anteil der verbleibenden Zeit eines Timers (läuft jede Sekunde nach). */
object TimerProgressFeature : FeatureType {
    override val types = setOf("timer-progress")

    /** "H:MM:SS" bzw. "D day(s), H:MM:SS" in Sekunden (durationToSeconds). */
    internal fun seconds(s: String?): Double? {
        if (s.isNullOrEmpty() || s == "null") return null
        val days = Regex("^(\\d+) days?, ").find(s)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val p = s.substringAfter(", ").split(':').map { it.toDoubleOrNull() ?: return null }
        if (p.size != 3) return null
        return days * 86400 + p[0] * 3600 + p[1] * 60 + p[2]
    }

    /** Anteil 0..1 wie _ratio: idle oder ohne Dauer 0, aktiv aus finishes_at, pausiert aus remaining. */
    internal fun ratio(state: String, a: JSONObject, now: Long): Float {
        val total = seconds(a.optString("duration")) ?: 0.0
        if (total <= 0 || state == "idle") return 0f
        val left = when (state) {
            "active" -> HaTime.parseMs(a.optString("finishes_at").takeIf { it.isNotEmpty() && it != "null" })?.let { (it - now) / 1000.0 } ?: seconds(a.optString("remaining")) ?: 0.0
            else -> seconds(a.optString("remaining")) ?: 0.0
        }
        return (left / total).toFloat().coerceIn(0f, 1f)
    }

    override fun create(c: FeatureCtx): View? = with(c) {
        if (d != "timer") return null
        val v = TimerBar(ctx).apply { isClickable = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES }
        val tick = object : Runnable { override fun run() {
            val s = st(); if (s == null || !v.isAttachedToWindow) return
            v.frac = ratio(s.state, s.attrs, System.currentTimeMillis()); v.contentDescription = "${Math.round(v.frac * 100)} %"; v.invalidate()
            if (s.state == "active") v.postDelayed(this, 1000)
        } }
        p.bind(id, own) { v.color = col(); v.removeCallbacks(tick); tick.run() }
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(x: View) { v.removeCallbacks(tick); tick.run() }
            override fun onViewDetachedFromWindow(x: View) { v.removeCallbacks(tick) }
        })
        v
    }
}

/** Spur (Farbe 20 %) mit Balken von links, Ecken wie die Kachelfunktionen. */
@SuppressLint("ViewConstructor")
class TimerBar(ctx: Context) : View(ctx) {
    var frac = 0f; var color = C.PRIMARY
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    init { HaUi.clipRound(this) { context.dpf(HaUi.RADIUS) } }
    override fun onDraw(c: Canvas) {
        paint.color = color; paint.alpha = 51; c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.alpha = 255; c.drawRect(0f, 0f, width * frac, height.toFloat(), paint)
    }
}
