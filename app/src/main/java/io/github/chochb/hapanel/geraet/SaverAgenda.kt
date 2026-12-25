package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.time.ZoneId

/**
 * ab 3.4.4b1: Darstellung von „Termine & To-dos“ im Bildschirmschoner (Saver-Key agenda_style):
 *  - list (A, Standard): Liste nach Tagen – Tagesüberschrift, Uhrzeit links in einer Spalte, Kalenderfarbe als Strich
 *  - tiles (B): je Eintrag eine eigene Kachel mit Farbkante, Zeit groß links, Ort/Zeit darunter
 *  - timeline (C): Zeitleiste mit Punkten in Kalenderfarbe und Markierung „jetzt“
 * Liefert die angetippten Zeilen samt Eintrag zurück (agenda_tap).
 */
object SaverAgenda {
    val STYLES = listOf("list", "tiles", "timeline")
    private const val NOW_COLOR = 0xFFFF8A65.toInt()

    /** Aussehen aus dem Schoner (Schrift, Farben, Größe). [text] baut einen TextView im Schoner-Stil. */
    class Look(val small: Float, val k: Float, val fg: Int, val dim: Int, val warn: Int, val photos: Boolean, val maxW: Int,
               val text: (Float, Int) -> TextView)

    fun style(v: String?) = v?.takeIf { it in STYLES } ?: "list"

    /** Gruppe für die Tagesüberschrift: überfällig, ohne Fälligkeit oder läuft gerade = heute. */
    internal fun groupDay(it: Agenda.Item, now: Long, zone: ZoneId): Long {
        val today = Agenda.dayStart(now, zone)
        val s = it.start ?: return today
        if (it.overdue || (it.end != null && now in s until it.end)) return today
        return maxOf(today, Agenda.dayStart(s, zone))
    }

    /** Linke Zeitspalte der Liste: „bis 13:30“ (läuft), Uhrzeit, ganztägig, „!“ (überfällig), leer (To-do ohne Zeit). */
    internal fun timeLabel(it: Agenda.Item, now: Long, zone: ZoneId): String {
        val s = it.start ?: return ""
        if (it.kind == "todo") return if (it.overdue) "!" else if (it.allDay) "" else HaTime.time(s, zone)
        if (it.allDay) return Agenda.t(3)
        val e = it.end!!
        return if (now in s until e) "– " + HaTime.time(e, zone) else HaTime.time(s, zone)
    }

    /** Index des ersten Eintrags, der noch beginnt (für „jetzt“ in der Zeitleiste); size = alle laufen/vorbei. */
    internal fun nowIndex(items: List<Agenda.Item>, now: Long): Int =
        items.indexOfFirst { !it.overdue && it.start != null && it.start > now }.let { if (it < 0) items.size else it }

    fun build(ctx: Context, box: LinearLayout, items: List<Agenda.Item>, now: Long, zone: ZoneId, style: String, l: Look): List<Pair<View, Agenda.Item>> {
        box.removeAllViews()
        val out = ArrayList<Pair<View, Agenda.Item>>()
        val gap = (l.small * 0.32f).toInt()
        fun add(v: View, top: Int) = box.addView(v, LinearLayout.LayoutParams(-1, -2).apply { if (box.childCount > 0) topMargin = top })
        when (style) {
            "tiles" -> for (it in items) { val v = tile(ctx, it, now, zone, l); add(v, gap); out += v to it }
            "timeline" -> {
                val ni = nowIndex(items, now)
                items.forEachIndexed { i, it ->
                    if (i == ni) add(nowMarker(ctx, now, zone, l), 0)
                    val v = timelineRow(ctx, it, now, zone, l, first = i == 0, last = i == items.lastIndex)
                    add(v, 0); out += v to it
                }
                if (ni == items.size && items.isNotEmpty()) add(nowMarker(ctx, now, zone, l), 0)
            }
            else -> {
                val labels = items.map { timeLabel(it, now, zone) }
                val p = Paint().apply { textSize = l.small * 0.8f * l.k }
                val colW = (labels.maxOfOrNull { p.measureText(it) } ?: 0f).coerceAtMost(l.maxW * 0.22f).toInt() + 2
                var day = Long.MIN_VALUE
                items.forEachIndexed { i, it ->
                    val g = groupDay(it, now, zone)
                    if (g != day) {
                        day = g
                        add(l.text(l.small * 0.62f * l.k, l.dim).apply {
                            text = Agenda.dayHeading(g, zone).uppercase(I18n.locale); letterSpacing = 0.08f; gravity = Gravity.START
                        }, if (box.childCount > 0) (l.small * 0.55f).toInt() else 0)
                    }
                    val v = listRow(ctx, it, labels[i], colW, l)
                    add(v, gap); out += v to it
                }
            }
        }
        return out
    }

    private fun title(it: Agenda.Item, l: Look, size: Float = 1f) = l.text(l.small * size * l.k, l.fg).apply {
        text = it.title; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.START; maxWidth = (l.maxW * 0.8f).toInt()
    }

    private fun listRow(ctx: Context, it: Agenda.Item, time: String, colW: Int, l: Look): View {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val warn = it.overdue
        row.addView(l.text(l.small * 0.8f * l.k, if (warn) l.warn else l.dim).apply {
            text = time; gravity = Gravity.END; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(colW, -2))
        val m = (l.small * 0.35f * l.k).toInt()
        if (it.kind == "todo") row.addView(l.text(l.small * 1.0f * l.k, if (warn) l.warn else l.fg).apply {
            typeface = Mdi.typeface; text = Mdi.glyph("checkbox-blank-outline") ?: "" },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = m; marginEnd = m })
        else row.addView(View(ctx).apply { background = GradientDrawable().apply { setColor(it.color); cornerRadius = l.small * 0.1f } },
            LinearLayout.LayoutParams((l.small * 0.12f).coerceAtLeast(3f).toInt(), (l.small * 1.15f * l.k).toInt()).apply { marginStart = m; marginEnd = m })
        row.addView(title(it, l))
        return row
    }

    private fun tile(ctx: Context, it: Agenda.Item, now: Long, zone: ZoneId, l: Look): View {
        val r = l.small * 0.4f
        val fill = if (l.photos) 0x9E141416.toInt() else C.TILE
        val accent = if (it.overdue) l.warn else if (it.kind == "todo") l.fg else it.color
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { setColor(fill); cornerRadius = r }
            clipToOutline = true
        }
        row.addView(View(ctx).apply { setBackgroundColor(accent) }, LinearLayout.LayoutParams((l.small * 0.14f).coerceAtLeast(3f).toInt(), -1))
        val pad = (l.small * 0.4f).toInt()
        val s = it.start; val e = it.end
        val running = it.kind == "event" && s != null && e != null && now in s until e
        val (big, sub) = when {
            it.overdue -> "!" to (s?.let { Agenda.shortDay(it, zone) } ?: "")
            s == null -> (Mdi.glyph("checkbox-blank-outline") ?: "") to ""
            running && !it.allDay -> Agenda.t(8) to (Agenda.t(4) + " " + HaTime.time(e!!, zone))
            it.allDay -> Agenda.t(3) to Agenda.shortDay(s, zone)
            else -> HaTime.time(s, zone) to Agenda.shortDay(s, zone)
        }
        val word = big.length > 5
        val tc = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        tc.addView(l.text(l.small * (if (word) 0.72f else 1.05f) * l.k, if (it.overdue) l.warn else l.fg).apply {
            text = big; gravity = Gravity.CENTER; maxLines = 1; if (s == null) typeface = Mdi.typeface })
        if (sub.isNotEmpty()) tc.addView(l.text(l.small * 0.58f * l.k, if (it.overdue) l.warn else l.dim).apply { text = sub; gravity = Gravity.CENTER; maxLines = 1 })
        row.addView(tc, LinearLayout.LayoutParams((l.small * 2.6f * l.k).toInt(), -2).apply { marginStart = pad / 2; topMargin = pad; bottomMargin = pad })
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.START }
        col.addView(title(it, l, 0.95f))
        val second = when {
            it.overdue -> Agenda.t(5)
            it.location.isNotEmpty() -> it.location
            running || it.allDay || s == null -> ""
            it.kind == "event" -> Agenda.t(4) + " " + HaTime.time(e!!, zone)
            else -> ""
        }
        if (second.isNotEmpty()) col.addView(l.text(l.small * 0.62f * l.k, if (it.overdue) l.warn else l.dim).apply {
            text = second; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.START; maxWidth = (l.maxW * 0.7f).toInt() })
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = pad / 2; marginEnd = pad })
        return row
    }

    private fun timelineRow(ctx: Context, it: Agenda.Item, now: Long, zone: ZoneId, l: Look, first: Boolean, last: Boolean): View {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val dot = if (it.overdue) l.warn else if (it.kind == "todo") l.fg else it.color
        val line = (l.fg and 0x00FFFFFF) or 0x55000000
        val tSize = l.small * l.k
        row.addView(Rail(ctx, dot, line, tSize * 0.55f, tSize * 0.24f, first, last), LinearLayout.LayoutParams((tSize * 0.9f).toInt(), -1))
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.START; setPadding(0, 0, 0, (l.small * 0.4f).toInt()) }
        col.addView(title(it, l))
        Agenda.secondary(it, now, zone).ifEmpty { null }?.let { sec ->
            col.addView(l.text(l.small * 0.68f * l.k, if (it.overdue) l.warn else l.dim).apply { text = sec; maxLines = 1; gravity = Gravity.START })
        }
        row.addView(col)
        return row
    }

    private fun nowMarker(ctx: Context, now: Long, zone: ZoneId, l: Look): View {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val h = (l.small * 0.12f).coerceAtLeast(3f)
        row.addView(Dash(ctx, NOW_COLOR, h), LinearLayout.LayoutParams(0, (h * 2).toInt(), 1f))
        row.addView(l.text(l.small * 0.55f * l.k, NOW_COLOR).apply { text = Agenda.t(8) },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = (l.small * 0.25f).toInt() })
        row.setPadding(0, 0, 0, (l.small * 0.35f).toInt())
        return row
    }

    /** Senkrechte Linie mit Punkt auf Höhe der Titelzeile. */
    private class Rail(ctx: Context, val dot: Int, val line: Int, val cy: Float, val r: Float, val first: Boolean, val last: Boolean) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val cx = r * 1.3f
            p.color = line; p.strokeWidth = (r * 0.35f).coerceAtLeast(2f)
            c.drawLine(cx, if (first) cy else 0f, cx, if (last) cy else height.toFloat(), p)
            p.color = dot; c.drawCircle(cx, cy, r, p)
        }
    }

    private class Dash(ctx: Context, val color: Int, val w: Float) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; pathEffect = DashPathEffect(floatArrayOf(w * 3, w * 2), 0f) }
        override fun onDraw(c: Canvas) { p.color = color; p.strokeWidth = w * 0.6f; c.drawLine(0f, height / 2f, width.toFloat(), height / 2f, p) }
    }
}
