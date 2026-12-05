package io.github.chochb.hapanel

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * bubble-card `card_type: calendar` nach bubble-card.js (installierte Version):
 * Termine der Kalender (`entities` mit `color`) für `days` Tage ab jetzt über `calendar/event/subscribe`,
 * mehrtägige Termine je Tag aufgeteilt, nach Beginn sortiert, höchstens `limit` Tage; je Tag ein Datums-Chip
 * (42 × 42, Zahl 24/600, Monat 12) und die Termine (Farbpunkt 12, Zeit 12 · 70 %, Name 13/600).
 * Optionen: show_end, show_progress, show_place, show_started_events, event_action (Standard more-info), rows, card_layout.
 */
object BubbleCalendar {
    /** scrolling_effect (Standard an): zu lange Namen/Orte laufen durch (applyScrollingEffect), sonst „…“. */
    private var scrollCfg = true
    private fun scroll(tv: TextView) {
        if (scrollCfg) { tv.ellipsize = TextUtils.TruncateAt.MARQUEE; tv.marqueeRepeatLimit = -1; tv.isSelected = true; tv.setHorizontallyScrolling(true) }
        else tv.ellipsize = TextUtils.TruncateAt.END
    }

    private class Ev(val entity: String, val color: Int?, val summary: String, val start: Date, val end: Date,
                     val allDay: Boolean, val location: String?, val multi: Boolean, val first: Boolean, val last: Boolean) {
        val dayKey: String get() = DAY.format(start)
    }

    private val DAY = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private fun parseDate(v: Any?): Pair<Date, Boolean>? {
        val s = when (v) {
            is JSONObject -> v.optString("dateTime").ifEmpty { v.optString("date") }
            is String -> v
            else -> return null
        }
        if (s.isEmpty()) return null
        if (s.length == 10) return try { DAY.parse(s)!! to true } catch (e: Exception) { null }
        for (f in listOf("yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mmXXX"))
            try { return SimpleDateFormat(f, Locale.US).parse(s)!! to false } catch (e: Exception) {}
        return null
    }

    private fun startOfDay(d: Date): Date = Calendar.getInstance().apply { time = d; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.time
    private fun nextDay(d: Date): Date = Calendar.getInstance().apply { time = d; add(Calendar.DAY_OF_MONTH, 1) }.time

    /** Farbe wie bubble-card: #hex, sonst var(--<name>-color). */
    private fun color(c: String): Int? = when {
        c.isEmpty() -> null
        c == "transparent" -> 0
        c.startsWith("#") -> Theme.parseHex(c)
        else -> Theme.parse("var(--$c-color)") ?: Templates.parseColor(c)
    }

    private val strings get() = Triple(I18n.s(R.string.cal_busy), I18n.s(R.string.cal_all_day), I18n.s(R.string.cal_no_events))

    fun create(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val cals = card.optJSONArray("entities") ?: JSONArray()
        val days = card.optInt("days", 7).coerceAtLeast(1)
        val radius = Theme.len("var(--bubble-calendar-border-radius, var(--bubble-border-radius, 32px))") ?: 32f
        val bg = Theme.color(arrayOf("bubble-calendar-main-background-color", "bubble-main-background-color", "background-color-2", "secondary-background-color"), C.BTN)
        val chipBg = Theme.parse("var(--bubble-button-icon-background-color, var(--bubble-icon-background-color, var(--bubble-secondary-background-color, var(--card-background-color, var(--ha-card-background)))))") ?: C.BTN
        val chipRadius = Theme.len("var(--bubble-button-icon-border-radius, var(--bubble-icon-border-radius, var(--bubble-border-radius, 50%)))", 42f) ?: 21f
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; addView(list) }
        // HA-Messung 22.11.2026 (grid_options.rows 8, card_layout normal): Karte 8 × 56 = 448 hoch, ohne Zwischenräume
        val gridRows = (card.optJSONObject("grid_options")?.opt("rows") as? Number)?.toInt()
        val root = object : android.widget.FrameLayout(ctx) {
            override fun onMeasure(w: Int, h: Int) {
                if (gridRows != null && gridRows > 0) {
                    val cap = ctx.dpi(56 * gridRows)
                    val hh = if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) cap else minOf(cap, MeasureSpec.getSize(h))
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec(hh, MeasureSpec.EXACTLY))
                } else super.onMeasure(w, h)
            }
        }.apply {
            background = Bubble.surface(ctx, bg, radius)
            // Höhe wie bubble-card: --row-size = rows bzw. grid_options.rows; card_layout large* (Standard in Abschnitten, und
            // wenn rows gesetzt ist) → Zeilenhöhe 56 × Zeilen + 8 je Zwischenraum; normal → --bubble-calendar-height (56)
            val rowsN = (card.opt("rows") ?: card.optJSONObject("grid_options")?.opt("rows"))?.toString()?.toFloatOrNull()?.coerceAtLeast(1f) ?: 1f
            val normal = card.optString("card_layout") == "normal"
            minimumHeight = ctx.dpf(if (normal) (Theme.len("var(--bubble-calendar-height, 56px)") ?: 56f) else 56f * rowsN + 8f * (rowsN - 1f)).toInt()
            // bubble-card calendar: .bubble-container flex (gap 8) – Inhalt wächst, Unterknöpfe rechts oben (sticky, margin-top 10)
            val sub = Bubble.subButtons(card, p)
            if (sub == null) addView(scroll, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
            else addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(scroll, LinearLayout.LayoutParams(0, MATCH, 1f))
                // HA-Vergleich (db-arbeitszimmer, 21.11.2026): Unterknöpfe senkrecht mittig zur Karte
                addView(sub, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_VERTICAL; marginStart = ctx.dpi(8); marginEnd = ctx.dpi(10) })
            }, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        }
        val byEntity = HashMap<String, List<JSONObject>>()

        fun render() {
            val now = Date()
            val today = startOfDay(now)
            val endRange = Calendar.getInstance().apply { time = today; add(Calendar.DAY_OF_MONTH, days - 1); set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59) }.time
            val evs = ArrayList<Ev>()
            for (i in 0 until cals.length()) {
                val c = cals.opt(i)
                val ent = (c as? JSONObject)?.optString("entity") ?: (c as? String) ?: continue
                val col = (c as? JSONObject)?.optString("color")?.let { color(it) }
                for (e in byEntity[ent] ?: emptyList()) {
                    val (s, allDay) = parseDate(e.opt("start")) ?: continue
                    val (en, _) = parseDate(e.opt("end")) ?: continue
                    val sum = e.optString("summary").ifEmpty { strings.first }
                    val loc = e.optString("location").ifEmpty { null }
                    // mehrtägig: je Tag ein Eintrag (wie bubble-card), ab heute bis Ende des Bereichs
                    val sd = startOfDay(s); val ld = startOfDay(Date(en.time - 1))
                    if (!ld.after(sd)) { evs += Ev(ent, col, sum, s, en, allDay, loc, false, true, true); continue }
                    var d = if (sd.before(today)) today else sd
                    val last = if (ld.after(endRange)) startOfDay(endRange) else ld
                    while (!d.after(last)) {
                        val f = d.time == sd.time; val l = d.time == ld.time
                        evs += Ev(ent, col, sum, if (f) s else d, if (l) en else nextDay(d), allDay, loc, true, f, l)
                        d = nextDay(d)
                    }
                }
            }
            evs.sortWith(compareBy<Ev> { it.start.time }.thenBy { it.end.time })
            var shown: List<Ev> = if (card.optBoolean("show_started_events", true)) evs else evs.filter { !(it.start.before(now) && it.end.after(now)) }
            if (card.has("limit")) {
                val lim = card.optInt("limit", -1)
                if (lim >= 0) { val keys = LinkedHashSet<String>(); shown = shown.filter { keys.add(it.dayKey); keys.size <= lim } }
            }
            list.removeAllViews()
            val groups = LinkedHashMap<String, MutableList<Ev>>()
            for (e in shown) groups.getOrPut(e.dayKey) { ArrayList() } += e
            val empty = groups.isEmpty()
            if (empty) groups[DAY.format(today)] = ArrayList()
            val dm = ctx.resources.displayMetrics
            val timeFmt = SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(ctx) || !I18n.lang.startsWith("en")) "HH:mm" else "h:mm a", I18n.locale)
            for ((k, list2) in groups.toSortedMap()) {
                val day = DAY.parse(k)!!
                val wrap = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP
                    setPadding(ctx.dpi(8), ctx.dpi(7), ctx.dpi(16), ctx.dpi(7))
                }
                if (list.childCount > 0) list.addView(View(ctx).apply { setBackgroundColor(chipBg) },
                    LinearLayout.LayoutParams(MATCH, ctx.dpi(2)).apply { marginStart = ctx.dpi(62); marginEnd = ctx.dpi(16) })
                val active = DAY.format(day) == DAY.format(now)
                val chip = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    background = GradientDrawable().apply { setColor(chipBg); cornerRadius = ctx.dpf(chipRadius.coerceAtMost(21f)) }
                    alpha = 1f
                }
                chip.clipChildren = false
                chip.addView(TextView(ctx).apply {
                    text = Calendar.getInstance().apply { time = day }.get(Calendar.DAY_OF_MONTH).toString()
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 24f); typeface = Theme.typeface(600); includeFontPadding = false
                    setTextColor(HaUi.alpha(C.TEXT, if (active) 1f else 0.6f)); gravity = Gravity.CENTER
                    setLineSpacing(0f, 1f)
                })
                chip.addView(TextView(ctx).apply {
                    // wie bubble-card (toLocaleDateString(lang, {month: "short"})): eigenständige Form, de „Nov“ statt „Nov.“
                    text = android.icu.text.SimpleDateFormat("LLL", I18n.locale).format(day)
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12f); includeFontPadding = false
                    setTextColor(HaUi.alpha(C.TEXT, if (active) 1f else 0.6f)); gravity = Gravity.CENTER
                })
                wrap.addView(chip, LinearLayout.LayoutParams(ctx.dpi(42), ctx.dpi(42)))
                // tap/hold/double_tap_action der Karte am Datums-Chip (bubble-card addActions ohne Entität)
                if (card.has("tap_action") || card.has("hold_action") || card.has("double_tap_action")) attachActions(chip, p, card, null, "none", defHold = "none")
                val evCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                val items = if (empty) listOf<Ev?>(null) else list2
                for (e in items) {
                    val row = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP
                        setPadding(ctx.dpi(6), ctx.dpi(4), ctx.dpi(6), ctx.dpi(4))
                    }
                    val dotCol = if (e == null) 0 else (e.color ?: C.PRIMARY)
                    row.addView(View(ctx).apply {
                        background = GradientDrawable().apply { setColor(dotCol); cornerRadius = ctx.dpf(radius.coerceAtMost(6f)) }
                        visibility = if (dotCol == 0) View.GONE else View.VISIBLE
                    }, LinearLayout.LayoutParams(ctx.dpi(12), ctx.dpi(12)).apply { marginEnd = ctx.dpi(8) })
                    val allDayRow = e != null && (e.allDay || (e.multi && !e.first && !e.last))
                    if (e != null) row.addView(TextView(ctx).apply {
                        var t = if (allDayRow) strings.second else timeFmt.format(e.start)
                        if (!allDayRow && card.optBoolean("show_end")) t += " – " + timeFmt.format(e.end)
                        text = t; setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12f); includeFontPadding = false
                        setTextColor(HaUi.alpha(C.TEXT, 0.7f)); maxLines = 1
                    }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(8) })
                    scrollCfg = card.optBoolean("scrolling_effect", true)
                    val nameBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                    nameBox.addView(TextView(ctx).apply {
                        text = e?.summary ?: strings.third
                        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 13f); typeface = Theme.typeface(600); includeFontPadding = false
                        setTextColor(C.TEXT); maxLines = 1; scroll(this)
                    })
                    if (e?.location != null && card.optBoolean("show_place")) nameBox.addView(TextView(ctx).apply {
                        text = e.location; setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12f); includeFontPadding = false
                        setTextColor(HaUi.alpha(C.TEXT, 0.6f)); maxLines = 1; scroll(this)
                    }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ctx.dpi(2) })
                    row.addView(nameBox, LinearLayout.LayoutParams(0, WRAP, 1f))
                    // Fortschritt laufender Termine (show_progress): Akzentfarbe bis zum Anteil der verstrichenen Zeit
                    if (e != null && card.optBoolean("show_progress") && e.start.before(now)) {
                        val acc = Theme.parse("var(--bubble-event-accent-color, var(--bubble-accent-color, var(--accent-color)))") ?: C.PRIMARY
                        val frac = if (allDayRow) 1f else ((now.time - e.start.time).toFloat() / (e.end.time - e.start.time).coerceAtLeast(1)).coerceIn(0f, 1f)
                        row.background = Progress(HaUi.alpha(acc, 0.35f), frac, ctx.dpf(radius.coerceAtMost(12f)))
                    }
                    if (e != null) attachActions(row, p, card.optJSONObject("event_action") ?: JSONObject(), e.entity, "more-info", defHold = "none")
                    evCol.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { marginStart = -ctx.dpi(6) })
                }
                wrap.addView(evCol, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(8) })
                list.addView(wrap, LinearLayout.LayoutParams(MATCH, WRAP))
            }
        }

        render()
        val startIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date())
        val endIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(
            Calendar.getInstance().apply { time = startOfDay(Date()); add(Calendar.DAY_OF_MONTH, days - 1); set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59) }.time)
        val ents = (0 until cals.length()).mapNotNull { (cals.opt(it) as? JSONObject)?.optString("entity") ?: cals.opt(it) as? String }.toSet()
        for (ent in ents) p.subscription { c ->
            c.subscribe(JSONObject().put("type", "calendar/event/subscribe").put("entity_id", ent).put("start", startIso).put("end", endIso)) { ev ->
                val arr = ev.optJSONArray("events") ?: return@subscribe
                val l = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                root.post { byEntity[ent] = l; render() }
            }
        }
        // Minutenwechsel: Fortschritt und begonnene Termine
        val tick = object : Runnable { override fun run() { render(); root.postDelayed(this, 60_000) } }
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { root.postDelayed(tick, 60_000) }
            override fun onViewDetachedFromWindow(v: View) { root.removeCallbacks(tick) }
        })
        return root
    }

    /** Hintergrund wie --bubble-event-background-image: Farbe bis zum Anteil frac, Rest durchsichtig. */
    private class Progress(private val color: Int, private val frac: Float, private val r: Float) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@Progress.color }
        override fun draw(c: Canvas) {
            val b = bounds
            c.save(); c.clipRect(b.left.toFloat(), b.top.toFloat(), b.left + b.width() * frac, b.bottom.toFloat())
            c.drawRoundRect(RectF(b), r, r, paint); c.restore()
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
