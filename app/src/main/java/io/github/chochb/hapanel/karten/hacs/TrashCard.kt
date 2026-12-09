package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Müllabfuhr (custom:trash-card, idaho/hassio-trash-card, ab 2.53b2, HA-Panel-Integration#35): Termine aus den
 * Kalendern in `entities` über [CalSource], je Muster (`pattern[].pattern` im Titel, ohne Groß/Klein) eine Art mit
 * Bezeichnung, Symbol/Bild und Farbe; nicht erkannte Termine als „others“ (außer `filter_events`). Standard: je Art nur
 * der nächste Termin (`event_grouping`), Blick `next_days` voraus, ganztägige Termine von heute ab
 * `drop_todayevents_from` ausgeblendet. Darstellung `card_style` card / chip / icon, `layout` default/vertical/horizontal,
 * `day_style` default (Heute, Morgen, Datum) oder counter (Heute, Morgen, in x Tagen), `color_mode` background/icon.
 */
object TrashCard : CardType {
    override val types = setOf("custom:trash-card")

    override val specs = mapOf(
        "custom:trash-card" to """
            {
              "keys": ["entities", "pattern", "layout", "fill_container", "filter_events", "full_size",
                       "drop_todayevents_from", "use_summary", "hide_time_range", "event_grouping", "next_days",
                       "day_style", "card_style", "alignment_style", "color_mode", "icon_size", "with_label"],
              "superfluous": ["refresh_rate", "debug", "entity"]
            }
        """.trimIndent(),
    )

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    /** Ein erkanntes Muster. */
    private class Kind(val type: String, val label: String, val icon: String, val color: Int?, val pattern: String, val picture: String?)

    private class Item(val ev: CalSource.Ev, val kind: Kind)

    override fun create(card: JSONObject, p: Panel): View? {
        val ents = card.optJSONArray("entities") ?: card.optString("entity").takeIf { it.isNotEmpty() }?.let { org.json.JSONArray().put(it) }
        val cals = CalSource.calendars(ents).ifEmpty { return null }
        return TrashView(p, card, cals)
    }

    private fun kinds(card: JSONObject): List<Kind> {
        val a = card.optJSONArray("pattern") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o ->
            val col = o.optString("color").ifEmpty { null }?.let { StateColor.named(it) ?: Theme.parse(it) }
            Kind(o.optString("type", "custom"), o.optString("label"), o.optString("icon").ifEmpty { "mdi:trash-can-outline" }, col,
                o.optString("pattern"), o.optString("picture").ifEmpty { null })
        } }
    }

    @SuppressLint("ViewConstructor")
    private class TrashView(private val p: Panel, private val card: JSONObject, cals: List<CalSource.Cal>) : LinearLayout(p.act) {
        private val ctx = p.act
        private val kinds = kinds(card)
        private val others = kinds.firstOrNull { it.type == "others" }
        private val style = card.optString("card_style", "card")
        private val layout = card.optString("layout", "default")
        private val colorBg = card.optString("color_mode", "background") != "icon"
        private val withLabel = card.optBoolean("with_label", true)
        private val counter = card.optString("day_style") == "counter"
        private val tf = CalSource.timeFmt(ctx, null)
        private var evs: List<CalSource.Ev> = emptyList()

        init {
            orientation = if (layout == "horizontal" && style == "card") HORIZONTAL else VERTICAL
            gravity = Gravity.CENTER_VERTICAL or when (card.optString("alignment_style", "left")) {
                "center" -> Gravity.CENTER_HORIZONTAL; "right" -> Gravity.END; else -> Gravity.START }
            val days = card.optInt("next_days", 2).coerceIn(1, 365)
            CalSource.subscribe(p, cals, 0, days + 1, this) { evs = it; render() }
            render()
        }

        private fun match(title: String): Kind? = kinds.firstOrNull { k -> k.type != "others" && k.pattern.isNotEmpty() && title.contains(k.pattern, true) }

        private fun items(): List<Item> {
            val now = Date()
            val todayKey = CalSource.dayKey(now)
            val drop = card.optString("drop_todayevents_from", "10:00:00").split(":").let { t ->
                Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, t.getOrNull(0)?.toIntOrNull() ?: 10)
                    set(Calendar.MINUTE, t.getOrNull(1)?.toIntOrNull() ?: 0); set(Calendar.SECOND, t.getOrNull(2)?.toIntOrNull() ?: 0) }.time }
            val filter = card.optBoolean("filter_events", false) && kinds.any { it.type != "others" }
            val out = evs.filter { ev ->
                if (ev.allDay) !(CalSource.dayKey(ev.start) < todayKey || (CalSource.dayKey(ev.start) == todayKey && now >= drop))
                else ev.end > now
            }.mapNotNull { ev ->
                val k = match(ev.title) ?: if (filter) null else others ?: Kind("others", ev.title, "mdi:trash-can-outline", null, "", null)
                k?.let { Item(ev, it) }
            }
            if (!card.optBoolean("event_grouping", true)) return out
            val seen = HashSet<String>()
            // je Muster der nächste Termin; nicht erkannte Termine je Titel
            return out.filter { seen.add(if (it.kind.type == "others") "others:" + it.ev.title else "${it.kind.label}|${it.kind.pattern}") }
        }

        private fun dayText(ev: CalSource.Ev): String {
            val today = CalSource.dayKey(Date())
            val tomorrow = CalSource.dayKey(CalSource.next(Date()))
            val key = CalSource.dayKey(ev.start)
            val day = when {
                key == today -> I18n.s(R.string.txt_today_2)
                key == tomorrow -> I18n.s(R.string.txt_tomorrow)
                counter -> {
                    val d0 = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0) }
                    val d1 = Calendar.getInstance().apply { time = ev.start; set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0) }
                    val n = Math.round((d1.timeInMillis - d0.timeInMillis) / 86_400_000.0).toInt()
                    I18n.s(if (n == 1) R.string.in_day else R.string.in_days, n)
                }
                else -> SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(I18n.locale, "EEEEdMMMM"), I18n.locale).format(ev.start)
            }
            return if (ev.allDay || card.optBoolean("hide_time_range")) day else "$day · ${tf.format(ev.start)} – ${tf.format(ev.end)}"
        }

        private fun label(it: Item) = if (card.optBoolean("use_summary")) it.ev.title else it.kind.label.ifEmpty { it.ev.title }

        private fun iconView(it: Item, sizeDp: Int, onColor: Boolean): View {
            val col = it.kind.color ?: StateColor.ICON
            it.kind.picture?.let { url ->
                val img = android.widget.ImageView(ctx).apply { scaleType = android.widget.ImageView.ScaleType.FIT_CENTER }
                Images.load(url, img, ctx.dpi(sizeDp)) { _ -> }
                return img
            }
            return IconView(ctx, sizeDp, !onColor).apply { set(it.kind.icon, if (onColor) android.graphics.Color.WHITE else col) }
        }

        private fun render() {
            removeAllViews()
            val list = items()
            if (list.isEmpty()) { visibility = GONE; return }
            visibility = VISIBLE
            val fill = card.optBoolean("fill_container")
            if (style == "chip" || style == "icon") {
                // wie das Original (flex-wrap): Chips/Symbole umbrechen statt abschneiden, Ausrichtung alignment_style
                val flow = FlowRow(ctx).apply { align = when (card.optString("alignment_style", "left")) { "center", "space" -> 0; "right" -> 1; else -> -1 } }
                list.forEach { flow.addView(if (style == "chip") chip(it) else icon(it)) }
                addView(flow, LayoutParams(MATCH, WRAP))
                return
            }
            list.forEachIndexed { i, it ->
                val v = when (style) { "chip" -> chip(it); "icon" -> icon(it); else -> row(it) }
                val lp = if (orientation == HORIZONTAL)
                    LayoutParams(if (style == "card" || fill) 0 else WRAP, WRAP, if (style == "card" || fill) 1f else 0f).apply { if (i > 0) marginStart = ctx.dpi(8) }
                else LayoutParams(MATCH, WRAP).apply { if (i > 0) topMargin = ctx.dpi(8) }
                addView(v, lp)
            }
        }

        /** card: wie eine Kachel – Symbol 40 im Kreis, Bezeichnung, darunter der Tag; Farbe als Fläche oder am Symbol. */
        private fun row(it: Item): View {
            val col = it.kind.color ?: StateColor.ICON
            val onColor = colorBg && it.kind.color != null
            val r = LinearLayout(ctx).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                val pad = if (card.optBoolean("full_size")) 8 else 12
                setPadding(ctx.dpi(pad), ctx.dpi(pad), ctx.dpi(pad), ctx.dpi(pad))
                background = if (onColor) GradientDrawable().apply { setColor(col); cornerRadius = ctx.dpf(Theme.px("ha-card-border-radius") ?: 12f) } else cardBg(ctx)
            }
            r.addView(iconView(it, 40, onColor), LayoutParams(ctx.dpi(40), ctx.dpi(40)))
            val texts = LinearLayout(ctx).apply { orientation = VERTICAL }
            val fg = if (onColor) android.graphics.Color.WHITE else C.TEXT
            if (withLabel) texts.addView(StdUtil.text(ctx, 14f, fg, 500).apply { text = label(it) })
            texts.addView(StdUtil.text(ctx, 12f, if (onColor) 0xE6FFFFFF.toInt() else C.DIM).apply { text = dayText(it.ev) })
            r.addView(texts, LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(10) })
            return r
        }

        /** chip: Pille mit Symbol und „Bezeichnung · Tag“. */
        private fun chip(it: Item): View {
            val col = it.kind.color ?: StateColor.ICON
            val onColor = colorBg && it.kind.color != null
            val c = LinearLayout(ctx).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dpi(8), ctx.dpi(6), ctx.dpi(12), ctx.dpi(6))
                background = GradientDrawable().apply { setColor(if (onColor) col else C.TILE); cornerRadius = ctx.dpf(18f) }
            }
            c.addView(iconView(it, 20, onColor), LayoutParams(ctx.dpi(24), ctx.dpi(24)))
            c.addView(StdUtil.text(ctx, 13f, if (onColor) android.graphics.Color.WHITE else C.TEXT, 500).apply {
                text = if (withLabel) "${label(it)} · ${dayText(it.ev)}" else dayText(it.ev) }, LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(6) })
            return c
        }

        /** icon: nur das Symbol (icon_size), Farbe am Symbol bzw. als Kreis; Tag darunter. */
        private fun icon(it: Item): View {
            val size = card.optInt("icon_size", 40).coerceIn(16, 160)
            val col = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            col.addView(iconView(it, size, false), LayoutParams(ctx.dpi(size), ctx.dpi(size)))
            col.addView(StdUtil.text(ctx, 11f, C.DIM).apply { text = dayText(it.ev); gravity = Gravity.CENTER }, LayoutParams(WRAP, WRAP).apply { topMargin = ctx.dpi(4) })
            return col
        }
    }
}
