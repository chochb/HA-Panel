package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Abfahrten (custom:berlin-transport-card, vas3k/lovelace-berlin-transport-card) für die Integration berlin_transport.
 * Nachbau der Karte 1:1 (Maße in px = dp): Karte Innenabstand 10, Zeilenhöhe 2em (28 dp bei 14 sp);
 * Haltestelle 60 % Deckkraft, Abstand 10 10 10 5; Abfahrt oben 2 / unten 10, Spalten mit 20 Abstand:
 * Linie (min. 70, rechtsbündig, Pille Radius 20, Abstand 7 10 5, 120 % fett weiß auf Linienfarbe),
 * Richtung (füllt, mittig, darunter Störungen 80 % orange), Zeit (fett, rechts 10: Restminuten kursiv mit ′,
 * Abfahrtszeit, Verspätung 70 % dunkelrot/dunkelgrün). Störungen, die bei mehreren Abfahrten vorkommen,
 * stehen einmal oben. Ausgefallene Fahrten durchgestrichen, Farben halb entsättigt.
 * Ohne grid_options: 12 Spalten, 5 Reihen (getGridOptions), Überstand abgeschnitten.
 */
object BerlinTransportCard : CardType {
    override val types = setOf("custom:berlin-transport-card")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "custom:berlin-transport-card" to """
            {
              "keys": [
                "entity",
                "entities",
                "title",
                "max_entries",
                "show_stop_name",
                "show_cancelled",
                "show_delay",
                "show_absolute_time",
                "show_relative_time",
                "include_walking_time",
                "show_warnings"
              ]
            }
        """.trimIndent(),
    )

    /** getGridOptions der Karte: { rows: 5 }, Spalten wie HA-Standard 12. */
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 5)

    override fun create(card: JSONObject, p: Panel): View? {
        val ids = card.optString("entity").takeIf { it.isNotEmpty() }?.let { listOf(it) }
            ?: card.optJSONArray("entities")?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String } }
            ?: return null
        if (ids.isEmpty()) return null
        return View_(p, card, ids)
    }

    /** --warning-color (HA-Standard-Theme). */
    private const val WARNING = 0xFFFFA600.toInt()
    private const val DELAY_POS = 0xFF8B0000.toInt()
    private const val DELAY_NEG = 0xFF006400.toInt()

    /** Option wie in der Karte: `x || x === undefined` (fehlend = an). */
    private fun flag(c: JSONObject, k: String) = !c.has(k) || c.isNull(k) || c.optBoolean(k, false)

    /** grayscale(50%) wie CSS-Filter (Luminanzgewichte nach Filter Effects). */
    private fun gray50(c: Int): Int {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        val l = 0.2126 * r + 0.7152 * g + 0.0722 * b
        fun m(v: Int) = (v + (l - v) * 0.5).toInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(c), m(r), m(g), m(b))
    }

    private fun parseColor(s: String?): Int? = try { if (s.isNullOrEmpty()) null else Color.parseColor(s) } catch (e: Exception) { null }

    /** Störungen einer Abfahrt als Liste (Objekt, Liste oder Text wie in der Karte). */
    private fun warningsOf(d: JSONObject): List<Any> = when (val w = d.opt("warnings")) {
        is JSONArray -> (0 until w.length()).mapNotNull { w.opt(it)?.takeIf { x -> x != JSONObject.NULL } }
        is JSONObject -> listOf(w)
        is String -> listOf(w)
        else -> emptyList()
    }

    private fun summaryOf(w: Any): String = if (w is JSONObject) (if (w.isNull("summary")) "" else w.optString("summary")) else w.toString()
    private fun idOf(w: Any): String = if (w is JSONObject) (w.optString("id").takeIf { it.isNotEmpty() && !w.isNull("id") } ?: summaryOf(w)) else w.toString()
    private fun isCancelNote(w: Any) = summaryOf(w).lowercase().let { it == "trip canceled" || it == "trip cancelled" }

    @SuppressLint("ViewConstructor")
    private class View_(private val p: Panel, private val cfg: JSONObject, private val ids: List<String>) : LinearLayout(p.act) {
        private val ctx = p.act
        private val box = LinearLayout(ctx).apply { orientation = VERTICAL }
        private val tick = Runnable { render(); schedule() }

        init {
            orientation = VERTICAL
            background = cardBg(ctx)
            // ha-card padding 10; .container margin-bottom -10 → unten kein Abstand
            setPadding(ctx.dpi(10), ctx.dpi(10), ctx.dpi(10), 0)
            val title = cfg.optString("title").trim()
            if (title.isNotEmpty()) addView(TextView(ctx).apply {
                text = title; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f); setTextColor(C.TEXT)
                setPadding(ctx.dpi(16), ctx.dpi(12), ctx.dpi(16), ctx.dpi(16))
            })
            addView(box, LayoutParams(MATCH, WRAP))
            for (id in ids) p.bind(id) { render() }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); schedule() }
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(tick) }

        /** Restminuten laufen in HA mit jedem hass-Update weiter; hier zum Minutenwechsel neu zeichnen. */
        private fun schedule() { removeCallbacks(tick); postDelayed(tick, 60_000L - System.currentTimeMillis() % 60_000L + 200) }

        /** Text mit CSS-Zeilenhöhe (line-height in dp). */
        private fun text(s: CharSequence, sp: Float, lineDp: Float, color: Int = C.TEXT, bold: Boolean = false, italic: Boolean = false) =
            TextView(ctx).apply {
                text = s; setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp); setTextColor(color); includeFontPadding = false
                typeface = Typeface.create(Typeface.DEFAULT, when {
                    bold && italic -> Typeface.BOLD_ITALIC; bold -> Typeface.BOLD; italic -> Typeface.ITALIC; else -> Typeface.NORMAL
                })
                val fm = paint.fontMetrics
                val natural = fm.descent - fm.ascent
                val extra = (ctx.dpf(lineDp) - natural).coerceAtLeast(0f)
                setLineSpacing(extra, 1f)
                // Halbe Zusatzhöhe oben wie CSS (Text mittig in der Zeile); setLineSpacing wirkt nur zwischen Zeilen
                setPadding(0, (extra / 2).toInt(), 0, (extra / 2).toInt())
            }

        fun render() {
            box.removeAllViews()
            val maxEntries = cfg.optInt("max_entries", 10).let { if (it <= 0) 10 else it }
            val showStop = flag(cfg, "show_stop_name")
            val showCancelled = flag(cfg, "show_cancelled")
            val showDelay = flag(cfg, "show_delay")
            val showAbs = flag(cfg, "show_absolute_time")
            val showRel = flag(cfg, "show_relative_time")
            val walk = flag(cfg, "include_walking_time")
            val showWarn = flag(cfg, "show_warnings")
            for (id in ids) {
                val st = p.state(id)
                if (st == null) { box.addView(text("Entity $id not found.", 14f, 28f)); continue }
                if (showStop) box.addView(text(st.attrs.optString("friendly_name", id), 14f, 28f, HaUi.alpha(C.TEXT, 0.6f)).apply {
                    setPadding(ctx.dpi(5), paddingTop + ctx.dpi(10), ctx.dpi(10), paddingBottom + ctx.dpi(10))
                    // .stop: 48 hoch (HA-Messung 22.11.), ohne Rundungsverlust
                    minHeight = Math.round(ctx.dpf(48f))
                })
                if (st.state == "unavailable") { box.addView(text("No results due to API error.", 14f, 28f)); continue }
                val arr = st.attrs.optJSONArray("departures") ?: JSONArray()
                val deps = (0 until minOf(arr.length(), maxEntries)).mapNotNull { arr.optJSONObject(it) }

                // Störungen zählen: je Abfahrt einmal, ohne „Trip canceled“
                val counts = LinkedHashMap<String, Int>(); val objs = HashMap<String, Any>()
                for (d in deps) {
                    if (d.optBoolean("cancelled") && !showCancelled) continue
                    val seen = HashSet<String>()
                    for (w in warningsOf(d)) {
                        if (isCancelNote(w)) continue
                        val k = idOf(w); if (!seen.add(k)) continue
                        counts[k] = (counts[k] ?: 0) + 1; objs[k] = w
                    }
                }
                val seenSummary = HashSet<String>()
                val global = counts.filter { it.value > 1 }.keys.filter { seenSummary.add(summaryOf(objs[it]!!)) }
                if (showWarn && global.isNotEmpty()) {
                    box.addView(warnings(global.map { summaryOf(objs[it]!!) }).apply { setPadding(ctx.dpi(5), 0, 0, ctx.dpi(10)) })
                }

                val list = LinearLayout(ctx).apply { orientation = VERTICAL; setPadding(0, 0, 0, ctx.dpi(10)) }
                val now = System.currentTimeMillis()
                for (d in deps) {
                    if (d.optBoolean("cancelled") && !showCancelled) continue
                    val local = warningsOf(d).filter { !isCancelNote(it) && counts[idOf(it)] == 1 }.map { summaryOf(it) }
                    list.addView(departure(d, now, showRel, showAbs, showDelay, walk, if (showWarn) local else emptyList()))
                }
                box.addView(list)
            }
        }

        private fun warnings(items: List<String>): LinearLayout = LinearLayout(ctx).apply {
            orientation = VERTICAL
            for ((i, s) in items.withIndex()) {
                val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(IconView(ctx, 14, false).apply { set("mdi:alert-circle", WARNING, false) },
                    LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(4) })
                row.addView(text(s, 11.2f, 13.44f, WARNING), LayoutParams(0, WRAP, 1f))
                addView(row, LayoutParams(MATCH, WRAP).apply { if (i > 0) topMargin = ctx.dpi(2) })
            }
        }

        private fun departure(d: JSONObject, now: Long, showRel: Boolean, showAbs: Boolean, showDelay: Boolean,
                              walk: Boolean, local: List<String>): View {
            val cancelled = d.optBoolean("cancelled")
            fun c(col: Int) = if (cancelled) gray50(col) else col
            val row = LinearLayout(ctx).apply {
                orientation = HORIZONTAL; gravity = Gravity.TOP; isBaselineAligned = false  // CSS-Flex: oben, nicht Grundlinie
                setPadding(0, ctx.dpi(2), 0, ctx.dpi(10))
                // .departure: 42 hoch (2 + 30 + 10), ohne Rundungsverlust
                minimumHeight = Math.round(ctx.dpf(42f))
            }
            // Linie: Spalte min. 70 rechtsbündig, Pille
            val lineCol = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.END; minimumWidth = ctx.dpi(70) }
            val pill = TextView(ctx).apply {
                text = if (d.isNull("line_name")) "" else d.optString("line_name")
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16.8f); typeface = Typeface.DEFAULT_BOLD
                setTextColor(c(Color.WHITE)); includeFontPadding = false; gravity = Gravity.CENTER
                setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
                if (cancelled) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                background = GradientDrawable().apply {
                    cornerRadius = ctx.dpf(20f); setColor(c(parseColor(d.optString("color")) ?: C.BTN))
                }
                // line-height 1em + Abstand 7 oben / 5 unten = 28,8; Text 1 dp unter der Mitte
                translationY = 0f
                setPadding(ctx.dpi(10), ctx.dpi(1), ctx.dpi(10), 0)
            }
            lineCol.addView(pill, LayoutParams(WRAP, ctx.dpi(30)))
            row.addView(lineCol, LayoutParams(WRAP, WRAP))

            // Richtung + eigene Störungen
            val dir = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.CENTER_VERTICAL }
            dir.addView(text(if (d.isNull("direction")) "" else d.optString("direction"), 14f, 28f, c(C.TEXT)).apply {
                if (cancelled) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            })
            if (local.isNotEmpty()) dir.addView(warnings(local).apply { setPadding(0, ctx.dpi(5), 0, 0) })
            row.addView(dir, LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(20); gravity = Gravity.CENTER_VERTICAL })

            // Zeit: Restminuten, Abfahrtszeit, Verspätung
            val time = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.TOP; isBaselineAligned = false; setPadding(0, 0, ctx.dpi(10), 0) }
            if (showRel) {
                val ts = parseTs(d.optString("timestamp"))
                val w = if (walk) d.optInt("walking_time", 0) else 0
                val rel = if (ts == null) "NaN" else (Math.round((ts - now) / 60_000.0) - w).toString()
                time.addView(text("$rel′ ", 14f, 28f, c(C.TEXT), bold = true, italic = true).apply { strike(cancelled) })
            }
            if (showAbs) time.addView(text(absTime(d), 14f, 28f, c(C.TEXT), bold = true).apply { strike(cancelled) })
            if (showDelay) {
                // delay in s; null → leer; > 0 rot mit +, sonst grün („+0“ bei 0)
                val delay = if (d.isNull("delay")) null else d.optDouble("delay") / 60.0
                val s = when { delay == null -> ""; delay > 0 -> "+" + num(delay); delay == 0.0 -> "+0"; else -> num(delay) }
                time.addView(text(s, 9.8f, 19.6f, c(if (delay != null && delay > 0) DELAY_POS else DELAY_NEG), bold = true).apply {
                    gravity = Gravity.END; minWidth = ctx.dpi(12); strike(cancelled)
                })
            }
            row.addView(time, LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(20) })
            return row
        }

        private fun TextView.strike(on: Boolean) { if (on) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG }

        /** Zahl wie JS (ganze Zahlen ohne Nachkommastellen). */
        private fun num(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else v.toString()

        /** Abfahrtszeit: Attribut time (Karte v0.1.0), sonst HH:MM aus timestamp in Gerätezeit (v0.1.2). */
        private fun absTime(d: JSONObject): String {
            val t = if (d.isNull("time")) "" else d.optString("time")
            if (t.isNotEmpty()) return t
            val ts = parseTs(d.optString("timestamp")) ?: return ""
            return java.time.Instant.ofEpochMilli(ts).atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        }

        private fun parseTs(s: String): Long? = try {
            java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli()
        } catch (e: Exception) {
            try { java.time.LocalDateTime.parse(s).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (e2: Exception) { null }
        }
    }
}
