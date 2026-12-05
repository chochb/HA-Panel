package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import org.json.JSONObject

/** Native room presentation inspired by ruudmens/home-assistant-dashboard (MIT).
 * Uses density-independent dimensions, bounded image decoding, and HA Panel's existing controls/actions.
 */
class LuxePage(private val p: Panel, private val view: JSONObject, private val room: JSONObject) : LinearLayout(p.act) {
    private val act = p.act
    private val path = view.optString("path")
    private val scrollKey = act.dashboardId() + "/" + path
    private val ink = Color.WHITE
    private val dim = 0xFFADB3BA.toInt()
    private val accent = 0xFF53DDD3.toInt()
    private val surface = 0xFF191D21.toInt()
    private val row = LinearLayout(context)
    private val scroller = HorizontalScrollView(context)
    private val hero = surface()
    private val heroImage = image(hero)
    private val tileColumns = mutableListOf<LinearLayout>()
    private val refreshers = mutableListOf<() -> Unit>()
    private val mic = luxeButton("mdi:microphone") { act.startLuxeVoice() }
    private val health = label("", 12f, dim)
    private val pulse = object : Runnable {
        override fun run() {
            refreshers.forEach { it() }
            postDelayed(this, 1000)
        }
    }

    init {
        orientation = HORIZONTAL
        setBackgroundColor(0xFF0D1013.toInt())
        setPadding(context.dpi(8), context.dpi(8), context.dpi(8), context.dpi(8))
        addView(rail(), LayoutParams(context.dpi(56), MATCH).apply { marginEnd = context.dpi(8) })
        scroller.apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(row, FrameLayout.LayoutParams(WRAP, MATCH))
            setOnScrollChangeListener { _, x, _, _, _ -> Luxe.scroll[scrollKey] = x }
        }
        addView(scroller, LayoutParams(0, MATCH, 1f))
        row.addView(hero, LayoutParams(context.dpi(400), MATCH))
        buildHero()
        val tiles = LuxeConfig.tiles(view, room)
        tiles.chunked(2).forEach { pair ->
            val col = LinearLayout(context).apply { orientation = VERTICAL }
            pair.forEachIndexed { i, cfg -> col.addView(tile(cfg), LayoutParams(MATCH, 0, 1f).apply { if (i > 0) topMargin = context.dpi(8) }) }
            if (pair.size == 1) col.addView(View(context), LayoutParams(MATCH, 0, 1f).apply { topMargin = context.dpi(8) })
            row.addView(col, LayoutParams(context.dpi(224), MATCH).apply { marginStart = context.dpi(8) })
            tileColumns += col
        }
        post { scroller.scrollTo(Luxe.scroll[scrollKey] ?: 0, 0) }
        refreshers += {
            health.text = if (!act.connected) I18n.s(R.string.luxe_offline) else when (Voice.state) {
                Voice.State.STREAM -> I18n.s(R.string.voice_listening)
                Voice.State.WAIT -> I18n.s(if (act.luxeAnswering) R.string.luxe_answering else R.string.luxe_processing)
                Voice.State.OFF -> I18n.s(R.string.luxe_voice_disabled)
                else -> I18n.s(R.string.luxe_voice_ready)
            }
            mic.alpha = if (Voice.state == Voice.State.OFF) 0.5f else 1f
            mic.setTextColor(if (Voice.state in setOf(Voice.State.STREAM, Voice.State.WAIT)) accent else ink)
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); removeCallbacks(pulse); pulse.run() }
    override fun onDetachedFromWindow() { removeCallbacks(pulse); super.onDetachedFromWindow() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val innerH = (h - paddingTop - paddingBottom).coerceAtLeast(context.dpi(240))
        val available = (w - context.dpi(80)).coerceAtLeast(context.dpi(200))
        val heroW = minOf((innerH * 0.88f).toInt(), available)
        hero.layoutParams = hero.layoutParams.apply { width = heroW }
        val tileW = ((innerH - context.dpi(8)) / 2).coerceIn(context.dpi(196), context.dpi(280))
        tileColumns.forEach { it.layoutParams = it.layoutParams.apply { width = tileW } }
    }

    private fun luxeButton(icon: String, action: () -> Unit) = iconButton(context, icon, action).apply {
        setTextColor(ink)
        background = pressBg(context, 0xE61A2025.toInt(), 0xFF35484D.toInt())
    }

    private fun label(value: String, size: Float, color: Int = ink) = TextView(context).apply {
        text = value; textSize = size; setTextColor(color)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        includeFontPadding = false; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
    }

    private fun surface() = FrameLayout(context).apply {
        background = roundBg(surface, context.dpf(18f))
        clipToOutline = true
        foreground = RippleDrawable(ColorStateList.valueOf(0x28FFFFFF), null, roundBg(Color.WHITE, context.dpf(18f)))
    }

    private fun image(host: FrameLayout) = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        host.addView(this, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun shade(host: FrameLayout, strong: Boolean = false, readable: Boolean = false) {
        host.addView(View(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(if (strong) 0xB30B1014.toInt() else 0xEE101419.toInt(), if (readable) 0x99101419.toInt() else 0x15101419, 0xBF101419.toInt()))
        }, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun rail(): LinearLayout {
        val rail = LinearLayout(context).apply { orientation = VERTICAL }
        val items = LinearLayout(context).apply { orientation = VERTICAL }
        val views = act.dashboardConfig()?.optJSONArray("views")
        for (i in 0 until (views?.length() ?: 0)) {
            val v = views!!.optJSONObject(i) ?: continue
            if (v.optBoolean("subview") || !act.viewVisible(v)) continue
            val title = v.optString("title").ifEmpty { v.optString("path") }
            val button = LinearLayout(context).apply {
                orientation = VERTICAL; gravity = Gravity.CENTER
                background = pressBg(context, if (v.optString("path") == path) 0xFF222B30.toInt() else Color.TRANSPARENT, 0xFF303A40.toInt())
                contentDescription = title; isClickable = true
                setOnClickListener {
                    val start = android.os.SystemClock.uptimeMillis()
                    act.showView(i)
                    Perf.firstDraw(act.window.decorView, "luxe-nav view=$i", start)
                }
            }
            button.addView(IconView(context, 26, false).apply { set(v.optString("icon").ifEmpty { "mdi:home-outline" }, if (v.optString("path") == path) accent else dim) }, LayoutParams(context.dpi(30), context.dpi(30)))
            button.addView(label(title, 10f, if (v.optString("path") == path) accent else dim).apply { maxLines = 1; gravity = Gravity.CENTER }, LayoutParams(MATCH, WRAP))
            items.addView(button, LayoutParams(MATCH, context.dpi(58)).apply { bottomMargin = context.dpi(6) })
        }
        rail.addView(ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(items) }, LayoutParams(MATCH, 0, 1f))
        mic.contentDescription = I18n.s(R.string.luxe_talk)
        rail.addView(mic, LayoutParams(MATCH, context.dpi(48)).apply { bottomMargin = context.dpi(8) })
        rail.addView(luxeButton("mdi:cog-outline") { act.showView(SETTINGS_INDEX) }.apply {
            contentDescription = I18n.s(R.string.luxe_settings)
        }, LayoutParams(MATCH, context.dpi(48)))
        return rail
    }

    private fun buildHero() {
        shade(hero, true)
        val top = LinearLayout(context).apply { orientation = VERTICAL; setPadding(context.dpi(22), context.dpi(20), context.dpi(22), 0) }
        top.addView(TextClock(context).apply {
            format12Hour = if (I18n.timeFormat == "24") "HH:mm" else "h:mm"
            format24Hour = if (I18n.timeFormat == "12") "h:mm a" else "HH:mm"
            if (I18n.timeZoneMode == "server") timeZone = I18n.serverTimeZone
            textSize = 46f; setTextColor(ink); includeFontPadding = false
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        })
        top.addView(TextClock(context).apply {
            val pattern = android.text.format.DateFormat.getBestDateTimePattern(I18n.locale, "EEEEdMMMM")
            format12Hour = pattern; format24Hour = pattern
            if (I18n.timeZoneMode == "server") timeZone = I18n.serverTimeZone
            textSize = 13f; setTextColor(dim)
        }, LayoutParams(MATCH, WRAP).apply { topMargin = context.dpi(4) })
        top.addView(label(view.optString("title"), 20f), LayoutParams(MATCH, WRAP).apply { topMargin = context.dpi(14) })
        hero.addView(top, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))
        val bottom = LinearLayout(context).apply { orientation = VERTICAL; setPadding(context.dpi(16), 0, context.dpi(16), context.dpi(14)) }
        bottom.addView(health, LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dpi(10) })
        val actions = LinearLayout(context)
        LuxeConfig.strings(room.optJSONArray("shortcuts")).forEach { id ->
            val b = luxeButton(Ha.icon(id, p.state(id))) { if (Ha.canToggle(id, p.state(id))) operate(id) { p.toggle(id) } else MoreInfo.show(p, id) }
            b.setOnLongClickListener { MoreInfo.show(p, id); true }
            p.bind(id) { b.contentDescription = Ha.friendly(p.state(id), id); b.setTextColor(if (Ha.isActive(p.state(id))) accent else ink) }
            actions.addView(b, LayoutParams(0, context.dpi(48), 1f).apply { marginEnd = context.dpi(8) })
        }
        bottom.addView(actions)
        hero.addView(bottom, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        val light = room.optString("light")
        fun update() {
            val url = LuxeConfig.artwork(room, light.isNotEmpty() && Ha.isActive(p.state(light)), p.state("sun.sun")?.state == "below_horizon")
            Images.load(url, heroImage, context.dpi(500))
        }
        p.bind(light.ifEmpty { null }) { update() }
        p.bind("sun.sun") { update() }
        listOf("image", "image_on", "image_night").map { room.optString(it) }.filter { it.isNotEmpty() }.forEach { Images.prefetch(it, context.dpi(500)) }
    }

    private fun operate(id: String, action: () -> Unit) {
        if (!act.connected) { act.notify(I18n.s(R.string.luxe_offline)); return }
        if (p.state(id)?.state in listOf(null, "unknown", "unavailable")) { act.notify(I18n.s(R.string.luxe_unavailable)); return }
        action()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun slider(id: String, own: MutableList<() -> Unit>, value: (EntityState?) -> Float, commit: (Float) -> Unit): Slider = Slider(context) { f -> operate(id) { commit(f) } }.apply {
        color = accent; trackColor = 0xFF30383F.toInt(); textColor = ink; showPercent = true; contentDescription = Ha.friendly(p.state(id), id)
        setOnTouchListener { v, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) v.parent.requestDisallowInterceptTouchEvent(true); false }
        p.bind(id, own) { set(value(p.state(id))) }
    }

    private fun tile(cfg: JSONObject): View {
        val id = cfg.getString("entity")
        val domain = Ha.domain(id)
        val card = surface()
        val art = image(card)
        shade(card, readable = domain == "media_player")
        val content = LinearLayout(context).apply { orientation = VERTICAL; setPadding(context.dpi(16), context.dpi(16), context.dpi(16), context.dpi(12)) }
        card.addView(content, FrameLayout.LayoutParams(MATCH, MATCH))
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val icon = IconView(context, 28, false)
        head.addView(icon, LayoutParams(context.dpi(32), context.dpi(40)).apply { marginEnd = context.dpi(10) })
        val texts = LinearLayout(context).apply { orientation = VERTICAL }
        val name = label("", 17f).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
        val state = label("", 12f, dim)
        texts.addView(name); texts.addView(state, LayoutParams(MATCH, WRAP).apply { topMargin = context.dpi(4) })
        head.addView(texts, LayoutParams(0, WRAP, 1f)); content.addView(head)
        val detail = label("", if (domain == "weather") 46f else 27f).apply { gravity = Gravity.CENTER_VERTICAL }
        content.addView(detail, LayoutParams(MATCH, 0, 1f))
        val foot = LinearLayout(context).apply { orientation = VERTICAL }
        content.addView(foot, LayoutParams(MATCH, WRAP))
        var controlsKey = ""
        val controlBindings = mutableListOf<() -> Unit>()
        fun update() {
            val st = p.state(id)
            val a = st?.attrs ?: JSONObject()
            val unavailable = st == null || st.state in setOf("unavailable", "unknown")
            name.text = cfg.optString("name").ifEmpty { Ha.friendly(st, id) }
            state.text = if (unavailable) I18n.s(R.string.luxe_unavailable) else LuxeState.text(id, st)
            icon.set(cfg.optString("icon").ifEmpty { Ha.icon(id, st) }, if (Ha.isActive(st)) accent else ink)
            card.contentDescription = "${name.text}, ${state.text}"
            val url = (if (Ha.isActive(st)) cfg.optString("image_on") else "").ifEmpty {
                if (domain == "media_player") a.optString("entity_picture").ifEmpty { cfg.optString("image") } else cfg.optString("image")
            }
            Images.load(url, art, context.dpi(280))
            detail.text = when {
                unavailable -> "—"
                domain == "weather" -> number(a, "temperature", "°")
                domain == "climate" -> number(a, "temperature", "°")
                domain == "media_player" -> a.optString("media_title").ifEmpty { "" }
                domain in setOf("sensor", "number", "input_number") -> "${st?.state} ${a.optString("unit_of_measurement")}"
                else -> ""
            }
            if (domain == "media_player") detail.textSize = 17f
            val modes = LuxeConfig.strings(a.optJSONArray("supported_color_modes"))
            val dimmable = domain == "light" && (a.has("brightness") || modes.any { it !in setOf("onoff", "unknown") }) && cfg.optBoolean("brightness", true)
            val key = "$domain:$dimmable:${a.optInt("supported_features")}:${a.optDouble("min_temp", 7.0)}:${a.optDouble("max_temp", 35.0)}"
            if (key != controlsKey) {
                controlsKey = key; controlBindings.forEach { it() }; controlBindings.clear(); foot.removeAllViews()
                if (dimmable) foot.addView(slider(id, controlBindings, { s -> if (s?.state == "on") (s.attrs.optInt("brightness", 255) / 255f) else 0f }) { f ->
                    if (f <= 0) p.callEntity("light.turn_off", id)
                    else p.callEntity("light.turn_on", id, JSONObject().put("brightness_pct", (f * 100).toInt()))
                }, LayoutParams(MATCH, context.dpi(48)))
                if (domain == "media_player") {
                    val buttons = LinearLayout(context)
                    val play = luxeButton("mdi:play-pause") { operate(id) { p.callEntity("media_player.media_play_pause", id) } }
                    play.contentDescription = I18n.s(R.string.luxe_play_pause)
                    play.isEnabled = a.optInt("supported_features") and (1 or 16384) != 0
                    buttons.addView(play, LayoutParams(context.dpi(48), context.dpi(48)))
                    if (a.optInt("supported_features") and 4 != 0) buttons.addView(slider(id, controlBindings, { it?.attrs?.optDouble("volume_level", 0.0)?.toFloat() ?: 0f }) { f ->
                        p.callEntity("media_player.volume_set", id, JSONObject().put("volume_level", f))
                    }, LayoutParams(0, context.dpi(48), 1f).apply { marginStart = context.dpi(8) })
                    foot.addView(buttons)
                }
                if (domain == "climate" || domain == "weather") foot.addView(label("", 12f, dim))
                if (domain == "climate" && a.optInt("supported_features") and 1 != 0) {
                    val buttons = LinearLayout(context)
                    for (direction in listOf(-1, 1)) {
                        val button = luxeButton(if (direction < 0) "mdi:minus" else "mdi:plus") {
                            operate(id) {
                                val current = p.state(id)?.attrs ?: JSONObject()
                                val target = current.optDouble("temperature", Double.NaN)
                                val step = current.optDouble("target_temp_step", 0.5).takeIf { it > 0 } ?: 0.5
                                if (target.isFinite()) p.callEntity("climate.set_temperature", id, JSONObject().put("temperature",
                                    (target + direction * step).coerceIn(current.optDouble("min_temp", 7.0), current.optDouble("max_temp", 35.0))))
                            }
                        }
                        button.contentDescription = I18n.s(if (direction < 0) R.string.luxe_cooler else R.string.luxe_warmer)
                        buttons.addView(button, LayoutParams(0, context.dpi(48), 1f).apply { marginEnd = context.dpi(4) })
                    }
                    foot.addView(buttons)
                }
            }
            if (domain == "weather") (foot.getChildAt(0) as? TextView)?.text = I18n.s(R.string.luxe_humidity, number(a, "humidity", " %"))
            if (domain == "climate") (foot.getChildAt(0) as? TextView)?.text = I18n.s(R.string.luxe_current, number(a, "current_temperature", "°"))
            foot.alpha = if (unavailable) 0.4f else 1f
        }
        p.bind(id) { update() }
        val fallback = if (domain in setOf("light", "switch", "input_boolean")) "toggle" else "more-info"
        attachActions(card, p, cfg, id, fallback, canRun = { action, default ->
            val needsConnection = p.actionOf(action, default) in setOf("toggle", "call-service", "perform-action")
            if (!needsConnection) true else {
                var allowed = false
                operate(id) { allowed = true }
                allowed
            }
        })
        listOf("image", "image_on").map { cfg.optString(it) }.filter { it.isNotEmpty() }.forEach { Images.prefetch(it, context.dpi(280)) }
        return card
    }

    private fun number(a: JSONObject, key: String, unit: String): String {
        val n = a.optDouble(key, Double.NaN)
        return if (n.isFinite()) java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = 1 }.format(n) + unit else "—"
    }
}
