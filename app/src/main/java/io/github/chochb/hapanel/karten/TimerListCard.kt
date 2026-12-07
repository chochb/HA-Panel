package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import kotlin.math.ceil
import kotlin.math.max

/**
 * hui-timer-list-card (HA 2026.12) mit ha-timer-list: Timer einer timer_list-Entität über `timer_list/item/subscribe`
 * (Nachrichten timers bzw. change), sichtbar aktive, pausierte und bis 5 min nach Ablauf abgelaufene; abgelaufene zuerst,
 * dann nach Restzeit. Zeile: Restzeit (2xl, tabellarisch; pausiert sekundär, abgelaufen Fehlerfarbe), Name (sonst Dauer),
 * „+1:00“, Pause/Weiter, Abbrechen bzw. Entfernen – je nach supported_features. Darunter Fortschritt (4 hoch, Abstand 4).
 * Oben „Timer hinzufügen“ (gefüllt, volle Breite; hide_create) öffnet den Dialog Dauer + Name.
 */
object TimerListCardType : CardType {
    override val types = setOf("timer-list")
    override val specs = mapOf("timer-list" to """{"keys": ["title", "theme", "entity", "hide_create"]}""")

    const val CREATE = 1; const val PAUSE = 2; const val CANCEL = 4; const val ADD_TIME = 8; const val REMOVE = 16
    private const val FINISHED_VISIBLE_MS = 5 * 60 * 1000L

    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").takeIf { Ha.domain(it) == "timer_list" } ?: return null
        return TimerListView(p, card, id)
    }

    private fun ms(s: String?): Long? = s?.takeIf { it.isNotEmpty() && it != "null" }?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }

    /** timerListTimerRemaining: Sekunden, aktiv aus finishes_at, pausiert paused_remaining. */
    fun remaining(t: JSONObject, now: Long = System.currentTimeMillis()): Double = when (t.optString("status")) {
        "active" -> ms(t.optString("finishes_at"))?.let { max(0.0, (it - now) / 1000.0) } ?: 0.0
        "paused" -> if (t.isNull("paused_remaining")) 0.0 else t.optDouble("paused_remaining", 0.0)
        else -> 0.0
    }

    /** formatTimerListRemaining: „9:53“ bzw. „1:02:05“. */
    fun fmt(rem: Double): String {
        val total = ceil(rem).toLong(); val h = total / 3600; val m = total % 3600 / 60; val s = total % 60
        return if (h > 0) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(java.util.Locale.ROOT, "%d:%02d", m, s)
    }

    fun visible(t: JSONObject, now: Long = System.currentTimeMillis()): Boolean = when (t.optString("status")) {
        "active", "paused" -> true
        "finished" -> ms(t.optString("ended_at"))?.let { now - it < FINISHED_VISIBLE_MS } ?: false
        else -> false
    }

    private val ORDER = mapOf("finished" to 0, "active" to 1, "paused" to 2, "cancelled" to 3)
    fun sorted(list: List<JSONObject>, now: Long = System.currentTimeMillis()) =
        list.sortedWith(compareBy<JSONObject> { ORDER[it.optString("status")] ?: 4 }.thenBy { remaining(it, now) })

    /** applyTimerListMessage */
    fun apply(timers: List<JSONObject>, msg: JSONObject): List<JSONObject> {
        if (msg.optString("type") == "timers") { val a = msg.optJSONArray("timers") ?: JSONArray(); return (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
        val t = msg.optJSONObject("timer") ?: return timers
        val tid = t.optString("timer_id")
        if (msg.optString("event_type") == "removed") return timers.filter { it.optString("timer_id") != tid }
        return if (timers.any { it.optString("timer_id") == tid }) timers.map { if (it.optString("timer_id") == tid) t else it } else timers + t
    }

    /** formatDurationLong (Intl, lang): „5 Minuten“, „1 Stunde, 30 Minuten“. */
    fun durationName(sec: Int): String {
        val h = sec / 3600; val m = sec % 3600 / 60; val s = sec % 60
        val parts = ArrayList<android.icu.util.Measure>()
        if (h > 0) parts += android.icu.util.Measure(h, android.icu.util.MeasureUnit.HOUR)
        if (m > 0) parts += android.icu.util.Measure(m, android.icu.util.MeasureUnit.MINUTE)
        if (s > 0 || parts.isEmpty()) parts += android.icu.util.Measure(s, android.icu.util.MeasureUnit.SECOND)
        return android.icu.text.MeasureFormat.getInstance(I18n.locale, android.icu.text.MeasureFormat.FormatWidth.WIDE).formatMeasures(*parts.toTypedArray())
    }

    @SuppressLint("ViewConstructor")
    private class TimerListView(val p: Panel, val card: JSONObject, val eid: String) : LinearLayout(p.act) {
        private val ctx = p.act
        private var timers: List<JSONObject>? = null
        private val create: TextView
        private val list = LinearLayout(ctx).apply { orientation = VERTICAL }
        private val tick = Runnable { render() }

        init {
            orientation = VERTICAL
            background = cardBg(ctx)
            card.optString("title").ifEmpty { null }?.let { addView(cardHeader(ctx, it)) }
            val content = LinearLayout(ctx).apply { orientation = VERTICAL; setPadding(ctx.space(4), ctx.space(4), ctx.space(4), ctx.space(4)) }
            addView(content, LayoutParams(MATCH, WRAP))
            // ha-button appearance filled (Variante brand, normal = getönt), volle Breite, Symbol + davor
            create = TextView(ctx).apply {
                text = "+  " + I18n.s(R.string.timer_add); haFont("m", 14f, "var(--ha-font-weight-action, var(--ha-font-weight-medium))"); gravity = Gravity.CENTER
                setTextColor(Theme.parse("var(--ha-color-on-primary-normal)") ?: C.PRIMARY)
                val h = ctx.dpf(Theme.len("var(--ha-button-height, 40px)") ?: 40f)
                minHeight = h.toInt()
                background = pressBg(ctx, Theme.parse("var(--ha-color-fill-primary-normal-resting)") ?: HaUi.alpha(C.PRIMARY, 0.15f), HaUi.alpha(C.PRIMARY, 0.25f), h / ctx.resources.displayMetrics.density / 2)
                setOnClickListener { showCreate() }
            }
            content.addView(create, LayoutParams(MATCH, WRAP).apply { bottomMargin = ctx.space(4) })
            content.addView(list, LayoutParams(MATCH, WRAP))
            p.bind(eid) { render() }
            p.subscription { c ->
                c.subscribe(JSONObject().put("type", "timer_list/item/subscribe").put("entity_id", eid)) { ev ->
                    post { timers = apply(timers ?: emptyList(), ev); render() }
                }
            }
        }

        private fun has(f: Int) = ((p.state(eid)?.attrs?.optInt("supported_features", 0) ?: 0) and f) != 0

        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(tick) }
        override fun onAttachedToWindow() { super.onAttachedToWindow(); render() }

        private fun svc(name: String, data: JSONObject) = p.call("timer_list.$name", JSONObject().put("entity_id", eid), data)

        private fun iconBtn(icon: String, desc: String, onClick: () -> Unit) = IconView(ctx, 24, false).apply {
            set(icon, C.TEXT, false); contentDescription = desc; isClickable = true; gravity = Gravity.CENTER
            background = pressBg(ctx, android.graphics.Color.TRANSPARENT, HaUi.alpha(C.TEXT, 0.12f), 24f)
            setOnClickListener { onClick() }
        }

        fun render() {
            removeCallbacks(tick)
            val st = p.state(eid)
            val unavailable = st == null || st.state == "unavailable"
            create.visibility = if (!card.optBoolean("hide_create") && has(CREATE)) VISIBLE else GONE
            create.isEnabled = !unavailable; create.alpha = if (unavailable) 0.5f else 1f
            list.removeAllViews()
            fun empty(t: String) = list.addView(TextView(ctx).apply { text = t; haFont("m", 14f); setTextColor(C.DIM); gravity = Gravity.CENTER
                setPadding(0, ctx.space(4), 0, ctx.space(4)) }, LayoutParams(MATCH, WRAP))
            if (unavailable) { empty(I18n.s(R.string.timer_unavailable)); return }
            val now = System.currentTimeMillis()
            val all = timers ?: return
            val shown = sorted(all.filter { visible(it, now) }, now)
            if (shown.isEmpty()) { empty(I18n.s(R.string.timer_none)); return }
            val canPause = has(PAUSE); val canCancel = has(CANCEL); val canAdd = has(ADD_TIME); val canRemove = has(REMOVE)
            val error = Theme.color("error-color", 0xFFDB4437.toInt())
            shown.forEachIndexed { i, t ->
                val status = t.optString("status"); val paused = status == "paused"; val finished = status == "finished"
                val rem = remaining(t, now)
                val name = t.optString("name").takeIf { !t.isNull("name") && it.isNotEmpty() } ?: durationName(t.optInt("created_duration"))
                val item = LinearLayout(ctx).apply { orientation = VERTICAL }
                val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val info = LinearLayout(ctx).apply { orientation = VERTICAL }
                info.addView(TextView(ctx).apply { text = fmt(rem); haFont("2xl", 24f); fontFeatureSettings = "tnum"; includeFontPadding = false
                    setTextColor(when { finished -> error; paused -> C.DIM; else -> C.TEXT }) })
                info.addView(TextView(ctx).apply {
                    text = if (finished) I18n.s(R.string.timer_finished_name, name) else if (paused) I18n.s(R.string.timer_paused_name, name) else name
                    haFont("m", 14f); setTextColor(C.DIM); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                row.addView(info, LayoutParams(0, WRAP, 1f))
                if (canAdd && !finished) row.addView(TextView(ctx).apply {
                    text = "+1:00"; haFont("s", 12f, "var(--ha-font-weight-medium)"); setTextColor(C.PRIMARY); gravity = Gravity.CENTER
                    setPadding(ctx.space(3), 0, ctx.space(3), 0); minHeight = ctx.dpi(32); isClickable = true
                    background = pressBg(ctx, android.graphics.Color.TRANSPARENT, HaUi.alpha(C.PRIMARY, 0.12f), 16f)
                    setOnClickListener { svc("add_time", JSONObject().put("timer_id", t.optString("timer_id")).put("duration", JSONObject().put("minutes", 1))) }
                }, LayoutParams(WRAP, ctx.dpi(32)))
                if (canPause && !finished) row.addView(iconBtn(if (paused) "mdi:play" else "mdi:pause", "") {
                    svc(if (paused) "unpause_timer" else "pause_timer", JSONObject().put("timer_id", t.optString("timer_id"))) }, LayoutParams(ctx.dpi(48), ctx.dpi(48)))
                if (if (finished) canRemove else canCancel) row.addView(iconBtn("mdi:close", I18n.s(R.string.cancel)) {
                    svc(if (finished) "remove_timer" else "cancel_timer", JSONObject().put("timer_id", t.optString("timer_id"))) }, LayoutParams(ctx.dpi(48), ctx.dpi(48)))
                item.addView(row, LayoutParams(MATCH, WRAP))
                val total = t.optDouble("total_duration", 0.0)
                item.addView(Progress(ctx).apply { frac = if (total > 0) (rem / total).toFloat().coerceIn(0f, 1f) else 0f },
                    LayoutParams(MATCH, ctx.dpi(4)).apply { topMargin = ctx.space(1) })
                list.addView(item, LayoutParams(MATCH, WRAP).apply { if (i > 0) topMargin = ctx.space(4) })
            }
            // Abgelaufene brauchen den Takt auch, um nach 5 min zu verschwinden
            if (isAttachedToWindow && shown.any { it.optString("status") != "paused" }) postDelayed(tick, 1000L - now % 1000L + 10)
        }

        /** dialog-timer-list-create: Dauer (Std/Min/Sek) und Name, „Starten“ erst mit Dauer > 0. */
        private fun showCreate() {
            val d = HaDialog(ctx, I18n.s(R.string.timer_add))
            d.content.setPadding(ctx.space(6), ctx.space(2), ctx.space(6), 0)
            d.content.addView(TextView(ctx).apply { text = I18n.s(R.string.timer_duration); haFont("s", 12f); setTextColor(C.DIM) })
            val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            fun num(v: Int, max: Int) = d.field().apply {
                setText(String.format(I18n.locale, "%02d", v)); gravity = Gravity.CENTER; inputType = InputType.TYPE_CLASS_NUMBER
                setSelectAllOnFocus(true); filters = arrayOf(android.text.InputFilter.LengthFilter(2)); haFont("xl", 20f); tag = max
            }
            val h = num(0, 99); val m = num(5, 59); val s = num(0, 59)
            listOf(h, m, s).forEachIndexed { i, f ->
                if (i > 0) row.addView(TextView(ctx).apply { text = ":"; haFont("xl", 20f); setTextColor(C.TEXT); setPadding(ctx.space(1), 0, ctx.space(1), 0) })
                row.addView(f, LayoutParams(0, WRAP, 1f))
            }
            d.content.addView(row, LayoutParams(MATCH, WRAP).apply { bottomMargin = ctx.space(4) })
            val name = d.field(I18n.s(R.string.timer_name))
            d.content.addView(name, LayoutParams(MATCH, WRAP))
            d.footerAction(I18n.s(R.string.cancel), false) { d.dismiss() }
            d.footerAction(I18n.s(R.string.timer_start), true) {
                val hh = h.text.toString().toIntOrNull()?.coerceIn(0, 99) ?: 0
                val mm = m.text.toString().toIntOrNull()?.coerceIn(0, 59) ?: 0
                val ss = s.text.toString().toIntOrNull()?.coerceIn(0, 59) ?: 0
                if (hh * 3600 + mm * 60 + ss <= 0) return@footerAction
                val data = JSONObject().put("duration", JSONObject().put("hours", hh).put("minutes", mm).put("seconds", ss))
                name.text.toString().trim().ifEmpty { null }?.let { data.put("name", it) }
                svc("create_timer", data)
                d.dismiss()
            }
            d.show()
            m.requestFocus()
        }
    }

    /** ha-progress-bar: Spur 4 hoch, Füllung Primärfarbe, gerundet. */
    @SuppressLint("ViewConstructor")
    private class Progress(ctx: Context) : View(ctx) {
        var frac = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG); private val r = RectF()
        override fun onDraw(c: Canvas) {
            val rad = height / 2f
            r.set(0f, 0f, width.toFloat(), height.toFloat())
            paint.color = Theme.color(arrayOf("ha-color-fill-neutral-normal-resting"), HaUi.alpha(C.TEXT, 0.12f)); c.drawRoundRect(r, rad, rad, paint)
            if (frac > 0) { r.right = width * frac; paint.color = C.PRIMARY; c.drawRoundRect(r, rad, rad, paint) }
        }
    }
}
