package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** alert wie hui-alert-card: Kachel, bei aktivem Melder Fläche in Alarmfarbe (0,3) bzw. pulsierend; Zustand · Zeit · Bereich. */
object AlertCardType : CardType {
    override val types = setOf("alert")
    override val specs = mapOf("alert" to """
        {"keys": ["entity", "name", "icon", "alert_color", "clear_color", "pulse", "hide_state", "vertical",
                  "tap_action", "hold_action", "double_tap_action"]}
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = if (card.optBoolean("vertical")) SectionGrid.LP(6, 2) else SectionGrid.LP(6, 1)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { return null }
        val t = MiniTile(p, card.optBoolean("vertical"), false)
        val frame = FrameLayout(ctx).apply { background = cardBg(ctx); clipToOutline = true }
        val tint = View(ctx)
        val radius = ctx.dpf(Theme.cardRadius())
        frame.addView(tint, FrameLayout.LayoutParams(MATCH, MATCH))
        frame.addView(t.root, FrameLayout.LayoutParams(MATCH, MATCH))
        var anim: android.animation.ObjectAnimator? = null
        p.bind(id) {
            val st = p.state(id)
            val active = StateColor.isActive(id, st)
            val cfg = if (active) card.optString("alert_color", "state") else card.optString("clear_color", "none")
            val color: Int? = when (cfg) { "none", "" -> null; "state" -> StateColor.stateColor(id, st); else -> StateColor.named(cfg) ?: Theme.parse(cfg) }
            val iconCol = color ?: C.DIM
            val sec = if (card.optBoolean("hide_state")) null else listOfNotNull(Ha.stateText(id, st),
                st?.lc?.takeIf { it > 0 }?.let { StdUtil.relShort(it) }, Registry.area(id)).joinToString(" · ")
            t.set(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), iconCol, Ha.cardName(card, "name", st, id) ?: id, sec)
            tint.background = GradientDrawable().apply { cornerRadius = radius; setColor(color ?: 0) }
            anim?.cancel(); anim = null
            if (color != null && active && card.optBoolean("pulse")) {
                anim = android.animation.ObjectAnimator.ofFloat(tint, "alpha", 0f, 0.3f).apply {
                    duration = 1000; repeatMode = android.animation.ValueAnimator.REVERSE; repeatCount = android.animation.ValueAnimator.INFINITE; start()
                }
            } else tint.alpha = if (color != null) 0.3f else 0f
        }
        attachActions(frame, p, card, id, "more-info")
        return frame
    }
}

/** plant-status wie hui-plant-status-card: Kopf (Bild oder Name), Messwerte mit Symbol, Wert und Einheit; Probleme rot. */
object PlantStatusCardType : CardType {
    override val types = setOf("plant-status")
    override val specs = mapOf("plant-status" to """{"keys": ["entity", "name", "theme"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    private val ICONS = mapOf("moisture" to "mdi:water", "temperature" to "mdi:thermometer", "brightness" to "mdi:white-balance-sunny",
        "conductivity" to "mdi:emoticon-poop", "battery" to "mdi:battery")

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { return null }
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val header = StdUtil.text(ctx, 24f, C.TEXT).apply { setPadding(ctx.dpi(16), ctx.dpi(12), ctx.dpi(16), 0) }
        val content = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ctx.dpi(32), ctx.dpi(16), ctx.dpi(32), ctx.dpi(24)) }
        root.addView(header); root.addView(content, LinearLayout.LayoutParams(MATCH, WRAP))
        p.bind(id) {
            val st = p.state(id)
            header.text = Ha.cardName(card, "name", st, id) ?: id
            content.removeAllViews()
            val problems = st?.attrs?.optString("problem").orEmpty()
            for (k in listOf("moisture", "temperature", "brightness", "conductivity", "battery")) {
                if (st?.attrs?.has(k) != true) continue
                val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                val prob = problems.contains(k)
                col.addView(IconView(ctx, 24, false).apply { set(ICONS[k], StateColor.ICON, false) }, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { bottomMargin = ctx.dpi(8) })
                col.addView(TextView(ctx).apply {
                    text = Ha.fmtNum(st.attrs.optString(k)); setTextColor(if (prob) Theme.color("error-color", 0xFFDB4437.toInt()) else C.TEXT)
                    if (prob) setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER
                })
                st.attrs.optJSONObject("unit_of_measurement_dict")?.optString(k)?.ifEmpty { null }?.let { u ->
                    col.addView(TextView(ctx).apply { text = u; setTextColor(C.DIM); gravity = Gravity.CENTER })
                }
                content.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
            }
        }
        attachActions(root, p, card, id, "more-info")
        return root
    }
}

/** logbook wie hui-logbook-card: Einträge der letzten hours_to_show Stunden (logbook/event_stream) mit Symbol, Name, Meldung, Zeit. */
object LogbookCardType : CardType {
    override val types = setOf("logbook")
    override val specs = mapOf("logbook" to """
        {"keys": ["entities", "target", "title", "hours_to_show", "theme", "state_filter", "name_detail"]}
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 6)

    private fun message(id: String, ev: JSONObject): String {
        ev.optString("message").ifEmpty { null }?.let { return it }
        val s = ev.optString("state")
        val de = I18n.de
        val d = Ha.domain(id)
        return when {
            s == "on" && d != "binary_sensor" -> I18n.s(R.string.txt_turned_on)
            s == "off" && d != "binary_sensor" -> I18n.s(R.string.txt_turned_off)
            s == "unavailable" -> I18n.s(R.string.txt_became_unavailable)
            s == "open" -> I18n.s(R.string.txt_was_opened)
            s == "closed" -> I18n.s(R.string.txt_was_closed)
            s == "locked" -> I18n.s(R.string.txt_was_locked)
            s == "unlocked" -> I18n.s(R.string.txt_was_unlocked)
            s == "home" -> I18n.s(R.string.txt_arrived_home)
            s == "not_home" -> I18n.s(R.string.txt_left_home)
            else -> {
                val st = EntityState(s, JSONObject().apply { p0?.state(id)?.attrs?.let { a -> a.keys().forEach { k -> put(k, a.opt(k)) } } })
                val txt = Ha.stateText(id, st)
                I18n.s(R.string.log_changed_to, txt)
            }
        }
    }
    private var p0: Panel? = null

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        p0 = p
        val ents = card.optJSONArray("entities")?.let { a -> (0 until a.length()).map { i -> a.opt(i).let { o -> if (o is JSONObject) o.optString("entity") else o.toString() } } }
            ?: card.optJSONObject("target")?.opt("entity_id")?.let { o -> if (o is JSONArray) (0 until o.length()).map { o.optString(it) } else listOf(o.toString()) }
            ?: return null
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        card.optString("title").ifEmpty { null }?.let {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(cardHeader(ctx, it).apply { setPadding(paddingLeft, paddingTop, paddingRight, ctx.dpi(8)) }, LinearLayout.LayoutParams(0, WRAP, 1f))
            row.addView(IconView(ctx, 24, false).apply { set("mdi:chevron-right", C.TEXT, false) }, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)).apply { rightMargin = ctx.dpi(8) })
            root.addView(row)
        }
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, ctx.dpi(8)); clipChildren = false }
        val scroll = android.widget.ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; addView(list) }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        val empty = TextView(ctx).apply { text = I18n.s(R.string.txt_no_entries); setTextColor(C.DIM); gravity = Gravity.CENTER; setPadding(0, ctx.dpi(16), 0, ctx.dpi(16)) }
        val events = ArrayList<JSONObject>()
        // name_detail auto wie HA 2026.12 _getAutoNameDetail: eine Entität → none, gleiches Gerät → entity, gleicher Bereich → device, sonst area
        val nameDetail = card.optString("name_detail", "auto").let { nd ->
            if (nd != "auto") nd else if (ents.size <= 1) "none" else {
                val devs = ents.map { Registry.deviceOf(it) }.toSet(); val areas = ents.map { Registry.areaIdOf(it) }.toSet()
                if (devs.size == 1 && null !in devs) "entity" else if (areas.size == 1 && null !in areas) "device" else "area"
            } }
        fun render() {
            list.removeAllViews()
            if (events.isEmpty()) { list.addView(empty, LinearLayout.LayoutParams(MATCH, WRAP)); return }
            var lastDay = ""
            // ha-logbook-renderer: Tage nach Mitternacht des Geräts (setHours), Kopf formatDate, heute/gestern davor relativ (ab 3.3.2b9 HaTime)
            fun dayOf(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
            val todayDate = java.time.LocalDate.now()
            val sorted = events.sortedByDescending { it.optDouble("when") }.take(100)
            sorted.forEachIndexed { i, ev ->
                val whenMs = (ev.optDouble("when") * 1000).toLong()
                val day = dayOf(whenMs)
                val newDay = day != lastDay
                if (newDay) {
                    // Tageskopf wie HA 2026: „Heute · 22. November 2026“ (16 medium), der oberste mit dunklem Band
                    val full = HaTime.date(whenMs)
                    val diff = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.parse(day), todayDate)
                    val label = if (diff == 0L || diff == 1L) HaTime.cap(HaTime.formatRelative(HaTime.Diff(-diff, HaTime.Unit.DAY))) + " · " + full else full
                    val h = StdUtil.text(ctx, 16f, C.TEXT, 500).apply { text = label; setPadding(ctx.dpi(16), ctx.dpi(10), ctx.dpi(16), ctx.dpi(10)) }
                    if (lastDay.isEmpty()) h.setBackgroundColor(0x40000000)
                    list.addView(h, LinearLayout.LayoutParams(MATCH, WRAP).apply { if (lastDay.isNotEmpty()) topMargin = ctx.dpi(12) })
                    lastDay = day
                }
                val next = sorted.getOrNull(i + 1)
                val sameDayNext = next != null && dayOf((next.optDouble("when") * 1000).toLong()) == day
                val id = ev.optString("entity_id")
                val st = EntityState(ev.optString("state"), p.state(id)?.attrs ?: JSONObject())
                // ab 3.4.9b3: Meldung höchstens 60 % der Textbreite und umbrechen, der Name kürzt mit „…“ (wie .value/.subject in
                // ha-logbook-entry) – vorher drückte eine lange Meldung den Namen auf 0 px und schob das Chevron hinaus
                var valueTv: TextView? = null
                val row = object : LinearLayout(ctx) {
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        val w = MeasureSpec.getSize(widthMeasureSpec)
                        if (w > 0) valueTv?.maxWidth = logbookValueMax(w - paddingLeft - paddingRight - ctx.dpi(16 + 20 + 32 + 8))
                        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                    }
                }.apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP; minimumHeight = ctx.dpi(62) }
                // Zeitleiste: Punkt in Zustandsfarbe, Linie zum nächsten Eintrag desselben Tages
                val dotCol = if (st.state == "unavailable") 0 else (StateColor.stateColor(id, st) ?: if (StateColor.isActive(id, st)) C.PRIMARY else StateColor.INACTIVE)
                val line = object : View(ctx) {
                    val pnt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                    override fun onDraw(c: android.graphics.Canvas) {
                        val cx = width / 2f; val cy = ctx.dpf(10f); val r = ctx.dpf(6f)
                        pnt.color = HaUi.alpha(C.DIM, 0.5f); pnt.strokeWidth = ctx.dpf(2f)
                        if (sameDayNext) c.drawLine(cx, cy, cx, height.toFloat() + ctx.dpf(20f), pnt)
                        if (dotCol == 0) { pnt.style = android.graphics.Paint.Style.STROKE; pnt.color = C.DIM; c.drawCircle(cx, cy, r - ctx.dpf(1f), pnt) }
                        else { pnt.style = android.graphics.Paint.Style.FILL; pnt.color = dotCol; c.drawCircle(cx, cy, r, pnt) }
                        pnt.style = android.graphics.Paint.Style.FILL
                    }
                }
                row.addView(line, LinearLayout.LayoutParams(ctx.dpi(16), MATCH))
                row.clipChildren = false
                val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                // entityDisplay: primär eigener Entitätsname oder Gerät, sekundär Bereich ▸ Gerät (Gerät nur, wenn die Entität einen eigenen Namen hat)
                val (enName, devName, areaNm) = Registry.nameParts(id)
                val name = logbookName(ev, id, enName ?: devName) { p.state(id)?.let { Ha.friendly(it, id) } ?: id }
                val devQ = if (enName != null) devName else null
                val secondary = when (nameDetail) { "device" -> listOfNotNull(devQ); "area" -> listOfNotNull(areaNm, devQ); else -> emptyList() }
                    .joinToString(" ▸ ").ifEmpty { null }
                val stTxt = ev.optString("message").ifEmpty { null } ?: Ha.stateText(id, st)
                // name_detail (auto: eine Entität → none, sonst Name; area zusätzlich Bereich)
                if (nameDetail == "none") texts.addView(StdUtil.text(ctx, 16f, C.TEXT).apply { text = stTxt })
                else {
                    texts.addView(StdUtil.text(ctx, 16f, C.TEXT, 500).apply { text = name; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    secondary?.let { a -> texts.addView(StdUtil.text(ctx, 14f, C.DIM).apply { text = a; setPadding(0, ctx.dpi(8), 0, 0) }) }
                }
                row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = ctx.dpi(20) })
                val right = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
                if (nameDetail != "none") right.addView(StdUtil.text(ctx, 16f, C.TEXT).apply { text = stTxt; gravity = Gravity.END; maxLines = Int.MAX_VALUE; ellipsize = null; valueTv = this })
                right.addView(StdUtil.text(ctx, 14f, C.DIM).apply {
                    text = HaTime.timeWithSeconds(whenMs); gravity = Gravity.END; if (nameDetail != "none") setPadding(0, ctx.dpi(8), 0, 0) })
                row.addView(right, LinearLayout.LayoutParams(WRAP, WRAP))
                row.addView(IconView(ctx, 24, false).apply { set("mdi:chevron-right", C.TEXT, false) }, LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(40)).apply { leftMargin = ctx.dpi(8); gravity = Gravity.CENTER_VERTICAL })
                row.setPadding(ctx.dpi(16), ctx.dpi(10), ctx.dpi(12), ctx.dpi(10))
                row.setOnClickListener { MoreInfo.show(p, id) }
                list.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
                if (sameDayNext) list.addView(View(ctx).apply { setBackgroundColor(Theme.color("divider-color", 0x1FFFFFFF)) },
                    LinearLayout.LayoutParams(MATCH, ctx.dpi(1)).apply { leftMargin = ctx.dpi(52); rightMargin = ctx.dpi(16) })
            }
        }
        render()
        val hours = card.optDouble("hours_to_show", 24.0)
        p.subscription { c ->
            val start = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                .format(java.util.Date(System.currentTimeMillis() - (hours * 3600_000).toLong()))
            events.clear()
            c.subscribe(JSONObject().put("type", "logbook/event_stream").put("start_time", start).put("entity_ids", JSONArray(ents))) { msg ->
                val evs = msg.optJSONArray("events") ?: return@subscribe
                // state_filter: nur Ereignisse mit diesen Zuständen (hui-logbook-card)
                val sf = card.optJSONArray("state_filter")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }
                for (i in 0 until evs.length()) evs.optJSONObject(i)?.let { if (sf == null || it.optString("state") in sf) events += it }
                root.post { render() }
            }
        }
        return root
    }
}

/** Zeilenumbruch links bündig mit Abständen (Legenden). */
class WrapRow(ctx: android.content.Context, private val hGap: Int, private val vGap: Int) : android.view.ViewGroup(ctx) {
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws); var x = 0; var y = 0; var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i); if (c.visibility == View.GONE) continue
            c.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + c.measuredWidth > w) { x = 0; y += rowH + vGap; rowH = 0 }
            x += c.measuredWidth + hGap; rowH = maxOf(rowH, c.measuredHeight)
        }
        setMeasuredDimension(w, if (childCount == 0) 0 else y + rowH)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; var x = 0; var y = 0; var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i); if (c.visibility == View.GONE) continue
            if (x > 0 && x + c.measuredWidth > w) { x = 0; y += rowH + vGap; rowH = 0 }
            c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
            x += c.measuredWidth + hGap; rowH = maxOf(rowH, c.measuredHeight)
        }
    }
}

/**
 * distribution wie hui-distribution-card (HA 2026.11, Messung 22.11.2026): Balken 12 hoch (Rand 2 oben/unten, Radius 4,
 * Fläche --secondary-background-color), Segmente nach Wert (SI-Präfix normiert), Farbe color bzw. --graph-color-n;
 * Legende darunter (Abstand 12, Umbruch, Lücke 12): Punkt 12, Name 12 px, Wert sekundär (Rand 4). Tippen auf die Legende
 * blendet aus, auf den Balken öffnet Details. Ohne „mehr anzeigen“ (alle Einträge sichtbar).
 */
object DistributionCardType : CardType {
    override val types = setOf("distribution")
    override val specs = mapOf("distribution" to """{"keys": ["title", "entities", "theme", "expand_legend"],
        "partial": {"entities": {"en": "All legend entries are shown (no 'show more')", "de": "Legende zeigt alle Einträge (ohne „mehr anzeigen“)"},
        "expand_legend": {"en": "Legend always fully shown", "de": "Legende immer vollständig"}}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    private fun si(v: Double, unit: String): Double = when {
        unit.length > 1 && unit[0] == 'k' -> v * 1e3
        unit.length > 1 && unit[0] == 'M' -> v * 1e6
        unit.length > 1 && unit[0] == 'G' -> v * 1e9
        unit.length > 1 && unit[0] == 'm' && unit != "min" -> v / 1e3
        else -> v
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val arr = card.optJSONArray("entities") ?: return null
        val ents = (0 until arr.length()).mapNotNull { i -> arr.opt(i).let { if (it is String) JSONObject().put("entity", it) else it as? JSONObject } }
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val title = card.optString("title").ifEmpty { null }
        if (title != null) root.addView(cardHeader(ctx, title))
        // .card-content: gemessen 8 (Theme), mit Titel −8 oben
        val pad = ctx.dpi(8)
        val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        root.addView(content, LinearLayout.LayoutParams(MATCH, WRAP).apply { if (title != null) topMargin = -ctx.dpi(8) })
        val barBg = Theme.color(arrayOf("secondary-background-color"), C.BTN)
        val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; clipToOutline = true
            background = GradientDrawable().apply { setColor(barBg); cornerRadius = ctx.dpf(4f) } }
        content.addView(bar, LinearLayout.LayoutParams(MATCH, ctx.dpi(12)).apply { topMargin = ctx.dpi(2); bottomMargin = ctx.dpi(2) })
        // keine Segmente: Hinweis statt Balken (empty-state)
        val empty = StdUtil.text(ctx, 16f, C.TEXT).apply { gravity = Gravity.CENTER; visibility = View.GONE; setPadding(ctx.dpi(16), ctx.dpi(16), ctx.dpi(16), ctx.dpi(16))
            text = I18n.s(R.string.txt_no_data_to_show_all_entities_are_hidden) }
        content.addView(empty, LinearLayout.LayoutParams(MATCH, WRAP))
        val legend = WrapRow(ctx, ctx.dpi(12), ctx.dpi(12))
        content.addView(legend, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(12) })
        val hidden = HashSet<String>()
        val segs = ents.map { View(ctx) }
        val items = ents.mapIndexed { i, e ->
            val col = e.optString("color").ifEmpty { null }?.let { StateColor.named(it) } ?: StatsUtil.color(i)
            val dot = View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col) } }
            val name = StdUtil.text(ctx, 12f, C.TEXT); val value = StdUtil.text(ctx, 12f, C.DIM)
            segs[i].setBackgroundColor(col)
            val id = e.optString("entity")
            segs[i].setOnClickListener { MoreInfo.show(p, id) }
            LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(dot, LinearLayout.LayoutParams(ctx.dpi(12), ctx.dpi(12)))
                addView(name, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(4) })
                addView(value, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(8) })
                minimumHeight = Math.round(ctx.dpf(19.2f))
            }.also { legend.addView(it) } to (name to value)
        }
        fun refresh() {
            bar.removeAllViews()
            bar.post { val none = bar.childCount == 0; bar.visibility = if (none) View.GONE else View.VISIBLE; empty.visibility = if (none) View.VISIBLE else View.GONE }
            ents.forEachIndexed { i, e ->
                val id = e.optString("entity"); val st = p.state(id)
                val raw = st?.state?.toDoubleOrNull() ?: Double.NaN
                val (row, tv) = items[i]
                tv.first.text = Ha.cardName(e, "name", st, id) ?: id
                tv.second.text = st?.let { Ha.stateText(id, it) } ?: ""
                val disabled = raw.isNaN() || raw <= 0
                row.alpha = if (disabled || id in hidden) 0.5f else 1f
                tv.first.paintFlags = if (id in hidden) tv.first.paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG else tv.first.paintFlags and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG.inv()
                if (!disabled && id !in hidden) bar.addView(segs[i], LinearLayout.LayoutParams(0, MATCH, si(raw, st?.attrs?.optString("unit_of_measurement").orEmpty()).toFloat()))
            }
        }
        ents.forEachIndexed { i, e ->
            val id = e.optString("entity")
            items[i].first.setOnClickListener { if (id in hidden) hidden.remove(id) else hidden.add(id); refresh() }
            p.bind(id) { refresh() }
        }
        return root
    }
}

/** ab 3.4.9b3: größte Breite der Meldung in einer Logbuch-Zeile – 60 % der Textbreite (ha-logbook-entry .value max-width). */
internal fun logbookValueMax(textWidth: Int): Int = (textWidth.coerceAtLeast(0) * 0.6f).toInt()

/** ab 3.4.9b2: Name eines Logbuch-Eintrags wie computeLogbookItem (HA-Frontend 20261230.0, #57243): ein Eintrag ohne
 *  Zustand (logbook.log mit Entität) zeigt den geloggten Namen, außer Automations-/Skript-Läufe; sonst wie bisher
 *  der Anzeigename der Entität (eigener Name oder Gerät), ersatzweise der Name aus dem Eintrag. */
internal fun logbookName(ev: JSONObject, id: String, display: String?, friendly: () -> String): String {
    val domain = id.substringBefore('.')
    val msg = if (ev.has("message") && !ev.isNull("message")) ev.optString("message") else null
    val run = (domain == "automation" || domain == "script") &&
        (msg == null || (if (domain == "script") msg == "started" else msg == "triggered" || msg.startsWith("triggered by ")))
    val logged = !ev.has("state") && !run
    val own = ev.optString("name").takeIf { it.isNotEmpty() && !ev.isNull("name") }
    return if (logged) own ?: display ?: friendly() else display ?: own ?: friendly()
}
