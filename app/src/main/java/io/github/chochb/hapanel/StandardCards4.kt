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
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 5)

    private fun message(id: String, ev: JSONObject): String {
        ev.optString("message").ifEmpty { null }?.let { return it }
        val s = ev.optString("state")
        val de = I18n.de
        val d = Ha.domain(id)
        return when {
            s == "on" && d != "binary_sensor" -> if (de) "wurde eingeschaltet" else "turned on"
            s == "off" && d != "binary_sensor" -> if (de) "wurde ausgeschaltet" else "turned off"
            s == "unavailable" -> if (de) "wurde nicht verfügbar" else "became unavailable"
            s == "open" -> if (de) "wurde geöffnet" else "was opened"
            s == "closed" -> if (de) "wurde geschlossen" else "was closed"
            s == "locked" -> if (de) "wurde verriegelt" else "was locked"
            s == "unlocked" -> if (de) "wurde entriegelt" else "was unlocked"
            s == "home" -> if (de) "ist zu Hause angekommen" else "arrived home"
            s == "not_home" -> if (de) "ist weggegangen" else "left home"
            else -> {
                val st = EntityState(s, JSONObject().apply { p0?.state(id)?.attrs?.let { a -> a.keys().forEach { k -> put(k, a.opt(k)) } } })
                val txt = Ha.stateText(id, st)
                if (de) "hat sich zu $txt geändert" else "changed to $txt"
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
        val empty = TextView(ctx).apply { text = if (I18n.de) "Keine Einträge" else "No entries"; setTextColor(C.DIM); gravity = Gravity.CENTER; setPadding(0, ctx.dpi(16), 0, ctx.dpi(16)) }
        val events = ArrayList<JSONObject>()
        val nameDetail = card.optString("name_detail", "auto").let { if (it == "auto") (if (ents.size <= 1) "none" else "area") else it }
        fun render() {
            list.removeAllViews()
            if (events.isEmpty()) { list.addView(empty, LinearLayout.LayoutParams(MATCH, WRAP)); return }
            var lastDay = ""
            val dayF = java.text.SimpleDateFormat(if (I18n.de) "d. MMMM yyyy" else "MMMM d, yyyy", I18n.locale)
            val today = dayF.format(java.util.Date()); val yesterday = dayF.format(java.util.Date(System.currentTimeMillis() - 86_400_000))
            val sorted = events.sortedByDescending { it.optDouble("when") }.take(100)
            sorted.forEachIndexed { i, ev ->
                val whenMs = (ev.optDouble("when") * 1000).toLong()
                val day = dayF.format(java.util.Date(whenMs))
                val newDay = day != lastDay
                if (newDay) {
                    // Tageskopf wie HA 2026: „Heute · 22. November 2026“ (16 medium), der oberste mit dunklem Band
                    val label = when (day) { today -> if (I18n.de) "Heute · $day" else "Today · $day"; yesterday -> if (I18n.de) "Gestern · $day" else "Yesterday · $day"
                        else -> java.text.SimpleDateFormat(if (I18n.de) "EEEE · d. MMMM yyyy" else "EEEE · MMMM d, yyyy", I18n.locale).format(java.util.Date(whenMs)) }
                    val h = StdUtil.text(ctx, 16f, C.TEXT, 500).apply { text = label; setPadding(ctx.dpi(16), ctx.dpi(10), ctx.dpi(16), ctx.dpi(10)) }
                    if (lastDay.isEmpty()) h.setBackgroundColor(0x40000000)
                    list.addView(h, LinearLayout.LayoutParams(MATCH, WRAP).apply { if (lastDay.isNotEmpty()) topMargin = ctx.dpi(12) })
                    lastDay = day
                }
                val next = sorted.getOrNull(i + 1)
                val sameDayNext = next != null && dayF.format(java.util.Date((next.optDouble("when") * 1000).toLong())) == day
                val id = ev.optString("entity_id")
                val st = EntityState(ev.optString("state"), p.state(id)?.attrs ?: JSONObject())
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP; minimumHeight = ctx.dpi(62) }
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
                val name = ev.optString("name").ifEmpty { p.state(id)?.let { Ha.friendly(it, id) } ?: id }
                val stTxt = ev.optString("message").ifEmpty { null } ?: Ha.stateText(id, st)
                // name_detail (auto: eine Entität → none, sonst Name; area zusätzlich Bereich)
                if (nameDetail == "none") texts.addView(StdUtil.text(ctx, 16f, C.TEXT).apply { text = stTxt })
                else {
                    texts.addView(StdUtil.text(ctx, 16f, C.TEXT, 500).apply { text = name })
                    if (nameDetail == "area") Registry.area(id)?.let { a -> texts.addView(StdUtil.text(ctx, 14f, C.DIM).apply { text = a; setPadding(0, ctx.dpi(8), 0, 0) }) }
                }
                row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = ctx.dpi(20) })
                val right = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
                if (nameDetail != "none") right.addView(StdUtil.text(ctx, 16f, C.TEXT).apply { text = stTxt; gravity = Gravity.END })
                right.addView(StdUtil.text(ctx, 14f, C.DIM).apply {
                    text = java.text.SimpleDateFormat("HH:mm:ss", I18n.locale).format(java.util.Date(whenMs)); gravity = Gravity.END; if (nameDetail != "none") setPadding(0, ctx.dpi(8), 0, 0) })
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
