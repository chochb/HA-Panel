package io.github.chochb.hapanel

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Space
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Staubsauger (custom:vacuum-card, denysdovhan/vacuum-card v2.12.0), Nachbau nach src/vacuum-card.ts, config.ts und styles.css.
 * Maße in CSS-px = dp (gemessen im HA-Original 23.11.2026, Liquid Glass, X2-Profil):
 * Kopf 48 hoch: Tipps mit Innenabstand 10 und Abstand 10 (Symbol 18, Abstand 4, Text 14 mit Zeilenhöhe 1,
 * Lüfterstufe mit Pfeil 18), Mehr-Knopf 48 mit Symbol 24. Bild (Standard: vacuum.svg) max. 200 hoch / 90 % breit,
 * Abstand 10 oben/unten, Helligkeit 90 %, angedockt 50 % Deckkraft, Bewegung beim Reinigen (5 s) und Zurückfahren (2 s).
 * Name 16 fett (Zeile 25,6), Status 14 (22,4) in Sekundärfarbe, Block mit Abstand 10.
 * Statistik: Linie oben, Blöcke mit Linie rechts, Innenabstand 10 0, Wert 20. Werkzeugleiste: Linie oben,
 * Innenabstand 5, Knöpfe 44 mit Symbol 24 bzw. Textknöpfe (15 10, rechts 10, Symbol 24 + 5).
 * Lüfterstufen-Menü als HA-Auswahldialog (statt ha-dropdown). Texte aus den Übersetzungen der Karte (assets/vacuum-card-i18n.json).
 */
object VacuumCard : CardType {
    override val types = setOf("custom:vacuum-card")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "custom:vacuum-card" to """
            {
              "keys": [
                "entity",
                "battery_entity",
                "map",
                "map_refresh",
                "image",
                "show_name",
                "show_status",
                "show_toolbar",
                "compact_view",
                "stats",
                "actions",
                "shortcuts"
              ]
            }
        """.trimIndent(),
    )

    override fun create(card: JSONObject, p: Panel): View? {
        val eid = card.optString("entity").takeIf { it.isNotEmpty() && !card.isNull("entity") } ?: return null
        return V(p, card, eid)
    }

    // --- Übersetzungen wie localize.ts: Sprache, sonst Englisch, sonst nichts ---
    private var i18n: JSONObject? = null

    private fun tr(ctx: Context, key: String): String? {
        val all = i18n ?: (try {
            JSONObject(ctx.assets.open("vacuum-card-i18n.json").bufferedReader().use { it.readText() })
        } catch (e: Exception) { JSONObject() }).also { i18n = it }
        val parts = key.lowercase().split('.')
        val sec = parts[0]; val k = parts.getOrElse(1) { "" }
        fun get(l: String) = all.optJSONObject(l)?.optJSONObject(sec)?.let { o -> if (o.has(k) && !o.isNull(k)) o.optString(k) else null }
        val full = I18n.lang.replace('-', '_').lowercase()
        return get(full) ?: get(full.substringBefore('_')) ?: get("en")
    }

    // --- Standardbild vacuum.svg (Pfade, Rechteck; Wurzel fill="none") ---
    private class Shape(val path: Path, val fill: Int?, val stroke: Int?, val strokeW: Float)
    private var svg: List<Shape>? = null

    private fun hex(v: String?): Int? {
        if (v == null || v == "none") return null
        val s = if (v.length == 4 && v[0] == '#') "#" + v.substring(1).map { "$it$it" }.joinToString("") else v
        return try { Color.parseColor(s) } catch (e: Exception) { null }
    }

    private fun shapes(ctx: Context): List<Shape> = svg ?: run {
        val src = try { ctx.assets.open("vacuum-card.svg").bufferedReader().use { it.readText() } } catch (e: Exception) { "" }
        val out = ArrayList<Shape>()
        for (m in Regex("<(path|rect)\\b([^>]*)>").findAll(src)) {
            val a = m.groupValues[2]
            fun attr(n: String) = Regex("(?:^|\\s)$n=\"([^\"]*)\"").find(a)?.groupValues?.get(1)
            fun f(n: String) = attr(n)?.toFloatOrNull() ?: 0f
            val path = if (m.groupValues[1] == "path") SvgPath.parse(attr("d") ?: "") else Path().apply {
                val x = f("x"); val y = f("y"); val rx = f("rx")
                addRoundRect(RectF(x, y, x + f("width"), y + f("height")), rx, rx, Path.Direction.CW)
            }
            if (attr("fill-rule") == "evenodd") path.fillType = Path.FillType.EVEN_ODD
            out += Shape(path, hex(attr("fill")), hex(attr("stroke")), attr("stroke-width")?.toFloatOrNull() ?: 1f)
        }
        out
    }.also { svg = it }

    /** Standardbild: quadratisch, höchstens 200 hoch und 90 % der verfügbaren Breite; filter: brightness(0.9). */
    @SuppressLint("ViewConstructor")
    private class SvgView(ctx: Context, private val list: List<Shape>) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(0.9f, 0.9f, 0.9f, 1f) })
        }

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val avail = MeasureSpec.getSize(wSpec)
            val side = minOf(context.dpf(200f), avail * 0.9f).toInt()
            setMeasuredDimension(side, side)
        }

        override fun onDraw(c: Canvas) {
            val s = minOf(width, height) / 490f
            c.save(); c.translate((width - 490f * s) / 2f, (height - 490f * s) / 2f); c.scale(s, s)
            for (sh in list) {
                sh.fill?.let { paint.style = Paint.Style.FILL; paint.color = it; c.drawPath(sh.path, paint) }
                sh.stroke?.let { paint.style = Paint.Style.STROKE; paint.strokeWidth = sh.strokeW; paint.color = it; c.drawPath(sh.path, paint) }
            }
            c.restore()
        }
    }

    /** Eigenes Bild / Karte: Seitenverhältnis wie das Bild, höchstens [maxW] der Breite und [maxHdp] hoch (0 = frei). */
    @SuppressLint("ViewConstructor")
    private class Img(ctx: Context, private val maxW: Float, private val maxHdp: Float) : ImageView(ctx) {
        init { adjustViewBounds = true; scaleType = ScaleType.FIT_CENTER }
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val avail = MeasureSpec.getSize(wSpec)
            maxWidth = (avail * maxW).toInt()
            maxHeight = if (maxHdp > 0) context.dpf(maxHdp).toInt() else Int.MAX_VALUE
            super.onMeasure(MeasureSpec.makeMeasureSpec((avail * maxW).toInt(), MeasureSpec.AT_MOST), hSpec)
        }
    }

    private val CLEANING = setOf("on", "auto", "spot", "edge", "single_room", "cleaning")

    /** Keyframes (Anteil, Drehung °, Verschiebung y) wie @keyframes cleaning / returning, linear. */
    private val KF_CLEAN = listOf(
        Triple(0f, 0f, 0f), Triple(.05f, 0f, -10f), Triple(.10f, 0f, 5f), Triple(.15f, 0f, 0f),
        Triple(.20f, 30f, 0f), Triple(.25f, 30f, -10f), Triple(.30f, 30f, 5f), Triple(.35f, 30f, 0f), Triple(.40f, 0f, 0f),
        Triple(.45f, -30f, 0f), Triple(.50f, -30f, -10f), Triple(.55f, -30f, 5f), Triple(.60f, -30f, 0f),
        Triple(.70f, 0f, 0f), Triple(1f, 0f, 0f),
    )
    private val KF_RETURN = listOf(Triple(0f, 0f, 0f), Triple(.25f, 10f, 0f), Triple(.5f, 0f, 0f), Triple(.75f, -10f, 0f), Triple(1f, 0f, 0f))

    @SuppressLint("ViewConstructor")
    private class V(private val p: Panel, private val cfg: JSONObject, private val eid: String) : LinearLayout(p.act) {
        private val ctx = p.act
        private var anim: ValueAnimator? = null
        private var animKind: String? = null
        private var image: View? = null
        private var mapView: Img? = null
        private var pending = false
        private var lastState: String? = null
        private val mapTick = object : Runnable {
            override fun run() { render(); postDelayed(this, refreshMs()) }
        }

        // Optionen wie config.ts
        private val battery = cfg.optString("battery_entity").takeIf { it.isNotEmpty() && !cfg.isNull("battery_entity") }
        private val map = cfg.optString("map").takeIf { it.isNotEmpty() && !cfg.isNull("map") }
        private val imageOpt = cfg.optString("image").takeIf { it.isNotEmpty() && !cfg.isNull("image") } ?: "default"
        private val showName = cfg.optBoolean("show_name", true)
        private val showStatus = cfg.optBoolean("show_status", true)
        private val showToolbar = cfg.optBoolean("show_toolbar", true)
        private val compact = cfg.optBoolean("compact_view", false)
        private val stats = cfg.optJSONObject("stats") ?: JSONObject()
        private val actions = cfg.optJSONObject("actions") ?: JSONObject()
        private val shortcuts = cfg.optJSONArray("shortcuts") ?: JSONArray()

        private fun refreshMs() = (cfg.optDouble("map_refresh", 5.0).takeIf { !it.isNaN() && it > 0 } ?: 5.0).times(1000).toLong()

        private val dim get() = C.DIM
        private val divider get() = Theme.color(arrayOf("entities-divider-color", "divider-color"), 0x1FFFFFFF)

        init {
            orientation = VERTICAL
            background = cardShape(ctx)
            clipToOutline = true
            // Rahmen von ha-card (--ha-card-border-width) liegt innen, Inhalt beginnt dahinter
            Math.round(ctx.dpf(Theme.cardBorderWidth())).let { setPadding(it, it, it, it) }
            p.bind(eid) { render() }
            battery?.let { b -> p.bind(b) { render() } }
            map?.let { m -> p.bind(m) { render() } }
            render()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            anim?.start()
            if (!compact && map != null) { removeCallbacks(mapTick); postDelayed(mapTick, refreshMs()) }
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            anim?.cancel()
            removeCallbacks(mapTick)
        }

        /** Text mit CSS-Zeilenhöhe (dp). */
        private fun text(s: CharSequence, sp: Float, lineDp: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
            text = s; setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp); setTextColor(color); includeFontPadding = false
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
            // Zeilenhöhe ohne Rundungsverlust: Rest auf oben/unten verteilt
            val fm = paint.fontMetricsInt
            val extra = (Math.round(ctx.dpf(lineDp)) - (fm.descent - fm.ascent)).coerceAtLeast(0)
            setLineSpacing(extra.toFloat(), 1f)
            setPadding(0, extra / 2, 0, extra - extra / 2)
        }

        private fun icon(name: String, sizeDp: Int, color: Int) = IconView(ctx, sizeDp, false).apply { set(name, color, false) }

        /** ha-icon-button: Fläche [sizeDp], Symbol 24, runder Ripple. */
        private fun iconButton(name: String, sizeDp: Int, color: Int, onClick: () -> Unit) = icon(name, 24, color).apply {
            gravity = Gravity.CENTER
            background = RippleDrawable(ColorStateList.valueOf(HaUi.alpha(C.TEXT, 0.12f)), null, null)
            isClickable = true; setOnClickListener { onClick() }
            layoutParams = LayoutParams(ctx.dpi(sizeDp), ctx.dpi(sizeDp))
        }

        private fun more(entity: String = eid) = MoreInfo.show(p, entity)

        private fun attrs(): JSONObject = p.state(eid)?.attrs ?: JSONObject()

        private fun str(o: JSONObject, k: String): String? = if (o.has(k) && !o.isNull(k)) o.optString(k) else null

        /** status ?? state (Attribute) ?? Zustand. */
        private fun status(): String = attrs().let { a -> str(a, "status") ?: str(a, "state") } ?: (p.state(eid)?.state ?: "")

        fun render() {
            removeAllViews()
            val st = p.state(eid)
            if (st == null) {
                // renderUnavailable: grau, Text in Primärfarbe
                anim?.cancel(); anim = null; animKind = null; image = null
                addView(text(tr(ctx, "common.not_available") ?: "", 14f, 22.4f, C.TEXT).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }, LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(10); bottomMargin = ctx.dpi(10) })
                return
            }
            val state = st.state
            if (lastState != null && lastState != state) pending = false
            lastState = state

            val preview = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            preview.addView(header(), LayoutParams(MATCH, WRAP))
            mapOrImage(state)?.let { (v, lp) -> preview.addView(v, lp) }

            val meta = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            if (showName) meta.addView(text(str(attrs(), "friendly_name") ?: "", 16f, 25.6f, C.TEXT, bold = true).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }, LayoutParams(MATCH, WRAP))
            if (showStatus) meta.addView(statusRow(), LayoutParams(MATCH, WRAP))
            preview.addView(meta, LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(10); bottomMargin = ctx.dpi(10) })

            statsRow(state)?.let { preview.addView(it, LayoutParams(MATCH, WRAP)) }
            addView(preview, LayoutParams(MATCH, WRAP))
            if (showToolbar) addView(toolbar(state), LayoutParams(MATCH, WRAP))
        }

        private fun header(): View {
            val h = LinearLayout(ctx).apply { orientation = HORIZONTAL; minimumHeight = ctx.dpi(48) }
            val tips = LinearLayout(ctx).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dpi(10), ctx.dpi(10), ctx.dpi(10), ctx.dpi(10))
            }
            val items = listOfNotNull(source(), batteryTip())
            items.forEachIndexed { i, v -> tips.addView(v, LayoutParams(WRAP, WRAP).apply { if (i > 0) marginStart = ctx.dpi(10) }) }
            h.addView(tips, LayoutParams(0, MATCH, 1f))
            h.addView(iconButton("mdi:dots-vertical", 48, dim) { more() })
            return h
        }

        private fun tip(iconName: String, label: String, labelColor: Int, arrow: Boolean, onClick: () -> Unit) = LinearLayout(ctx).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(icon(iconName, 18, dim), LayoutParams(ctx.dpi(18), ctx.dpi(18)))
            addView(TextView(ctx).apply {
                text = label; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); setTextColor(labelColor); includeFontPadding = false
                maxLines = 1
            }, LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(4) })
            if (arrow) addView(icon("mdi:menu-down", 18, dim), LayoutParams(ctx.dpi(18), ctx.dpi(18)).apply { marginStart = ctx.dpi(4) })
            isClickable = true; setOnClickListener { onClick() }
        }

        /** Lüfterstufe (fan_speed/fan_speed_list), Auswahl ruft vacuum.set_fan_speed. */
        private fun source(): View? {
            val a = attrs()
            val src = str(a, "fan_speed")?.takeIf { it.isNotEmpty() } ?: return null
            val list = a.optJSONArray("fan_speed_list") ?: return null
            val opts = (0 until list.length()).mapNotNull { list.opt(it)?.takeIf { x -> x != JSONObject.NULL }?.toString() }
            if (opts.isEmpty()) return null
            fun label(v: String) = tr(ctx, "source.${v.lowercase()}") ?: v
            return tip("mdi:fan", label(src), dim, true) {
                HaUi.choose(ctx, tr(ctx, "source.fan_speed")?.takeIf { it.isNotEmpty() } ?: "Fan speed",
                    opts.map { label(it) }, emptyList(), opts.indexOf(src)) { i ->
                    p.callEntity("vacuum.set_fan_speed", eid, JSONObject().put("fan_speed", opts[i]))
                }
            }
        }

        /** Akku: battery_entity (Zustand wie HA, Symbol der Entität), sonst Attribut battery_level/battery_icon. */
        private fun batteryTip(): View? {
            if (battery != null) {
                val b = p.state(battery)
                if (b != null) return tip(Ha.icon(battery, b).ifEmpty { "mdi:battery" }, Ha.stateText(battery, b), C.TEXT, false) { more(battery) }
            }
            val a = attrs()
            if (!a.has("battery_level") || a.isNull("battery_level")) return null
            return tip(str(a, "battery_icon") ?: "mdi:battery", jsText(a.opt("battery_level")) + "%", C.TEXT, false) { more() }
        }

        private fun mapOrImage(state: String): Pair<View, LayoutParams>? {
            if (compact) { stopAnim(); image = null; return null }
            if (map != null) {
                stopAnim()
                val pic = p.state(map)?.attrs?.let { str(it, "entity_picture") } ?: return null
                val v = mapView ?: Img(ctx, 0.95f, 0f).also { mapView = it }
                (v.parent as? android.view.ViewGroup)?.removeView(v)
                Images.load("$pic&v=${System.currentTimeMillis()}", v, ctx.resources.displayMetrics.widthPixels)
                v.isClickable = true; v.setOnClickListener { more(map) }
                return v to LayoutParams(WRAP, WRAP)
            }
            val v: View = image?.also { (it.parent as? android.view.ViewGroup)?.removeView(it) } ?: run {
                if (imageOpt == "default") SvgView(ctx, shapes(ctx)) else Img(ctx, 0.9f, 200f).also {
                    Images.load(imageOpt, it, ctx.resources.displayMetrics.widthPixels)
                }
            }
            image = v
            v.isClickable = true; v.setOnClickListener { more() }
            // .vacuum.docked 50 %, .paused 100 %, sonst 1
            v.alpha = if (state == "docked") 0.5f else 1f
            animate(v, state)
            // margin 10 auto; der untere Rand fällt mit dem oberen von .metadata zusammen (Margin-Collapsing)
            return v to LayoutParams(WRAP, WRAP).apply { topMargin = ctx.dpi(10); gravity = Gravity.CENTER_HORIZONTAL }
        }

        private fun stopAnim() { anim?.cancel(); anim = null; animKind = null }

        private fun animate(v: View, state: String) {
            val kind = when (state) { in CLEANING -> "clean"; "returning" -> "return"; else -> null }
            if (kind == animKind && anim != null) return
            stopAnim()
            v.rotation = 0f; v.translationX = 0f; v.translationY = 0f
            if (kind == null) return
            val kf = if (kind == "clean") KF_CLEAN else KF_RETURN
            animKind = kind
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (kind == "clean") 5000L else 2000L
                repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    val t = va.animatedValue as Float
                    val j = kf.indexOfFirst { it.first >= t }.coerceAtLeast(1)
                    val a = kf[j - 1]; val b = kf[j]
                    val f = if (b.first > a.first) (t - a.first) / (b.first - a.first) else 0f
                    val rot = a.second + (b.second - a.second) * f
                    val ty = ctx.dpf(a.third + (b.third - a.third) * f)
                    // rotate(θ) translate(0, ty): Verschiebung im gedrehten System
                    val r = Math.toRadians(rot.toDouble())
                    v.rotation = rot
                    v.translationX = (-ty * Math.sin(r)).toFloat()
                    v.translationY = (ty * Math.cos(r)).toFloat()
                }
                if (isAttachedToWindow) start()
            }
        }

        private fun statusRow(): View {
            val s = status()
            val label = tr(ctx, "status.${s.lowercase()}")?.takeIf { it.isNotEmpty() } ?: s
            return LinearLayout(ctx).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER
                if (pending) addView(ProgressBar(ctx).apply {
                    isIndeterminate = true; indeterminateTintList = ColorStateList.valueOf(dim)
                }, LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { marginEnd = ctx.dpi(10) })
                addView(text(label, 14f, 22.4f, dim).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            }
        }

        /** Wert nach lodash get (Punktpfad). */
        private fun attrPath(o: JSONObject?, path: String): Any? {
            var cur: Any? = o
            for (k in path.split('.')) cur = when (cur) {
                is JSONObject -> if (cur.has(k)) cur.opt(k) else null
                is JSONArray -> k.toIntOrNull()?.let { cur.opt(it) }
                else -> null
            }
            return cur
        }

        private fun statsRow(state: String): View? {
            val list = stats.optJSONArray(state) ?: stats.optJSONArray("default") ?: return null
            val row = LinearLayout(ctx).apply {
                orientation = HORIZONTAL
                background = BorderDrawable(divider, ctx.dpf(1f), top = true)
            }
            var n = 0
            for (i in 0 until list.length()) {
                val s = list.optJSONObject(i) ?: continue
                val ent = str(s, "entity_id"); val attr = str(s, "attribute")
                if (ent == null && attr == null) continue
                val raw: Any? = when {
                    ent != null && attr != null -> attrPath(p.state(ent)?.attrs, attr)
                    attr != null -> attrPath(attrs(), attr)
                    else -> p.state(ent!!)?.state
                }
                val value = jsText(raw)
                val block = LinearLayout(ctx).apply {
                    orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, ctx.dpi(10), 0, ctx.dpi(10))
                    isClickable = true; setOnClickListener { more(ent ?: eid) }
                }
                val line = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
                val v = text(value, 20f, 32f, C.TEXT)  // line-height 1.6
                line.addView(v)
                str(s, "unit")?.takeIf { it.isNotEmpty() }?.let { u -> line.addView(text(" $u", 14f, 22.4f, dim)) }
                block.addView(line)
                str(s, "subtitle")?.let { block.addView(text(it, 14f, 22.4f, dim).apply { gravity = Gravity.CENTER_HORIZONTAL }) }
                str(s, "value_template")?.takeIf { it.isNotEmpty() }?.let { tpl ->
                    Templates.render(p, tpl, JSONObject().put("value", raw ?: JSONObject.NULL)) { r -> v.text = r }
                }
                // flex-grow: 1 mit Breite nach Inhalt (flex-basis auto)
                row.addView(block, LayoutParams(WRAP, WRAP, 1f))
                n++
            }
            if (n == 0) return null
            // Linie rechts an jedem Block außer dem letzten
            for (i in 0 until row.childCount - 1) row.getChildAt(i).background = BorderDrawable(divider, ctx.dpf(1f), right = true)
            return row
        }

        /** Dienst aus actions.<name> (service, service_data, target) oder vacuum.<Standard>. */
        private fun action(name: String, request: Boolean = true, defaultService: String = name): () -> Unit = {
            val o = actions.optJSONObject(name)
            if (o == null) {
                p.callEntity("vacuum.$defaultService", eid)
                if (request) { pending = true; render() }
            } else callService(o)
        }

        private fun callService(o: JSONObject) {
            val svc = str(o, "service") ?: return
            p.call(svc, o.optJSONObject("target"), o.optJSONObject("service_data") ?: JSONObject())
        }

        /** paper-button: Symbol 24 + 5, Text; Innenabstand 15 10, rechts 10. */
        private fun textButton(iconName: String, label: String, onClick: () -> Unit) = LinearLayout(ctx).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dpi(10), ctx.dpi(15), ctx.dpi(10), ctx.dpi(15))
            addView(icon(iconName, 24, dim), LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { marginEnd = ctx.dpi(5) })
            addView(text(label, 14f, 22.4f, dim))
            background = RippleDrawable(ColorStateList.valueOf(HaUi.alpha(C.TEXT, 0.12f)), null, ColorDrawable(Color.WHITE))
            isClickable = true; setOnClickListener { onClick() }
        }

        private fun toolbar(state: String): View {
            val bar = LinearLayout(ctx).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dpi(5), ctx.dpi(6), ctx.dpi(5), ctx.dpi(5))
                minimumHeight = ctx.dpi(30)
                background = BorderDrawable(divider, ctx.dpf(1f), top = true)
            }
            fun l(key: String) = tr(ctx, key) ?: ""
            /** justify-content: space-evenly für Textknöpfe (gleicher Abstand davor, dazwischen, danach). */
            fun evenly(views: List<View>) {
                bar.addView(Space(ctx), LayoutParams(0, 1, 1f))
                for (v in views) {
                    bar.addView(v, LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(10) })
                    bar.addView(Space(ctx), LayoutParams(0, 1, 1f))
                }
            }
            when (state) {
                in CLEANING -> evenly(listOf(
                    textButton("hass:pause", l("common.pause"), action("pause")),
                    textButton("hass:stop", l("common.stop"), action("stop")),
                    textButton("hass:home-map-marker", l("common.return_to_base"), action("return_to_base")),
                ))
                "paused" -> evenly(listOf(
                    textButton("hass:play", l("common.continue"), action("resume", defaultService = "start")),
                    textButton("hass:home-map-marker", l("common.return_to_base"), action("return_to_base")),
                ))
                "returning" -> evenly(listOf(
                    textButton("hass:play", l("common.continue"), action("resume", defaultService = "start")),
                    textButton("hass:pause", l("common.pause"), action("pause")),
                ))
                else -> {
                    bar.addView(iconButton("hass:play", 44, dim, action("start")))
                    bar.addView(iconButton("mdi:map-marker", 44, dim, action("locate", request = false)))
                    if (state == "idle") bar.addView(iconButton("hass:home-map-marker", 44, dim, action("return_to_base")))
                    bar.addView(Space(ctx), LayoutParams(0, 1, 1f))
                    for (i in 0 until shortcuts.length()) {
                        val s = shortcuts.optJSONObject(i) ?: continue
                        bar.addView(iconButton(str(s, "icon") ?: "", 44, dim) { if (str(s, "service") != null) callService(s) })
                    }
                }
            }
            return bar
        }
    }

    /** Einzelne 1-px-Linie oben oder rechts (border-top/-right: 1px solid). */
    private class BorderDrawable(private val color: Int, private val w: Float, private val top: Boolean = false, private val right: Boolean = false) :
        android.graphics.drawable.Drawable() {
        private val paint = Paint().apply { this.color = this@BorderDrawable.color }
        override fun draw(c: Canvas) {
            val b = bounds
            if (top) c.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.top + w, paint)
            if (right) c.drawRect(b.right - w, b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), paint)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }
}
