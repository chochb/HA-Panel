package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** light wie hui-light-card: Rundregler 270° (Helligkeit), Lampenknopf 60 % in der Mitte, Helligkeit und Name darunter. */
object LightCardType : CardType {
    override val types = setOf("light")
    override val specs = mapOf("light" to """
        {"keys": ["entity", "name", "icon", "theme", "tap_action", "hold_action", "double_tap_action"]}
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(6, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { return null }
        val root = object : FrameLayout(ctx) {
            override fun onMeasure(w: Int, h: Int) {
                // #controls quadratisch (Breite), #info 85,8 hoch mit margin-top −56 → Höhe = Breite + 29,8
                val width = MeasureSpec.getSize(w)
                val hh = if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else width + ctx.dpi(30)
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(hh, MeasureSpec.EXACTLY))
            }
        }.apply { background = cardBg(ctx) }
        val dial = LightDial(ctx)
        val bulb = IconView(ctx, 48, false)
        val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(ctx.dpi(16), ctx.dpi(16), ctx.dpi(16), ctx.dpi(16)) }
        val bright = StdUtil.text(ctx, 16.8f, C.TEXT).apply { gravity = Gravity.CENTER }
        val name = StdUtil.text(ctx, 16.8f, C.TEXT).apply { gravity = Gravity.CENTER }
        info.addView(bright, StdUtil.lh(bright, ctx.dpf(26.88f)).apply { width = MATCH })
        info.addView(name, StdUtil.lh(name, ctx.dpf(26.88f)).apply { width = MATCH })
        val more = iconButton(ctx, "mdi:dots-vertical") { MoreInfo.show(p, id) }.apply { background = null; setTextColor(C.DIM) }
        root.addView(dial, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(bulb, FrameLayout.LayoutParams(1, 1))
        root.addView(info, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        root.addView(more, FrameLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48), Gravity.TOP or Gravity.END))
        dial.layoutCb = { cx, cy, size ->
            // .light-button: 60 % des Reglers, mittig
            val bs = (size * 0.6f).roundToInt()
            (bulb.layoutParams as FrameLayout.LayoutParams).apply { width = bs; height = bs; leftMargin = (cx - bs / 2f).roundToInt(); topMargin = (cy - bs / 2f).roundToInt() }
            bulb.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, bs.toFloat())   // ha-state-icon füllt den Knopf
            bulb.requestLayout()
        }
        val cfgIcon = card.optString("icon").ifEmpty { null }
        p.bind(id) {
            val st = p.state(id)
            val on = st?.state == "on"
            val pct = st?.attrs?.optDouble("brightness", Double.NaN)?.takeIf { !it.isNaN() }?.let { (it / 255.0 * 100).roundToInt() }
            val col = if (on) StdUtil.iconColor(id, st, true).takeIf { it != StateColor.ICON } ?: Theme.color("state-light-active-color", StateColor.AMBER) else StateColor.ICON
            bulb.set(cfgIcon ?: Icons.forEntity(id, st), if (st?.state == "unavailable") StateColor.UNAVAILABLE else col, false)
            dial.set(if (on) (pct ?: 100) / 100f else 0f, if (on) col else Theme.color("primary-color", 0xFF03A9F4.toInt()), st?.state != "unavailable")
            bright.text = if (on && pct != null) "$pct %" else "%"
            bright.alpha = if (on && pct != null) 1f else 0f
            name.text = Ha.cardName(card, "name", st, id) ?: id
        }
        attachActions(bulb, p, card, id, "toggle")
        dial.onSet = { f -> p.callEntity("light.turn_on", id, JSONObject().put("brightness_pct", (f * 100).roundToInt().coerceAtLeast(1))) }
        return root
    }
}

/** ha-control-circular-slider (viewBox 320, r 145, Strich 24) für Helligkeit. */
class LightDial(ctx: android.content.Context) : View(ctx) {
    var layoutCb: ((Float, Float, Float) -> Unit)? = null
    var onSet: ((Float) -> Unit)? = null
    private var frac = 0f; private var color = 0; private var enabled2 = true
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()
    private var dragging = false

    fun set(f: Float, col: Int, en: Boolean) { if (!dragging) frac = f; color = col; enabled2 = en; invalidate() }

    private fun geo(): Triple<Float, Float, Float> {
        // #controls: Quadrat in Kartenbreite, padding 16 → Regler (Breite − 32), max 200
        val pad = 16 * resources.displayMetrics.density
        val size = minOf(width - 2 * pad, 200 * resources.displayMetrics.density).coerceAtLeast(0f)
        return Triple(width / 2f, pad + (width - 2 * pad) / 2f, size)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed) { val (cx, cy, s) = geo(); post { layoutCb?.invoke(cx, cy, s) } }
    }

    override fun onDraw(c: Canvas) {
        val (cx, cy, size) = geo()
        val k = size / 320f
        val r = 145f * k
        oval.set(cx - r, cy - r, cx + r, cy + r)
        arc.strokeWidth = 24f * k
        arc.color = Theme.color("slider-track-color", 0xFF606060.toInt())
        c.drawArc(oval, 135f, 270f, false, arc)
        if (!enabled2) return
        if (frac > 0.001f) { arc.color = color; c.drawArc(oval, 135f, 270f * frac, false, arc) }
        // Griff wie target-border/target: Ring in der Farbe, innen weiß
        val a = Math.toRadians(135.0 + 270.0 * frac)
        val hx = cx + r * Math.cos(a).toFloat(); val hy = cy + r * Math.sin(a).toFloat()
        dot.color = color; c.drawCircle(hx, hy, 12f * k, dot)
        dot.color = Color.WHITE; c.drawCircle(hx, hy, 9f * k, dot)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (!enabled2) return false
        val (cx, cy, size) = geo()
        val dx = e.x - cx; val dy = e.y - cy
        val dist = Math.hypot(dx.toDouble(), dy.toDouble())
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                // nur auf dem Ring greifen (innen liegt der Lampenknopf)
                if (dist < size / 2 * 0.62 || dist > size / 2 * 1.1) return false
                dragging = true; parent?.requestDisallowInterceptTouchEvent(true)
            }
            android.view.MotionEvent.ACTION_MOVE, android.view.MotionEvent.ACTION_UP -> if (!dragging) return false
            else -> { dragging = false; return false }
        }
        var ang = Math.toDegrees(Math.atan2(dy.toDouble(), dx.toDouble())) - 135.0
        while (ang < 0) ang += 360.0
        if (ang > 270) ang = if (ang > 315) 0.0 else 270.0
        frac = (ang / 270.0).toFloat(); invalidate()
        if (e.actionMasked == android.view.MotionEvent.ACTION_UP) { dragging = false; onSet?.invoke(frac) }
        return true
    }
}

/** Bild einer Entität (image/camera entity_picture) bzw. image-Option laden. */
object PicUtil {
    fun load(card: JSONObject, entity: String?, p: Panel, iv: ImageView) {
        val size = p.act.resources.displayMetrics.widthPixels
        val img = card.optString("image").ifEmpty { null }
        val imgEntity = card.optString("image_entity").ifEmpty { null }
        when {
            img != null -> Images.load(img, iv, size)
            imgEntity != null -> p.bind(imgEntity) { Images.load(p.state(imgEntity)?.attrs?.optString("entity_picture")?.ifEmpty { null }, iv, size) }
            entity != null -> p.bind(entity) { Images.load(p.state(entity)?.attrs?.optString("entity_picture")?.ifEmpty { null }, iv, size) }
        }
    }

    /** Karte mit Seitenverhältnis (hui-image: 16:9, picture-entity 4:3), Bild „cover“. */
    fun frame(ctx: android.content.Context, ratio: Float): FrameLayout = object : FrameLayout(ctx) {
        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w)
            val hh = if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else (width * ratio).roundToInt()
            super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(hh, MeasureSpec.EXACTLY))
        }
    }.apply {
        background = cardShape(ctx)
        clipToOutline = true
        val radius = ctx.dpf(Theme.cardRadius())
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, radius) }
        }
    }

    fun ratio(card: JSONObject, def: Float): Float {
        val ar = card.optString("aspect_ratio").ifEmpty { return def }
        return when {
            ar.contains(":") || ar.contains("x") -> ar.split(':', 'x').let { (it.getOrNull(1)?.toFloatOrNull() ?: 9f) / (it.getOrNull(0)?.toFloatOrNull() ?: 16f) }
            ar.endsWith("%") -> (ar.removeSuffix("%").toFloatOrNull() ?: 56.25f) / 100f
            else -> ar.toFloatOrNull()?.let { 1f / it } ?: def
        }
    }
}

/** picture-entity wie hui-picture-entity-card: Bild 4:3, Fußleiste (0,3 schwarz, padding 16, 16 px) mit Name/Zustand. */
object PictureEntityCardType : CardType {
    override val types = setOf("picture-entity")
    override val specs = mapOf("picture-entity" to """
        {"keys": ["entity", "name", "image", "camera_image", "camera_view", "show_name", "show_state", "aspect_ratio",
                  "fit_mode", "theme", "tap_action", "hold_action", "double_tap_action", "show_entity_picture"],
         "superfluous": ["state_image", "state_filter"]}
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { return null }
        val frame = PicUtil.frame(ctx, PicUtil.ratio(card, 0.75f))
        val iv = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
        val cam = card.optString("camera_image").ifEmpty { null }
        // show_entity_picture: entity_picture der Entität statt image
        val camera = if (card.optString("image").isEmpty() || cam != null) CameraImage.cameraOf(card, id) else null
        if (camera != null) CameraImage.attach(card, camera, p, frame, iv)
        else PicUtil.load(if (card.optBoolean("show_entity_picture")) JSONObject(card.toString()).apply { remove("image") } else card, cam ?: id, p, iv)
        val showName = card.optBoolean("show_name", true); val showState = card.optBoolean("show_state", true)
        if (showName || showState) {
            val bar = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(Theme.parse("var(--ha-picture-card-background-color, rgba(0, 0, 0, 0.3))") ?: 0x4D000000)
                setPadding(ctx.dpi(16), ctx.dpi(16), ctx.dpi(16), ctx.dpi(16))
            }
            val white = Theme.parse("var(--ha-picture-card-text-color, white)") ?: Color.WHITE
            val name = StdUtil.text(ctx, 16f, white); val state = StdUtil.text(ctx, 16f, white)
            if (showName && showState) {
                bar.addView(name, LinearLayout.LayoutParams(0, ctx.dpi(16), 1f)); bar.addView(state, LinearLayout.LayoutParams(WRAP, ctx.dpi(16)))
            } else {
                val t = if (showName) name else state
                t.gravity = Gravity.CENTER; bar.addView(t, LinearLayout.LayoutParams(MATCH, ctx.dpi(16)))
            }
            name.gravity = Gravity.CENTER_VERTICAL; state.gravity = Gravity.CENTER_VERTICAL or Gravity.END
            frame.addView(bar, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
            p.bind(id) {
                val st = p.state(id)
                name.text = Ha.cardName(card, "name", st, id) ?: id
                state.text = Ha.stateText(id, st)
            }
        }
        attachActions(frame, p, card, id, "more-info")
        return frame
    }
}

/** picture-glance wie hui-picture-glance-card: Bild 16:9, Leiste unten (padding 4 8) mit Titel und Symboltasten 40. */
object PictureGlanceCardType : CardType {
    override val types = setOf("picture-glance")
    override val specs = mapOf("picture-glance" to """
        {"keys": ["entities", "title", "image", "image_entity", "camera_image", "camera_view", "entity", "aspect_ratio",
                  "fit_mode", "theme", "tap_action", "hold_action", "double_tap_action", "show_state", "attribute", "prefix", "suffix"],
         "superfluous": ["state_image", "state_filter"]}
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val frame = PicUtil.frame(ctx, PicUtil.ratio(card, 0.5625f))
        val iv = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
        val ent = card.optString("entity").ifEmpty { null }
        // Kamera nur über camera_image (picture-glance: entity ist die Zustandsentität, kein Bild)
        val camera = card.optString("camera_image").ifEmpty { null }?.let { CameraImage.cameraOf(card, null) }
        if (camera != null && card.optString("image").isEmpty() && card.optString("image_entity").isEmpty()) CameraImage.attach(card, camera, p, frame, iv)
        else PicUtil.load(card, card.optString("camera_image").ifEmpty { null } ?: ent, p, iv)
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Theme.parse("var(--ha-picture-card-background-color, rgba(0, 0, 0, 0.3))") ?: 0x4D000000)
            setPadding(ctx.dpi(8), ctx.dpi(4), ctx.dpi(8), ctx.dpi(4))
        }
        val white = Theme.parse("var(--ha-picture-card-text-color, white)") ?: Color.WHITE
        val title = StdUtil.text(ctx, 16f, white, 500).apply { text = card.optString("title"); gravity = Gravity.CENTER_VERTICAL }
        box.addView(title, LinearLayout.LayoutParams(WRAP, ctx.dpi(32)).apply { leftMargin = ctx.dpi(8) })
        box.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        val dialogRow = LinearLayout(ctx); val toggleRow = LinearLayout(ctx)
        box.addView(dialogRow); box.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f)); box.addView(toggleRow)
        val arr = card.optJSONArray("entities") ?: JSONArray()
        val off = Theme.parse("var(--ha-picture-icon-button-color, #a9a9a9)") ?: 0xFFA9A9A9.toInt()
        val on = Theme.parse("var(--ha-picture-icon-button-on-color, white)") ?: Color.WHITE
        for (i in 0 until arr.length()) {
            val o = arr.opt(i).let { if (it is String) JSONObject().put("entity", it) else it as? JSONObject } ?: continue
            val id = o.optString("entity")
            val toggle = Ha.domain(id) in Ha.TOGGLEABLE
            val ic = IconView(ctx, 24, false)
            // show_state je Entität: Zustand (12 px) unter dem Symbol, attribute/prefix/suffix wie HA
            val stTv = if (o.optBoolean("show_state")) StdUtil.text(ctx, 12f, white).apply { gravity = Gravity.CENTER; maxLines = 1; includeFontPadding = false } else null
            val cell = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(ic, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
                stTv?.let { addView(it, LinearLayout.LayoutParams(WRAP, ctx.dpi(12))) } }
            (if (toggle) toggleRow else dialogRow).addView(cell, LinearLayout.LayoutParams(WRAP, WRAP))
            p.bind(id) {
                val st = p.state(id)
                ic.set(o.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), if (StateColor.isActive(id, st)) on else off, false)
                // prefix/suffix nur mit attribute (hui-picture-glance-card)
                stTv?.text = o.optString("attribute").ifEmpty { null }?.let { a -> o.optString("prefix") + (st?.attrs?.opt(a)?.toString() ?: "") + o.optString("suffix") } ?: Ha.stateText(id, st)
            }
            attachActions(cell, p, o, id, if (toggle) "toggle" else "more-info")
        }
        box.minimumHeight = ctx.dpi(48)
        frame.addView(box, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        attachActions(frame, p, card, ent, if (ent != null) "more-info" else "none")
        return frame
    }
}

/** alarm-panel wie hui-alarm-panel-card: Kopf (24 px, padding 20 16 24) mit Zustandsmarke, Aktionsknöpfe; Tastenfeld bei Code. */
object AlarmPanelCardType : CardType {
    override val types = setOf("alarm-panel")
    override val specs = mapOf("alarm-panel" to """
        {"keys": ["entity", "name", "states", "theme"],
         "partial": {"code": {"en": "Codes are entered in the more-info dialog", "de": "Code wird im Detaildialog eingegeben"}}}
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    private val ICON = mapOf("disarmed" to "mdi:shield-off", "armed_home" to "mdi:shield-home", "armed_away" to "mdi:shield-lock",
        "armed_night" to "mdi:shield-moon", "armed_vacation" to "mdi:shield-airplane", "armed_custom_bypass" to "mdi:security",
        "pending" to "mdi:shield-outline", "arming" to "mdi:shield-outline", "triggered" to "mdi:bell-ring", "disarming" to "mdi:shield-off")
    private val ACT_DE = mapOf("arm_home" to "Aktivieren (Zuhause)", "arm_away" to "Aktivieren (Abwesend)", "arm_night" to "Aktivieren (Nacht)",
        "arm_vacation" to "Aktivieren (Urlaub)", "arm_custom_bypass" to "Benutzerdefiniert", "disarm" to "Deaktivieren")
    private val ACT_EN = mapOf("arm_home" to "Arm home", "arm_away" to "Arm away", "arm_night" to "Arm night",
        "arm_vacation" to "Arm vacation", "arm_custom_bypass" to "Custom bypass", "disarm" to "Disarm")

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { return null }
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx); setPadding(0, 0, 0, ctx.dpi(16)) }
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(16), ctx.dpi(20), ctx.dpi(16), ctx.dpi(24)) }
        val title = StdUtil.text(ctx, 24f, C.TEXT)
        head.addView(title, StdUtil.lh(title, ctx.dpf(28.8f)).apply { width = 0; weight = 1f })
        val badge = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dpi(8), 0, ctx.dpi(12), 0)
            background = GradientDrawable().apply { cornerRadius = ctx.dpf(18f); setColor(HaUi.alpha(C.TEXT, 0.25f)) }
        }
        val bIcon = IconView(ctx, 18, false); val bText = StdUtil.text(ctx, 12f, C.TEXT, 500)
        badge.addView(bIcon, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24))); badge.addView(bText, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = ctx.dpi(4) })
        head.addView(badge, LinearLayout.LayoutParams(WRAP, ctx.dpi(32)))
        root.addView(head)
        val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
        root.addView(actions, LinearLayout.LayoutParams(MATCH, WRAP))
        val states = card.optJSONArray("states")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: listOf("arm_home", "arm_away")
        p.bind(id) {
            val st = p.state(id)
            title.text = Ha.cardName(card, "name", st, id) ?: id
            val s = st?.state ?: "unavailable"
            bIcon.set(ICON[s] ?: "mdi:shield", StateColor.stateColor(id, st) ?: C.TEXT, false)
            bText.text = Ha.stateText(id, st)
            actions.removeAllViews()
            val list = if (s == "disarmed") states else listOf("disarm")
            val warn = Theme.color("warning-color", 0xFFFFA600.toInt())
            for (a in list) {
                val b = StdUtil.text(ctx, 14f, warn, 500).apply {
                    text = (if (I18n.de) ACT_DE else ACT_EN)[a] ?: a
                    gravity = Gravity.CENTER; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                    background = GradientDrawable().apply { cornerRadius = ctx.dpf(16f); setColor(HaUi.alpha(warn, 0.3f)) }
                    setOnClickListener {
                        if (st?.attrs?.optString("code_format").isNullOrEmpty() || st?.attrs?.optBoolean("code_arm_required", true) == false)
                            p.callEntity("alarm_control_panel.alarm_$a", id, JSONObject())
                        else MoreInfo.show(p, id)
                    }
                }
                actions.addView(b, LinearLayout.LayoutParams(WRAP, ctx.dpi(32)).apply { setMargins(ctx.dpi(4), ctx.dpi(4), ctx.dpi(4), ctx.dpi(4)) })
            }
        }
        return root
    }
}

/** entity-filter wie hui-entity-filter-card: Entitäten nach Bedingungen (conditions bzw. state_filter) in eine Karte (Standard entities). */
object EntityFilterCardType : CardType {
    override val types = setOf("entity-filter")
    override val specs = mapOf("entity-filter" to """
        {"keys": ["entities", "conditions", "state_filter", "card", "show_empty"]}
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val arr = card.optJSONArray("entities") ?: return null
        val ents = (0 until arr.length()).mapNotNull { i -> arr.opt(i).let { if (it is String) JSONObject().put("entity", it) else it as? JSONObject } }
        val box = FrameLayout(ctx)
        var shown: List<String>? = null
        fun matches(e: JSONObject): Boolean {
            val id = e.optString("entity")
            val conds = card.optJSONArray("conditions") ?: e.optJSONArray("conditions")
            if (conds != null) return Visibility.eval(JSONArray().apply {
                for (i in 0 until conds.length()) conds.optJSONObject(i)?.let { c -> put(JSONObject(c.toString()).apply { if (!has("entity") && optString("condition") in setOf("state", "numeric_state")) put("entity", id) }) }
            }, p, id)
            val sf = e.optJSONArray("state_filter") ?: card.optJSONArray("state_filter") ?: return true
            val s = p.state(id)?.state ?: return false
            for (i in 0 until sf.length()) {
                val f = sf.opt(i)
                if (f is String && f == s) return true
                if (f is JSONObject) {
                    val v = f.optString("value"); val op = f.optString("operator", "==")
                    val a = s.toDoubleOrNull(); val b = v.toDoubleOrNull()
                    val ok = when (op) {
                        "==" -> s == v; "!=" -> s != v
                        "<" -> a != null && b != null && a < b; "<=" -> a != null && b != null && a <= b
                        ">" -> a != null && b != null && a > b; ">=" -> a != null && b != null && a >= b
                        "in" -> f.optJSONArray("value")?.let { l -> (0 until l.length()).any { l.optString(it) == s } } ?: false
                        "not in" -> f.optJSONArray("value")?.let { l -> (0 until l.length()).none { l.optString(it) == s } } ?: true
                        "regex" -> runCatching { Regex(v).containsMatchIn(s) }.getOrDefault(false)
                        else -> false
                    }
                    if (ok) return true
                }
            }
            return false
        }
        fun rebuild() {
            val now = ents.filter { matches(it) }
            val ids = now.map { it.optString("entity") }
            if (ids == shown) return
            shown = ids
            box.removeAllViews()
            if (now.isEmpty() && !card.optBoolean("show_empty", true)) { box.visibility = View.GONE; return }
            box.visibility = if (now.isEmpty()) View.GONE else View.VISIBLE
            val inner = JSONObject((card.optJSONObject("card") ?: JSONObject().put("type", "entities")).toString())
            if (!inner.has("type")) inner.put("type", "entities")
            // HA: state_color: true als Vorgabe für die innere Karte
            if (!inner.has("state_color")) inner.put("state_color", true)
            inner.put("entities", JSONArray().apply { now.forEach { put(JSONObject(it.toString()).apply { remove("state_filter"); remove("conditions") }) } })
            Cards.create(inner, p)?.let { box.addView(it, FrameLayout.LayoutParams(MATCH, WRAP)) }
        }
        for (e in ents) p.bind(e.optString("entity")) { box.post { rebuild() } }
        rebuild()
        return box
    }
}
