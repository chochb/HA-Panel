package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * picture-elements wie hui-picture-elements-card: Hintergrundbild (image/image_entity/camera_image) in voller Breite,
 * Elemente absolut nach style (left/top in %, Standard transform translate(-50%,-50%)).
 * Elemente: state-icon, state-label, state-badge, icon, service-button/action-button, image, conditional.
 */
object PictureElementsCardType : CardType {
    override val types = setOf("picture-elements")
    override val specs = mapOf("picture-elements" to """
        {"keys": ["image", "image_entity", "camera_image", "camera_view", "elements", "title", "aspect_ratio", "theme", "state_filter", "dark_mode_image", "dark_mode_filter", "entity", "state_image"],
         "partial": {"elements": {"en": "Supported: state-icon, state-label, state-badge, icon, service-button, image (also SVG: shapes, gradients, style classes, simple text; no SVG animations, filters or embedded images), conditional; style: left, top, right, bottom, transform translate, width, height, color, font-size, font-weight, text-align, line-height, padding, background, border, border-radius, opacity, filter, --mdc-icon-size (px, %, em, vw, vh, calc, min, max, clamp); no card_mod, no CSS animations",
                                  "de": "Unterstützt: state-icon, state-label, state-badge, icon, service-button, image (auch SVG: Formen, Verläufe, style-Klassen, einfacher Text; keine SVG-Animationen, Filter oder eingebetteten Bilder), conditional; style: left, top, right, bottom, transform translate, width, height, color, font-size, font-weight, text-align, line-height, padding, background, border, border-radius, opacity, filter, --mdc-icon-size (px, %, em, vw, vh, calc, min, max, clamp); kein card_mod, keine CSS-Animationen"}}}
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    /** Behälter, der Kinder nach Prozent-Position (Mittelpunkt bzw. transform) legt; Höhe aus dem Bild. */
    private class Stage(ctx: android.content.Context, val ratio: () -> Float) : FrameLayout(ctx) {
        /** Position je Element. Ab 3.3.9b1 nicht mehr in View.tag: Images.load merkt sich dort den Bild-Schlüssel,
         *  ein überschriebenes Tag ließ den Download ins Leere laufen (image-Elemente nur aus dem Cache, Int#61). */
        val positions = java.util.WeakHashMap<View, Pos>()
        private val density = ctx.resources.displayMetrics.density
        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w)
            val hh = if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else (width * ratio()).roundToInt()
            super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(hh, MeasureSpec.EXACTLY))
            // ab 3.4.4b3 (Int#70): width/height aus style (%, px, vw, calc …) wie CSS bezogen auf die Bühne
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                val pos = positions[c] ?: continue
                if (pos.w == null && pos.h == null) continue
                val lp = c.layoutParams
                val cw = pos.w?.let { px(it, width) }
                val chh = pos.h?.let { px(it, hh) }
                val ws = cw?.let { MeasureSpec.makeMeasureSpec(it.roundToInt().coerceAtLeast(0), MeasureSpec.EXACTLY) }
                    ?: if (lp.width >= 0) MeasureSpec.makeMeasureSpec(lp.width, MeasureSpec.EXACTLY) else MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST)
                val hs = chh?.let { MeasureSpec.makeMeasureSpec(it.roundToInt().coerceAtLeast(0), MeasureSpec.EXACTLY) }
                    ?: if (lp.height >= 0 && cw == null) MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY) else MeasureSpec.makeMeasureSpec(hh.coerceAtLeast(1), MeasureSpec.AT_MOST)
                c.measure(ws, hs)
            }
        }
        /** CSS-Länge in Pixeln; % bezogen auf [refPx]. */
        fun px(v: String, refPx: Int): Float? = Theme.len(v, refPx / density)?.times(density)
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l; val h = b - t
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                val pos = positions[c]
                if (pos == null) { c.layout(0, 0, w, h); continue }
                val cw = c.measuredWidth; val ch = c.measuredHeight
                // left/top wie CSS (Standard 50 %); ohne left, aber mit right: rechte Kante bei w - right (ab 3.4.4b3)
                val x0 = pos.left?.let { px(it, w) } ?: pos.right?.let { px(it, w)?.let { r0 -> w - r0 - cw } } ?: (w * 0.5f)
                val y0 = pos.top?.let { px(it, h) } ?: pos.bottom?.let { px(it, h)?.let { b0 -> h - b0 - ch } } ?: (h * 0.5f)
                val x = (x0 - pos.tx * cw).roundToInt(); val y = (y0 - pos.ty * ch).roundToInt()
                c.layout(x, y, x + cw, y + ch)
            }
        }
    }

    /** Lage eines Elements: CSS-Ausdrücke (left/top/right/bottom, width/height) werden erst beim Legen gegen die Bühne ausgewertet. */
    private class Pos(val left: String?, val top: String?, val right: String?, val bottom: String?, val tx: Float, val ty: Float,
                      val w: String?, val h: String?)

    private fun str(style: JSONObject?, k: String): String? = style?.opt(k)?.takeIf { it is String || it is Number }?.toString()?.trim()?.ifEmpty { null }

    private fun pos(style: JSONObject?): Pos {
        val tr = str(style, "transform").orEmpty()
        // translate(-50%,-50%) Standard; translate(0,0) / none → linke obere Ecke
        val m = Regex("translate\\(\\s*(-?[\\d.]+)%?\\s*,\\s*(-?[\\d.]+)%?\\s*\\)").find(tr)
        val tx = if (tr == "none") 0f else m?.groupValues?.get(1)?.toFloatOrNull()?.let { -it / 100f } ?: 0.5f
        val ty = if (tr == "none") 0f else m?.groupValues?.get(2)?.toFloatOrNull()?.let { -it / 100f } ?: 0.5f
        fun auto(k: String) = str(style, k)?.takeIf { it != "auto" }
        return Pos(auto("left"), auto("top"), auto("right"), auto("bottom"), tx, ty, auto("width"), auto("height"))
    }

    /** CSS-Länge in dp (Bezug für % = [refDp]). */
    private fun dp(v: String?, refDp: Float = 0f, em: Float = 16f): Float? = v?.let { Theme.len(it, refDp, em) }

    /**
     * ab 3.4.4b3 (Int#70): statische Stilangaben je Element wie im Browser – Schrift (color, font-size, font-weight,
     * text-align, line-height), Fläche (background/-color inkl. linear-gradient, border/-width/-color/-style, border-radius,
     * opacity, filter bei Bildern), padding; bei Symbolen wächst die Box mit der Symbolgröße (--mdc-icon-size,
     * sonst font-size; Box = Symbol + 16 px, mind. 40 px wie das 40-px-state-badge in HA).
     */
    internal fun applyStyle(v: View, style: JSONObject?) {
        style ?: return
        val ctx = v.context
        val tv = v as? TextView
        str(style, "color")?.let { c -> (StateColor.named(c) ?: Theme.parse(c))?.let { tv?.setTextColor(it) } }
        val fontDp = dp(str(style, "font-size"))
        if (v is IconView) {
            val icon = dp(str(style, "--mdc-icon-size")) ?: fontDp
            if (icon != null && icon > 0f) {
                v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, icon)
                val box = ctx.dpi(maxOf(40f, icon + 16f).roundToInt())
                v.layoutParams = (v.layoutParams ?: FrameLayout.LayoutParams(box, box)).apply { width = box; height = box }
            }
        } else if (tv != null) {
            fontDp?.let { tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, it) }
            str(style, "font-weight")?.let { tv.typeface = Theme.typeface(Theme.fw(it, 400)) }
            str(style, "text-align")?.let { a ->
                val g = when (a) { "center" -> Gravity.CENTER_HORIZONTAL; "right", "end" -> Gravity.END; "left", "start" -> Gravity.START; else -> null }
                if (g != null) tv.gravity = g or (tv.gravity and Gravity.VERTICAL_GRAVITY_MASK)
            }
            str(style, "line-height")?.let { lh ->
                val f = tv.textSize / ctx.resources.displayMetrics.density
                Theme.lineHeight(lh, f)?.let { l ->
                    val px = ctx.dpf(l)
                    if (android.os.Build.VERSION.SDK_INT >= 28) tv.lineHeight = px.roundToInt().coerceAtLeast(1)
                    else tv.setLineSpacing(px - tv.paint.getFontMetricsInt(null), 1f)
                }
            }
        }
        str(style, "padding")?.let { pd ->
            val p = Theme.splitTop(pd, ' ').filter { it.isNotBlank() }.map { ctx.dpf(dp(it) ?: 0f).roundToInt() }
            when (p.size) {
                1 -> v.setPadding(p[0], p[0], p[0], p[0])
                2 -> v.setPadding(p[1], p[0], p[1], p[0])
                3 -> v.setPadding(p[1], p[0], p[1], p[2])
                4 -> v.setPadding(p[3], p[0], p[1], p[2])
            }
        }
        str(style, "opacity")?.let { o -> (if (o.endsWith("%")) o.dropLast(1).toFloatOrNull()?.div(100f) else o.toFloatOrNull())?.let { v.alpha = it.coerceIn(0f, 1f) } }
        if (v is ImageView) str(style, "filter")?.let { f -> cssFilter(f)?.let { v.colorFilter = it } }
        box(v, style)
    }

    /** Fläche: Hintergrund, Rahmen, Ecken (Radius in %, auch 50 % = Kreis); Inhalt wird an den Ecken abgeschnitten. */
    private fun box(v: View, style: JSONObject) {
        val bgCss = str(style, "background-color") ?: str(style, "background")
        val border = str(style, "border")
        val radius = str(style, "border-radius")
        val bw = str(style, "border-width"); val bc = str(style, "border-color"); val bs = str(style, "border-style")
        if (bgCss == null && border == null && radius == null && bw == null && bc == null) return
        val ctx = v.context
        val gd = GradientDrawable()
        bgCss?.let { b ->
            val sp = Backdrop.parse(b)
            val g = sp.grad
            if (g != null) {
                val a = ((g.angle % 360f) + 360f) % 360f
                gd.orientation = when (((a + 22.5f) / 45f).toInt() % 8) {
                    0 -> GradientDrawable.Orientation.BOTTOM_TOP; 1 -> GradientDrawable.Orientation.BL_TR
                    2 -> GradientDrawable.Orientation.LEFT_RIGHT; 3 -> GradientDrawable.Orientation.TL_BR
                    4 -> GradientDrawable.Orientation.TOP_BOTTOM; 5 -> GradientDrawable.Orientation.TR_BL
                    6 -> GradientDrawable.Orientation.RIGHT_LEFT; else -> GradientDrawable.Orientation.BR_TL
                }
                if (android.os.Build.VERSION.SDK_INT >= 29 && g.pos != null) gd.setColors(g.colors, g.pos) else gd.colors = g.colors
            } else (sp.color ?: StateColor.named(b))?.let { gd.setColor(it) }
        }
        // border: Kurzform „2px solid #fff“ (Reihenfolge egal), Einzelangaben überschreiben
        var width: Float? = null; var color: Int? = null; var none = false
        border?.let { Theme.splitTop(it, ' ').filter { t -> t.isNotBlank() }.forEach { t ->
            when {
                t == "none" || t == "hidden" -> none = true
                t in BORDER_STYLES -> {}
                dp(t) != null && !t.startsWith("#") -> width = dp(t)
                else -> (StateColor.named(t) ?: Theme.parse(t))?.let { c -> color = c }
            } } }
        bw?.let { dp(it) }?.let { width = it }
        bc?.let { StateColor.named(it) ?: Theme.parse(it) }?.let { color = it }
        if (bs == "none" || bs == "hidden") none = true
        if (!none && (width ?: 0f) > 0f) gd.setStroke(ctx.dpf(width!!).roundToInt().coerceAtLeast(1), color ?: C.TEXT,
            if (bs == "dashed" || border?.contains("dashed") == true) ctx.dpf(6f) else 0f, if (bs == "dashed" || border?.contains("dashed") == true) ctx.dpf(4f) else 0f)
        val r = radius?.let { Theme.splitTop(it, ' ').firstOrNull { t -> t.isNotBlank() } }
        if (r != null && r.endsWith("%")) {
            val f = r.removeSuffix("%").toFloatOrNull()?.div(100f) ?: 0f
            v.addOnLayoutChangeListener { vv, l, t, rr, b, _, _, _, _ -> gd.cornerRadius = minOf(rr - l, b - t) * minOf(f, 0.5f); vv.invalidateOutline() }
        } else r?.let { dp(it) }?.let { gd.cornerRadius = ctx.dpf(it) }
        v.background = gd
        if (r != null) { v.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND; v.clipToOutline = true }
    }

    private val BORDER_STYLES = setOf("solid", "dashed", "dotted", "double", "groove", "ridge", "inset", "outset")

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        var ratio = PicUtil.ratio(card, 0.5625f)
        val explicitRatio = card.has("aspect_ratio")
        lateinit var stage: Stage
        stage = Stage(ctx) { ratio }
        val iv = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_XY }
        stage.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
        val size = ctx.resources.displayMetrics.widthPixels
        fun loaded(ok: Boolean) {
            if (!ok || explicitRatio) return
            val d = iv.drawable ?: return
            if (d.intrinsicWidth > 0) { ratio = d.intrinsicHeight.toFloat() / d.intrinsicWidth; stage.requestLayout() }
        }
        // dark_mode_image im Dunkelmodus statt image; dark_mode_filter (brightness/invert/grayscale) als Farbmatrix
        val dark = Theme.dark
        val img = (if (dark) card.optString("dark_mode_image").ifEmpty { null } else null) ?: card.optString("image").ifEmpty { null }
        if (dark) card.optString("dark_mode_filter").ifEmpty { null }?.let { f -> cssFilter(f)?.let { iv.colorFilter = it } }
        val imgEnt = card.optString("image_entity").ifEmpty { null } ?: card.optString("camera_image").ifEmpty { null }
        // state_image: Bild je Zustand von entity (hui-image), sonst image
        val stEnt = card.optString("entity").ifEmpty { null }
        val stImg = card.optJSONObject("state_image")
        when {
            imgEnt != null -> p.bind(imgEnt) { Images.load(p.state(imgEnt)?.attrs?.optString("entity_picture")?.ifEmpty { null } ?: img, iv, size) { loaded(it) } }
            stEnt != null && stImg != null -> { var last: String? = null
                p.bind(stEnt) { val u = stImg.optString(p.state(stEnt)?.state ?: "").ifEmpty { null } ?: img
                    if (u != last) { last = u; if (u != null) Images.load(u, iv, size, animate = true) { loaded(it) } } } }
            img != null -> Images.load(img, iv, size, animate = true) { loaded(it) }  // ab 3.2b6 (Int#40): GIF/WebP animiert
        }
        if (stEnt != null && card.has("tap_action")) attachActions(stage, p, card, stEnt, "more-info", defHold = "more-info")
        addElements(card.optJSONArray("elements") ?: JSONArray(), stage, p)
        // Rahmen mit Radius/Hintergrund wie ha-card; Höhe aus der Bühne
        val root = FrameLayout(ctx).apply {
            background = cardShape(ctx); clipToOutline = true
            val radius = ctx.dpf(Theme.cardRadius())
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, radius) } }
        }
        val title = card.optString("title").ifEmpty { null }
        if (title != null) {
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            col.addView(cardHeader(ctx, title)); col.addView(stage, LinearLayout.LayoutParams(MATCH, WRAP))
            root.addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
        } else root.addView(stage, FrameLayout.LayoutParams(MATCH, WRAP))
        return root
    }

    private fun addElements(els: JSONArray, stage: Stage, p: Panel) {
        val ctx = p.act
        for (i in 0 until els.length()) {
            val e = els.optJSONObject(i) ?: continue
            val style = e.optJSONObject("style")
            val id = e.optString("entity").ifEmpty { null }
            val v: View? = when (e.optString("type")) {
                "state-icon" -> IconView(ctx, 24, false).apply {
                    val ic = e.optString("icon").ifEmpty { null }
                    if (id != null) p.bind(id) { val st = p.state(id); set(ic ?: Icons.forEntity(id, st), StdUtil.iconColor(id, st, e.optBoolean("state_color", true)), false) }
                    attachActions(this, p, e, id, if (id != null && Ha.domain(id) in Ha.TOGGLEABLE) "more-info" else "more-info")
                    layoutParams = FrameLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40))
                }
                "icon" -> IconView(ctx, 24, false).apply {
                    set(e.optString("icon").ifEmpty { "mdi:help" }, C.TEXT, false)
                    attachActions(this, p, e, id, "none", defHold = "none")
                    layoutParams = FrameLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40))
                }
                "state-label" -> TextView(ctx).apply {
                    setTextColor(C.TEXT); textSize = 14f; setPadding(ctx.dpi(8), ctx.dpi(8), ctx.dpi(8), ctx.dpi(8))
                    if (id != null) p.bind(id) {
                        val st = p.state(id)
                        val attr = e.optString("attribute").ifEmpty { null }
                        // ab 2.49b3: Zeitstempel-Sensoren wie hui-state-label-element über hui-timestamp-display (format, Standard relativ)
                        val value = if (attr != null) st?.attrs?.opt(attr)?.toString() ?: ""
                            else StdUtil.timestamp(st, e.optString("format").ifEmpty { null }, id) ?: Ha.stateText(id, st)
                        text = e.optString("prefix") + value + e.optString("suffix")
                    }
                    attachActions(this, p, e, id, "more-info")
                    layoutParams = FrameLayout.LayoutParams(WRAP, WRAP)
                }
                "state-badge" -> LinearLayout(ctx).apply {
                    // ha-state-label-badge: Kreis (Rand 0,1em in --ha-label-badge-color), Wert bzw. Symbol, Einheit als Pille unten
                    // über dem Rand, Name darunter (bis 3 Zeilen, 9em breit)
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    val ring = Theme.color("ha-label-badge-color", C.PRIMARY)
                    val box = FrameLayout(ctx).apply { clipChildren = false }
                    val circle = TextView(ctx).apply {
                        gravity = Gravity.CENTER; setTextColor(C.TEXT); textSize = 16f; maxLines = 1; includeFontPadding = false
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(ctx.dpi(3), ring); setColor(Theme.color("ha-label-badge-background-color", C.TILE)) }
                    }
                    val pill = TextView(ctx).apply {
                        textSize = 9f; setTextColor(Theme.color("ha-label-badge-label-color", android.graphics.Color.WHITE)); gravity = Gravity.CENTER
                        setPadding(ctx.dpi(6), 0, ctx.dpi(6), 0); includeFontPadding = false
                        background = GradientDrawable().apply { cornerRadius = ctx.dpf(8f); setColor(ring) }
                    }
                    box.addView(circle, FrameLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)))
                    box.addView(pill, FrameLayout.LayoutParams(WRAP, ctx.dpi(16), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = -ctx.dpi(6) })
                    val lab = TextView(ctx).apply { textSize = 12f; setTextColor(C.TEXT); gravity = Gravity.CENTER; maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }
                    addView(box, LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)))
                    addView(lab, LinearLayout.LayoutParams(ctx.dpi(84), WRAP).apply { topMargin = ctx.dpi(8) })
                    if (id != null) p.bind(id) {
                        val st = p.state(id)
                        val (val0, unit) = StdUtil.valueUnit(id, st, JSONObject())
                        if (st?.state?.toDoubleOrNull() != null) { circle.typeface = android.graphics.Typeface.DEFAULT; circle.text = Ha.fmtNum(st.state).substringBefore(',') }
                        else { circle.typeface = Mdi.typeface; circle.textSize = 24f; circle.text = Mdi.glyph(Icons.forEntity(id, st)) ?: val0 }
                        pill.text = unit; pill.visibility = if (unit.isEmpty()) View.GONE else View.VISIBLE
                        lab.text = Ha.cardName(e, "title", st, id) ?: ""
                    }
                    attachActions(this, p, e, id, "more-info")
                    layoutParams = FrameLayout.LayoutParams(WRAP, WRAP)
                }
                "service-button", "action-button" -> TextView(ctx).apply {
                    text = e.optString("title"); setTextColor(C.PRIMARY); textSize = 14f
                    typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                    setPadding(ctx.dpi(8), ctx.dpi(8), ctx.dpi(8), ctx.dpi(8))
                    setOnClickListener {
                        val svc = e.optString("action").ifEmpty { e.optString("service") }
                        val data = e.optJSONObject("data") ?: e.optJSONObject("service_data") ?: JSONObject()
                        val target = e.optJSONObject("target") ?: (data.opt("entity_id")?.let { JSONObject().put("entity_id", it) })
                        p.call(svc, target, data)
                    }
                    layoutParams = FrameLayout.LayoutParams(WRAP, WRAP)
                }
                "image" -> ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = true
                    // ab 3.4.4b3: Breite aus style in Stage.onMeasure (% der Bühne wie CSS); SVG wird in Bildschirmbreite gerastert
                    PicUtil.load(e, e.optString("camera_image").ifEmpty { null } ?: id, p, this)
                    attachActions(this, p, e, id, if (id != null) "more-info" else "none", defHold = "none")
                    layoutParams = FrameLayout.LayoutParams(WRAP, WRAP)
                }
                "conditional" -> {
                    // Unterelemente nur bei erfüllten Bedingungen (ältere Form: entity/state/state_not)
                    val sub = e.optJSONArray("elements") ?: JSONArray()
                    val conds = e.optJSONArray("conditions") ?: JSONArray()
                    val start = stage.childCount
                    addElements(sub, stage, p)
                    val added = (start until stage.childCount).map { stage.getChildAt(it) }
                    val normConds = JSONArray().apply { for (k in 0 until conds.length()) conds.optJSONObject(k)?.let { c ->
                        put(JSONObject(c.toString()).apply { if (!has("condition")) put("condition", if (has("state_not") || has("state")) "state" else "state") }) } }
                    fun apply() { val ok = Visibility.eval(normConds, p, null); added.forEach { it.visibility = if (ok) View.VISIBLE else View.GONE } }
                    for (k in 0 until conds.length()) conds.optJSONObject(k)?.optString("entity")?.ifEmpty { null }?.let { ce -> p.bind(ce) { apply() } }
                    apply()
                    null
                }
                else -> null
            }
            if (v != null) {
                applyStyle(v, style)
                stage.positions[v] = pos(style)
                stage.addView(v)
                p.visibility(v, e.optJSONArray("visibility"), id)
            }
        }
    }
}

/** CSS-Filter (brightness, invert, grayscale, opacity, contrast, saturate, sepia, hue-rotate; Matrizen nach W3C Filter Effects) als Farbmatrix; sonst null. */
internal fun cssFilter(f: String): android.graphics.ColorMatrixColorFilter? {
    val m = android.graphics.ColorMatrix()
    var any = false
    Regex("(brightness|invert|grayscale|opacity|contrast|saturate|sepia|hue-rotate)\\((-?[0-9.]+)(%|deg|turn|rad)?\\)").findAll(f).forEach { r ->
        val v = r.groupValues[2].toFloatOrNull() ?: return@forEach
        val x = if (r.groupValues[3] == "%") v / 100f else v  // hue-rotate nutzt v mit Einheit
        val n = android.graphics.ColorMatrix()
        when (r.groupValues[1]) {
            "brightness" -> n.setScale(x, x, x, 1f)
            "invert" -> n.set(floatArrayOf(1 - 2 * x, 0f, 0f, 0f, 255 * x, 0f, 1 - 2 * x, 0f, 0f, 255 * x, 0f, 0f, 1 - 2 * x, 0f, 255 * x, 0f, 0f, 0f, 1f, 0f))
            "grayscale" -> n.setSaturation(1 - x)
            "opacity" -> n.setScale(1f, 1f, 1f, x)
            "contrast" -> { val o = 255 * (0.5f - 0.5f * x); n.set(floatArrayOf(x, 0f, 0f, 0f, o, 0f, x, 0f, 0f, o, 0f, 0f, x, 0f, o, 0f, 0f, 0f, 1f, 0f)) }
            "saturate" -> n.setSaturation(x)
            "sepia" -> { val k = 1 - x.coerceIn(0f, 1f); n.set(floatArrayOf(
                0.393f + 0.607f * k, 0.769f - 0.769f * k, 0.189f - 0.189f * k, 0f, 0f,
                0.349f - 0.349f * k, 0.686f + 0.314f * k, 0.168f - 0.168f * k, 0f, 0f,
                0.272f - 0.272f * k, 0.534f - 0.534f * k, 0.131f + 0.869f * k, 0f, 0f, 0f, 0f, 0f, 1f, 0f)) }
            "hue-rotate" -> {
                val deg = when (r.groupValues[3]) { "turn" -> v * 360f; "rad" -> Math.toDegrees(v.toDouble()).toFloat(); else -> v }
                val a = Math.toRadians(deg.toDouble()); val c = Math.cos(a).toFloat(); val sn = Math.sin(a).toFloat()
                n.set(floatArrayOf(
                    0.213f + c * 0.787f - sn * 0.213f, 0.715f - c * 0.715f - sn * 0.715f, 0.072f - c * 0.072f + sn * 0.928f, 0f, 0f,
                    0.213f - c * 0.213f + sn * 0.143f, 0.715f + c * 0.285f + sn * 0.140f, 0.072f - c * 0.072f - sn * 0.283f, 0f, 0f,
                    0.213f - c * 0.213f - sn * 0.787f, 0.715f - c * 0.715f + sn * 0.715f, 0.072f + c * 0.928f + sn * 0.072f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f))
            }
        }
        m.postConcat(n); any = true
    }
    return if (any) android.graphics.ColorMatrixColorFilter(m) else null
}
