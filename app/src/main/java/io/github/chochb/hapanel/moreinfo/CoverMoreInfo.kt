package io.github.chochb.hapanel

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.lang.ref.WeakReference
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * HA 2026.12 more-info-cover: gezeichnete Abdeckung als Bedienung (CoverDrawing), darunter Umschalter Position/Lamellen
 * (wie Licht Helligkeit/Farbe), beschriftete Tasten Öffnen/Stopp/Schließen und Lieblingspositionen aus der
 * Entitätsregistrierung (Vorgabe 0/25/75/100). Kopfzeile zeigt beim Ziehen den Wert, danach „Angefordert …“ bis die
 * Abdeckung ankommt oder stehen bleibt (cover-request-controller.ts).
 */
object CoverMoreInfo {
    /** Zustandskopf der offenen Detailansicht (id, Zustand, Zeile darunter). */
    var header: Triple<String, TextView, TextView>?
        get() = headerRef?.get()
        set(v) { headerRef = v?.let { WeakReference(it) } }
    private var headerRef: WeakReference<Triple<String, TextView, TextView>>? = null

    private const val OPEN = 1; private const val CLOSE = 2; private const val SET_POS = 4; private const val STOP = 8
    private const val OPEN_TILT = 16; private const val CLOSE_TILT = 32; private const val STOP_TILT = 64; private const val SET_TILT = 128
    private val DEFAULT_FAVORITES = listOf(0, 25, 75, 100)

    fun build(p: Panel, id: String, into: LinearLayout) {
        val ctx = p.act
        val dm = ctx.resources.displayMetrics
        fun sf() = p.state(id)?.attrs?.optInt("supported_features", 0) ?: 0
        fun has(f: Int) = sf() and f != 0
        val hasPos = has(OPEN) || has(CLOSE) || has(STOP) || has(SET_POS)
        val hasTilt = has(OPEN_TILT) || has(CLOSE_TILT) || has(STOP_TILT) || has(SET_TILT)
        var mode = if (hasTilt && !hasPos) "tilt" else "position"

        // Anforderung (cover-request-controller.ts)
        var request: CoverDrawing.Request? = null
        var reqStart: Int? = null
        var reqMoving = false
        var drag: CoverDrawing.Drag? = null

        // Zeichnung: clamp(200, 45vh, 300), quadratisch
        // Zeichnung: clamp(200, 45vh, 300), quadratisch; auf kleinen Bildschirmen per fitToSheet() kleiner (#39)
        val sizeDp = MoreInfoControls.bigHeight(ctx).coerceIn(200f, 300f)
        val small = MoreInfoControls.smallScreen(ctx)  // ab 2.52b4 (#39): engere Abstände, niedrigere Tasten
        fun gap(dp: Int) = ctx.dpi(if (small) dp / 2 else dp)
        val drawing = CoverDrawing(ctx).apply {
            frameColor = over(C.DIALOG, C.DISABLED, 0.2f)
            dark = Theme.dark
        }
        val sizePx = (sizeDp * dm.density).roundToInt()
        val main = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        main.addView(drawing, LinearLayout.LayoutParams(sizePx, sizePx))
        into.addView(main, LinearLayout.LayoutParams(MATCH, WRAP))

        fun current(m: String): Int? = drawing.currentValue(m)?.roundToInt()
        fun fmt(v: Int) = "$v %"

        fun refreshHeader() {
            val h = headerRef?.get() ?: return
            if (h.first != id) return
            val st = p.state(id) ?: return
            val d = drag
            val dragText = when {
                d == null -> null
                d.swipeAction == null -> fmt(d.value)
                !d.passedHalfway -> null
                d.swipeAction == "close" -> I18n.s(R.string.cover_closes_on_release)
                else -> I18n.s(R.string.cover_opens_on_release)
            }
            val attr = if (mode == "tilt") "current_tilt_position" else "current_position"
            val v = st.attrs.optDouble(attr, 0.0).let { if (it.isNaN()) 0 else it.roundToInt() }
            val base = Ha.stateText(id, st).substringBefore(" · ")
            // ab 3.4.2b6 (HA frontend #57185): Lamellen können bei offenem Rollo auf 0 stehen – 0 % nur bei Position oder „geschlossen“ weglassen
            val hide = !st.attrs.has(attr) || st.attrs.isNull(attr) || (v == 0 && (mode == "position" || st.state == "closed"))
            h.second.text = dragText ?: if (hide) base else "$base · ${fmt(v)}"
            h.second.setTextColor(if (dragText != null) StateColor.tileColor(id, st, null) else C.TEXT)
            val r = request
            val hint = when {
                d != null && d.swipeAction == null -> current(mode)?.let { I18n.s(R.string.cover_currently, fmt(it)) } ?: I18n.s(R.string.cover_currently_unknown)
                r != null && d == null -> if (!drawing.canSetValue(r.mode)) I18n.s(if (r.value != 0) R.string.cover_requested_open else R.string.cover_requested_closed)
                    else I18n.s(R.string.cover_requested, fmt(r.value))
                else -> null
            }
            if (hint != null) h.third.text = hint
            else if (d == null && r == null) {
                h.third.text = st.lc.takeIf { it > 0 }?.let { TodoListCard.relative(java.time.Instant.ofEpochMilli((it * 1000).toLong()).atZone(java.time.ZoneId.systemDefault())) } ?: ""
            }
        }

        fun setRequest(r: CoverDrawing.Request?) { request = r; reqMoving = false; drawing.request = r; refreshHeader() }

        fun command(m: String, action: String, value: Int?) {
            val svc = when (action) {
                "set" -> if (m == "tilt") "cover.set_cover_tilt_position" else "cover.set_cover_position"
                "open" -> if (m == "tilt") "cover.open_cover_tilt" else "cover.open_cover"
                "close" -> if (m == "tilt") "cover.close_cover_tilt" else "cover.close_cover"
                else -> if (m == "tilt") "cover.stop_cover_tilt" else "cover.stop_cover"
            }
            val data = JSONObject()
            if (action == "set" && value != null) data.put(if (m == "tilt") "tilt_position" else "position", value)
            p.callEntity(svc, id, data)
            if (action == "stop") { if (request?.mode == m) setRequest(null); return }
            val a = p.state(id)?.attrs ?: JSONObject()
            val target = when {
                action == "set" -> value ?: return
                m == "tilt" && action == "open" -> a.optDouble("open_tilt_position", 100.0).roundToInt()
                m == "tilt" -> a.optJSONArray("closed_tilt_positions")?.optInt(0, 0) ?: 0
                action == "open" -> 100
                else -> 0
            }
            val start = current(m)
            setRequest(if (start == target) null else CoverDrawing.Request(m, target))
            reqStart = start
        }

        drawing.onCommand = { m, action, value -> command(m, action, value) }
        drawing.onDrag = { d -> drag = d; refreshHeader() }

        // Umschalter Position / Lamellen
        val toggles = ArrayList<Pair<View, String>>()
        fun markToggles() {
            for ((v, m) in toggles) v.background = if (m == mode) GradientDrawable().apply {
                cornerRadius = ctx.dpf(Theme.len("var(--ha-border-radius-2xl)") ?: 20f); setColor(HaUi.alpha(C.TEXT, 0.15f)) } else null
        }
        // Tasten und Favoriten werden je Modus neu aufgebaut
        val buttonRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val favBox = FavRow(ctx)
        var favEntry: JSONObject? = null

        val buttons = ArrayList<Pair<String, View>>()
        fun buildButtons() {
            buttonRow.removeAllViews(); buttons.clear()
            val tilt = mode == "tilt"
            val list = listOf(
                Triple("open", if (tilt) OPEN_TILT else OPEN, if (tilt) "mdi:arrow-top-right" else MoreInfoControls.coverIcon(p, id, true)),
                Triple("stop", if (tilt) STOP_TILT else STOP, "mdi:stop"),
                Triple("close", if (tilt) CLOSE_TILT else CLOSE, if (tilt) "mdi:arrow-bottom-left" else MoreInfoControls.coverIcon(p, id, false)),
            ).filter { has(it.second) }
            val maxW = ctx.dpi(104)
            list.forEachIndexed { i, (action, _, icon) ->
                val label = I18n.s(when (action) { "open" -> R.string.cover_open; "stop" -> R.string.cover_stop; else -> R.string.cover_close })
                val b = LabeledButton(ctx, icon, label) { command(mode, action, null) }
                buttonRow.addView(b, LinearLayout.LayoutParams(0, ctx.dpi(if (small) 52 else 64), 1f).apply { if (i > 0) marginStart = ctx.dpi(12) })
                buttons += action to b
            }
            // flex 1, max 104: Reihe höchstens so breit wie die Tasten
            buttonRow.layoutParams = (buttonRow.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(WRAP, WRAP)).apply {
                width = min(min(ctx.dpi(360), dm.widthPixels - ctx.dpi(32)), list.size * maxW + (list.size - 1).coerceAtLeast(0) * ctx.dpi(12)); gravity = Gravity.CENTER_HORIZONTAL
            }
        }

        fun favorites(): List<Int> {
            val e = favEntry ?: return emptyList()
            val key = if (mode == "tilt") "favorite_tilt_positions" else "favorite_positions"
            val arr = e.optJSONObject("options")?.optJSONObject("cover")?.optJSONArray(key) ?: return DEFAULT_FAVORITES
            return (0 until arr.length()).mapNotNull { (arr.opt(it) as? Number)?.toInt()?.coerceIn(0, 100) }.distinct()
        }

        fun buildFavorites() {
            favBox.removeAllViews()
            if (favEntry == null || !drawing.canSetValue(mode)) { favBox.visibility = View.GONE; return }
            val favs = favorites()
            favBox.visibility = if (favs.isEmpty()) View.GONE else View.VISIBLE
            val active = StateColor.tileColor(id, p.state(id), null)
            val cur = current(mode)
            val off = p.state(id)?.state == "unavailable"
            for (f in favs) {
                val chip = TextView(ctx).apply {
                    text = "$f%"; gravity = Gravity.CENTER; haFont("m", 14f); setTextColor(C.TEXT)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    val on = cur == f
                    background = GradientDrawable().apply { cornerRadius = ctx.dpf(18f); setColor(if (on) active else C.BTN) }
                    if (on) setTextColor(0xFFFFFFFF.toInt())
                    isEnabled = !off; alpha = if (off) 0.5f else 1f
                    setOnClickListener { command(mode, "set", f) }
                }
                favBox.addView(chip, FrameLayout.LayoutParams(ctx.dpi(72), ctx.dpi(36)))
            }
        }

        if (hasPos && hasTilt) {
            val group = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply { setColor(HaUi.alpha(C.DISABLED, 0.2f)); cornerRadius = ctx.dpf(Theme.len("var(--ha-border-radius-4xl)") ?: 28f) }
                setPadding(ctx.dpi(4), ctx.dpi(4), ctx.dpi(4), ctx.dpi(4))
            }
            for ((icon, m) in listOf("mdi:arrow-up-down" to "position", "mdi:angle-acute" to "tilt")) {
                val cell = FrameLayout(ctx).apply {
                    addView(IconView(ctx, 24, false).apply { set(icon, C.TEXT, false) }, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
                    contentDescription = I18n.s(if (m == "tilt") R.string.cover_tilt else R.string.cover_position)
                    setOnClickListener {
                        if (mode == m) return@setOnClickListener
                        mode = m; drawing.mode = m; markToggles(); buildButtons(); buildFavorites(); refreshHeader()
                        p.state(id)?.let { st -> updateButtons(buttons, st, mode) }
                    }
                }
                group.addView(cell, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
                toggles += cell to m
            }
            markToggles()
            main.addView(group, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = gap(16) })
        }
        drawing.mode = mode
        buildButtons()
        into.addView(buttonRow, (buttonRow.layoutParams as LinearLayout.LayoutParams).apply { topMargin = gap(24) })
        into.addView(favBox, LinearLayout.LayoutParams(min(ctx.dpi(384), dm.widthPixels), WRAP).apply { topMargin = gap(24); gravity = Gravity.CENTER_HORIZONTAL })
        favBox.visibility = View.GONE

        // ab 2.52b3 (#39): auf kleinen Bildschirmen (NSPanel Pro 480 × 480) die Zeichnung so weit verkleinern (min. 80 dp),
        // dass Umschalter, Tasten und Favoriten im sichtbaren Teil des Blatts liegen. Gemessen statt geschätzt: Kopf und
        // Systemleisten sind je Gerät verschieden hoch. Nur verkleinern, nie wieder vergrößern (keine Layout-Schleife).
        var fitSize = sizePx
        fun fitToSheet() {
            var sv: View? = into
            while (sv != null && sv !is android.widget.ScrollView) sv = sv.parent as? View
            val scroll = sv as? android.widget.ScrollView ?: return
            if (scroll.height <= 0) return
            val last = if (favBox.visibility == View.VISIBLE) favBox else buttonRow
            if (last.height <= 0) return
            val r = android.graphics.Rect(); last.getDrawingRect(r)
            scroll.offsetDescendantRectToMyCoords(last, r)
            val over = r.bottom + ctx.dpi(12) - scroll.height
            if (over <= 0) return
            val next = (fitSize - over).coerceAtLeast(ctx.dpi(80))
            if (next >= fitSize) return
            fitSize = next
            drawing.layoutParams = (drawing.layoutParams as LinearLayout.LayoutParams).apply { width = next; height = next }
        }
        into.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> into.post { fitToSheet() } }

        // Lieblingspositionen aus der Registrierung (nur mit Eintrag, wie HA)
        p.subscription { cl ->
            cl.request(JSONObject().put("type", "config/entity_registry/get").put("entity_id", id)) { ok, msg ->
                if (!ok) return@request
                val r = msg.optJSONObject("result") ?: return@request
                ctx.runOnUiThread { favEntry = r; buildFavorites() }
            }
        }

        p.bind(id) {
            val st = p.state(id) ?: return@bind
            drawing.dark = Theme.dark
            drawing.update(st.attrs.optString("device_class"), st.state, st.attrs)
            // Anforderung beenden: angekommen, oder nach Fahrt stehen geblieben, oder anderswo verstellt
            request?.let { r ->
                val v = current(r.mode)
                when {
                    v == r.value -> setRequest(null)
                    st.state == "opening" || st.state == "closing" -> reqMoving = true
                    reqMoving || (v != null && v != reqStart) -> setRequest(null)
                }
            }
            updateButtons(buttons, st, mode)
            if (favBox.visibility == View.VISIBLE || favEntry != null) buildFavorites()
            refreshHeader()
        }
    }

    /** canOpen/canClose/canStop (data/cover.ts), Lamellen: canOpenTilt/canCloseTilt. */
    private fun updateButtons(buttons: List<Pair<String, View>>, st: EntityState, mode: String) {
        val a = st.attrs
        val off = st.state == "unavailable"
        val assumed = a.optBoolean("assumed_state")
        val pos = if (a.has("current_position") && !a.isNull("current_position")) a.optInt("current_position") else null
        val tilt = if (a.has("current_tilt_position") && !a.isNull("current_tilt_position")) a.optInt("current_tilt_position") else null
        val openTilt = a.optDouble("open_tilt_position", 100.0).roundToInt()
        val closedTilt = a.optJSONArray("closed_tilt_positions")?.let { arr -> (0 until arr.length()).map { arr.optInt(it) } } ?: listOf(0)
        for ((k, b) in buttons) {
            b.isEnabled = !off && when {
                k == "stop" -> true
                mode == "tilt" && k == "open" -> assumed || tilt != openTilt
                mode == "tilt" -> assumed || !(tilt != null && tilt in closedTilt)
                k == "open" -> assumed || (!CoverState.fullyOpen(st) && st.state != "opening")
                else -> assumed || (!(if (pos != null) pos == 0 else st.state == "closed") && st.state != "closing")
            }
            b.alpha = if (b.isEnabled) 1f else 0.5f
        }
    }

    /** ha-more-info-cover-buttons: Symbol 22 über Beschriftung (12, medium), Höhe 64, Radius xl. */
    private class LabeledButton(ctx: android.content.Context, icon: String, label: String, onClick: () -> Unit) : FrameLayout(ctx) {
        init {
            val r = ctx.dpf(Theme.px("ha-border-radius-xl") ?: 16f)
            val fill = GradientDrawable().apply { cornerRadius = r; setColor(Theme.color("control-button-background-color", HaUi.alpha(C.DISABLED, 0.2f)).let { c -> if (android.graphics.Color.alpha(c) == 255) HaUi.alpha(c, 0.2f) else c }) }
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(HaUi.alpha(C.TEXT, 0.12f)), fill, null)
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            col.addView(IconView(ctx, 22, false).apply { set(icon, Theme.color("control-button-icon-color", C.TEXT), false) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL })
            col.addView(TextView(ctx).apply {
                text = label; haFont("s", 12f); setTextColor(C.TEXT); maxLines = 1
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ctx.dpi(4); gravity = Gravity.CENTER_HORIZONTAL })
            addView(col, LayoutParams(WRAP, WRAP, Gravity.CENTER))
            contentDescription = label
            setOnClickListener { onClick() }
        }
    }

    /** Lieblingspositionen: Pillen 72×36, Abstand 16, umbrechend, mittig. */
    private class FavRow(ctx: android.content.Context) : FrameLayout(ctx) {
        private val gap = ctx.dpi(16)
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            var x = 0; var y = 0; var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                c.measure(MeasureSpec.makeMeasureSpec(c.layoutParams.width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(c.layoutParams.height, MeasureSpec.EXACTLY))
                if (x > 0 && x + c.measuredWidth > w) { x = 0; y += rowH + gap; rowH = 0 }
                x += c.measuredWidth + gap; rowH = maxOf(rowH, c.measuredHeight)
            }
            setMeasuredDimension(w, if (childCount == 0) 0 else y + rowH)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l
            // Reihen bilden, jede mittig
            val rows = ArrayList<MutableList<View>>(); var cur = ArrayList<View>(); var x = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (x > 0 && x + c.measuredWidth > w) { rows += cur; cur = ArrayList(); x = 0 }
                cur += c; x += c.measuredWidth + gap
            }
            if (cur.isNotEmpty()) rows += cur
            var y = 0
            for (row in rows) {
                val total = row.sumOf { it.measuredWidth } + gap * (row.size - 1)
                var cx = (w - total) / 2
                var rh = 0
                for (c in row) { c.layout(cx, y, cx + c.measuredWidth, y + c.measuredHeight); cx += c.measuredWidth + gap; rh = maxOf(rh, c.measuredHeight) }
                y += rh + gap
            }
        }
    }
}
