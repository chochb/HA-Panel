package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * m3-media-card (src/m3-media-card.ts). Off/idle: compact row (swatch 44/r16, name, status, power 40/r14).
 * Playing (full): artwork 88/r24, title 16/700, artist 13, album 11, chips 24/r9; wave progress (20 high, stroke 5,
 * amplitude 2.6, wavelength 20, gap 8, end dot r4) with times; transport 48/r24 around play 62 (r31 paused, r22
 * playing); volume row (mute 40, wave 44 high, stroke 6); source pills; library button 44/r19 (opens the browser).
 * Layouts compact/mini: one row with artwork 56/r18. Accent from the artwork unless accent_color is set.
 */
object M3MediaCard : CardType {
    override val types = setOf("custom:m3-media-card")
    override val specs = mapOf("custom:m3-media-card" to """{"keys": ["accent_color", "accent_opacity", "active_fill", "aging", "animation", "artwork_action", "artwork_layout", "artwork_size", "browse_height", "card_background", "card_version", "collapse_memory", "collapse_state_entity", "collapsible", "compact_buttons", "corners", "custom_buttons", "default_collapsed", "default_tab", "detail_mode", "detail_options", "entity", "fold_when_idle", "glass_background", "hide_when_idle", "icon", "icon_toggle", "library_sources", "meta_chips", "name", "output_mode", "output_players", "player_grouping", "players", "playing_layout", "radius", "scroll_duration", "scroll_on_expand", "secondary_text_color", "shape_by_state", "show_browser", "show_device_chip", "show_shuffle_repeat", "show_source_chip", "show_source_select", "show_volume", "side_label", "strip_track_number", "style", "text_color", "time_display", "use_artwork_color", "volume_down_action", "volume_only", "volume_only_title", "volume_up_action", "year"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private const val PAUSE = 1; private const val SEEK = 2; private const val VOLUME_SET = 4; private const val VOLUME_MUTE = 8
    private const val PREV = 16; private const val NEXT = 32; private const val TURN_ON = 128; private const val TURN_OFF = 256
    private const val VOLUME_STEP = 1024; private const val SELECT_SOURCE = 2048; private const val STOP = 4096
    private const val PLAY = 16384; private const val SHUFFLE = 32768; private const val BROWSE = 131072; private const val REPEAT = 262144; private const val GROUPING = 524288
    private val OFF = setOf("off", "standby", "unavailable", "unknown")
    private val IDLE = setOf("idle", "on")

    private fun stripTrack(t: String) = t.replace(Regex("^\\s*\\d{1,2}\\s*[-.–—]\\s+"), "")
    private fun fmtTime(sec: Double): String {
        // wie m3-cards _formatTime: Minuten laufen über 59 weiter (66:07), keine Stunden (ab 3.4.6rc1)
        val s = max(0, sec.toInt())
        return "%d:%02d".format(s / 60, s % 60)
    }

    /**
     * Dominant colour of the artwork (m3-cards dominantColor + extractArtworkColor): hue buckets weighted by saturation,
     * within a lightness window; a greyscale cover has no saturated pixels and falls back to the mean of all pixels
     * (ab 3.4.6rc1, vorher null → lila Standard statt Cover-Grau). Then very bright tones are damped and the colour is
     * lightened until dark ink (#1c1c1c) on it clears 3.2:1.
     */
    fun artworkColor(bmp: Bitmap): Int? {
        val sm = Bitmap.createScaledBitmap(bmp, 32, 32, true)
        val w = DoubleArray(18); val r = DoubleArray(18); val g = DoubleArray(18); val b = DoubleArray(18)
        var mr = 0.0; var mg = 0.0; var mb = 0.0; var mn0 = 0
        val hsv = FloatArray(3)
        for (y in 0 until 32) for (x in 0 until 32) {
            val c = sm.getPixel(x, y)
            if (Color.alpha(c) < 16) continue
            mr += Color.red(c); mg += Color.green(c); mb += Color.blue(c); mn0++
            val rr = Color.red(c) / 255f; val gg = Color.green(c) / 255f; val bb = Color.blue(c) / 255f
            val mx = maxOf(rr, gg, bb); val mn = minOf(rr, gg, bb); val l = (mx + mn) / 2
            if (l < 0.12f || l > 0.92f) continue
            val sat = if (mx == mn) 0f else (mx - mn) / (1 - abs(2 * l - 1))
            if (sat < 0.15f) continue
            Color.colorToHSV(c, hsv)
            val k = ((hsv[0] / 20f).toInt()).coerceIn(0, 17)
            w[k] += sat.toDouble(); r[k] += Color.red(c) * sat.toDouble(); g[k] += Color.green(c) * sat.toDouble(); b[k] += Color.blue(c) * sat.toDouble()
        }
        if (sm !== bmp) sm.recycle()
        if (mn0 == 0) return null
        val best = w.indices.maxByOrNull { w[it] }
        var rgb = if (best == null || w[best] <= 0.0) doubleArrayOf(mr / mn0, mg / mn0, mb / mn0)
            else doubleArrayOf(r[best] / w[best], g[best] / w[best], b[best] / w[best])
        // clampLuminanceRgb
        val luma = 0.299 * rgb[0] + 0.587 * rgb[1] + 0.114 * rgb[2]
        if (luma > 200) { val t = (luma - 200) / 55; rgb = DoubleArray(3) { rgb[it] * (1 - t * 0.5) } }
        // ensureInkContrast (MEDIA_ACCENT_MIN_CONTRAST 3.2)
        fun lumOf(v: DoubleArray): Double { fun f(x: Double): Double { val c = x / 255; return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4) }
            return 0.2126 * f(v[0]) + 0.7152 * f(v[1]) + 0.0722 * f(v[2]) }
        val ink = lumOf(doubleArrayOf(28.0, 28.0, 28.0))
        fun ok(v: DoubleArray) = (max(lumOf(v), ink) + 0.05) / (min(lumOf(v), ink) + 0.05) >= 3.2
        if (!ok(rgb)) {
            var lo = 0.0; var hi = 1.0
            repeat(12) { val t = (lo + hi) / 2; if (ok(DoubleArray(3) { rgb[it] + (255 - rgb[it]) * t })) hi = t else lo = t }
            rgb = DoubleArray(3) { rgb[it] + (255 - rgb[it]) * hi }
        }
        return Color.rgb(rgb[0].roundToInt().coerceIn(0, 255), rgb[1].roundToInt().coerceIn(0, 255), rgb[2].roundToInt().coerceIn(0, 255))
    }

    override fun create(card: JSONObject, p: Panel): View? = build(card, p, null)

    private fun build(card: JSONObject, p: Panel, players: M3MediaPlayers.Hook?): View? {
        val id = M3.str(card, "entity") ?: return null
        // players / hide_when_idle (2.17, #125): Hülle wählt den Player und blendet aus
        if (M3MediaPlayers.needed(card)) return M3MediaPlayers.wrap(card, p) { c, h -> build(c, p, h) }
        val ctx = p.act
        val f = M3Frame(p, card)
        val surf = M3.surface
        val cfgAccent = M3.color(card.opt("accent_color"))
        val useArt = M3.bool(card, "use_artwork_color", true)
        var artColor: Int? = null
        val layoutCfg = card.optString("playing_layout", "full")
        val volumeOnly = M3.bool(card, "volume_only", false)
        fun accent() = cfgAccent ?: (if (useArt) artColor else null) ?: M3.MEDIA
        fun call(svc: String, data: JSONObject = JSONObject()) = p.callEntity("media_player.$svc", id, data)
        val cassetteStyle = card.optString("style") == "cassette"

        // ---------- players „+N“ (renderMorePlayers): klein neben dem Gerätenamen, Farbe vom Umfeld (22 %), busy = Akzent + Note
        fun moreChip(): LinearLayout {
            val note = IconView(ctx, 12, false).apply { visibility = View.GONE }
            val txt = M3.text(ctx, 11f, 700)
            val chip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
                setPadding(ctx.dpi(5), 0, ctx.dpi(5), 0); minimumWidth = ctx.dpi(24); addView(note); addView(txt)
                setOnClickListener { players?.open?.invoke() } }
            chip.tag = { ink: Int ->
                val h = players
                chip.visibility = if (h?.text != null) View.VISIBLE else View.GONE
                if (h != null) { txt.text = h.text ?: ""
                    val bg = if (h.busy) accent() else HaUi.alpha(ink, 0.22f); val fg = if (h.busy) 0xFF1C1C1C.toInt() else ink
                    chip.background = M3.rounded(bg, 9f, ctx); txt.setTextColor(fg)
                    note.visibility = if (h.busy) View.VISIBLE else View.GONE; note.set("mdi:music-note", fg, false) }
            }
            return chip
        }
        fun paintMore(chip: View, ink: Int) { @Suppress("UNCHECKED_CAST") (chip.tag as? (Int) -> Unit)?.invoke(ink) }

        // ---------- collapsible (CardFold, 2.18+): spielend zusammengeklappt = Mini-Zeile, Pfeil am Zeilenende (ab 3.4.6rc1)
        val foldOn = card.optBoolean("collapsible", false)
        val foldEntity = M3.str(card, "collapse_state_entity")
        val foldPrefs = ctx.getSharedPreferences("m3_fold", Context.MODE_PRIVATE)
        val foldKey = "media:$id"
        fun readFold(): Boolean {
            if (!foldOn) return false
            if (foldEntity != null) return when (p.state(foldEntity)?.state) { "on" -> true; "off" -> false; else -> card.optBoolean("default_collapsed", false) }
            return if (foldPrefs.contains(foldKey)) foldPrefs.getBoolean(foldKey, false) else card.optBoolean("default_collapsed", false)
        }
        var folded = readFold()
        var foldWasPlaying: Boolean? = null
        fun writeFold(v: Boolean) {
            folded = v
            if (foldEntity != null) p.call("input_boolean.turn_${if (v) "on" else "off"}", JSONObject().put("entity_id", foldEntity))
            else foldPrefs.edit().putBoolean(foldKey, v).apply()
        }
        val foldArrows = ArrayList<FrameLayout>()
        lateinit var renderRef: () -> Unit
        fun foldArrow(): FrameLayout = FrameLayout(ctx).apply {
            background = GradientDrawable()
            addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
            visibility = if (foldOn) View.VISIBLE else View.GONE
            contentDescription = M3.str(card, "name") ?: id
            setOnClickListener { writeFold(!folded); renderRef() }
            foldArrows += this
        }
        fun paintFold() {
            val fa = cfgAccent ?: M3.MEDIA; val bg = M3.tint(fa, 7f)
            for (a in foldArrows) {
                (a.background as GradientDrawable).apply { setColor(bg); cornerRadius = ctx.dpf(if (folded) 13f else 9f) }
                (a.getChildAt(0) as IconView).apply { set("mdi:chevron-down", M3.ink(fa, bg, 3.0), false); rotation = if (folded) -90f else 0f }
            }
        }
        if (foldOn && foldEntity != null) p.bind(foldEntity) { val v = readFold(); if (v != folded) { folded = v; renderRef() } }

        // ---------- output_players (2.16.0, shared/media-output.ts): Lautsprecher-Liste, transfer (Music Assistant) oder join
        val outPlayers = M3.list(card.optJSONArray("output_players")).mapNotNull { when (it) { is String -> JSONObject().put("entity", it); is JSONObject -> it; else -> null } }
            .filter { it.optString("entity").startsWith("media_player.") }
        fun outputMode(): String? {
            if (outPlayers.isEmpty()) return null
            val canJoin = (p.state(id)?.attrs?.optInt("supported_features", 0) ?: 0) and GROUPING != 0
            val transfer = Registry.platformOf(id) == "music_assistant"
            return when (card.optString("output_mode", "auto")) { "transfer" -> if (transfer) "transfer" else null; "join" -> if (canJoin) "join" else null
                else -> if (canJoin) "join" else if (transfer) "transfer" else null }
        }
        fun openOutput(anchor: View) {
            val mode = outputMode() ?: return
            val members = p.state(id)?.attrs?.optJSONArray("group_members")?.let { a -> (0 until a.length()).map { a.optString(it) } }?.toSet() ?: emptySet()
            val byId = outPlayers.associateBy { it.optString("entity") }
            val ids = (listOf(id) + outPlayers.map { it.optString("entity") }).distinct().filter { it == id || p.state(it) != null }
            val menu = android.widget.PopupMenu(ctx, anchor)
            ids.forEachIndexed { i, e -> val label = M3.str(byId[e] ?: JSONObject(), "name") ?: p.state(e)?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: e
                menu.menu.add(0, i, i, label).apply { isCheckable = true; isChecked = e == id || (mode == "join" && e in members) } }
            menu.setOnMenuItemClickListener { item -> val target = ids[item.itemId]
                if (target != id) when {
                    mode == "transfer" -> p.call("music_assistant.transfer_queue", JSONObject().put("entity_id", target), JSONObject().put("source_player", id))
                    target in members -> p.call("media_player.unjoin", JSONObject().put("entity_id", target))
                    else -> p.call("media_player.join", JSONObject().put("entity_id", id), JSONObject().put("group_members", org.json.JSONArray().put(target)))
                }
                true }
            menu.show()
        }
        fun artTap(v: View) { if (card.optString("artwork_action") == "output" && outputMode() != null) openOutput(v) else M3DetailSheet.open(p, card, id) }

        // ---------- compact (off / idle / volume_only header)
        val swBg = GradientDrawable().apply { cornerRadius = ctx.dpf(16f) }
        val swIcon = IconView(ctx, 24, false).apply { gravity = Gravity.CENTER }
        val swatch = FrameLayout(ctx).apply { background = swBg; addView(swIcon, FrameLayout.LayoutParams(-1, -1)) }
        val cName = M3.text(ctx, 15f, 700).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }; val cMore = moreChip(); val cStatus = M3.text(ctx, 12f, 400).apply { alpha = 0.65f }
        val powerBg = GradientDrawable().apply { cornerRadius = ctx.dpf(14f) }
        val powerIcon = IconView(ctx, 20, false).apply { gravity = Gravity.CENTER }
        val power = FrameLayout(ctx).apply { background = powerBg; addView(powerIcon, FrameLayout.LayoutParams(-1, -1)) }
        val compact = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(swatch, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    addView(cName, LinearLayout.LayoutParams(-2, -2))
                    addView(cMore, LinearLayout.LayoutParams(-2, ctx.dpi(18)).apply { marginStart = ctx.dpi(4) }) })
                addView(cStatus) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
            addView(power, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)).apply { marginStart = ctx.dpi(12) })
        }
        compact.setOnClickListener { M3DetailSheet.open(p, card, id) }

        // ---------- style: cassette (2.16.0): Kopf (Pille Quelle/Name + Zufall/Wiederholen/Warteschlange) + Kassette
        val cassPillTxt = M3.text(ctx, 13f, 600)
        val cassPillIcon = IconView(ctx, 16, false)
        val cassMore = moreChip()
        val cassPill = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(10), 0, ctx.dpi(12), 0)
            addView(cassPillIcon); addView(cassPillTxt, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
            addView(cassMore, LinearLayout.LayoutParams(-2, ctx.dpi(18)).apply { marginStart = ctx.dpi(4) }) }
        val cassBtns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val cassHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(cassPill, LinearLayout.LayoutParams(-2, ctx.dpi(32))); addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f)); addView(cassBtns) }
        val cass = M3CassetteView(ctx).apply { setOnClickListener { artTap(it) } }
        val cassBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE
            addView(cassHead, M3.lp()); addView(cass, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(10) }) }

        // ---------- full playback
        val artBg = GradientDrawable().apply { cornerRadius = ctx.dpf(24f) }
        val artImg = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val artIcon = IconView(ctx, 40, false).apply { gravity = Gravity.CENTER }
        // artwork_size (m3-cards 2.19): Seite des Covers im Layout full (CSS-px → dp); artwork_layout: top = Cover groß über Titel/Interpret
        val artDp = card.optDouble("artwork_size", Double.NaN).takeIf { it.isFinite() && it > 0 }?.toFloat() ?: 88f
        val artTopCfg = card.optString("artwork_layout") == "top"
        var artTop = false
        val art = object : FrameLayout(ctx) {
            override fun onMeasure(w: Int, h: Int) {
                if (!artTop) { super.onMeasure(w, h); return }
                val side = min(MeasureSpec.getSize(w), (resources.displayMetrics.heightPixels * 0.45f).toInt())
                super.onMeasure(MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY))
            }
        }.apply {
            background = artBg; clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, ctx.dpf(24f)) } }
            addView(artIcon, FrameLayout.LayoutParams(-1, -1)); addView(artImg, FrameLayout.LayoutParams(-1, -1))
        }
        art.setOnClickListener { artTap(it) }
        val title = M3.text(ctx, 16f, 700, lines = 2)
        val artistIcon = IconView(ctx, 15, false)
        val artist = M3.text(ctx, 13f, 400)
        val artistRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; alpha = 0.75f
            addView(artistIcon); addView(artist, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(5) }) }
        val album = M3.text(ctx, 11f, 400)
        val albumRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; alpha = 0.45f
            addView(IconView(ctx, 13, false).apply { set("mdi:album", C.TEXT, false) }); addView(album, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(5) }) }
        val chips = M3Flow(ctx, ctx.dpi(5), ctx.dpi(5))
        val meta = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
            addView(title); addView(artistRow, M3.lp().apply { topMargin = ctx.dpi(2) }); addView(albumRow, M3.lp().apply { topMargin = ctx.dpi(2) })
            addView(chips, M3.lp().apply { topMargin = ctx.dpi(7) }) }
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP
            addView(art, LinearLayout.LayoutParams(ctx.dpf(artDp).toInt(), ctx.dpf(artDp).toInt()))
            addView(meta, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) }) }
        // Ausgeklappt im Layout full: Pfeil oben rechts (fold-corner)
        val fullFold = foldArrow()
        val topBox = FrameLayout(ctx).apply { addView(top, FrameLayout.LayoutParams(-1, -2))
            addView(fullFold, FrameLayout.LayoutParams(ctx.dpi(26), ctx.dpi(26), Gravity.TOP or Gravity.END)) }
        fun applyArtLayout(hasPic: Boolean) {
            val want = artTopCfg && hasPic
            if (want == artTop && art.layoutParams != null) return
            artTop = want
            top.orientation = if (want) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            art.layoutParams = if (want) LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL }
                else LinearLayout.LayoutParams(ctx.dpf(artDp).toInt(), ctx.dpf(artDp).toInt())
            artBg.cornerRadius = ctx.dpf(if (want) 36f else 24f)
            meta.layoutParams = if (want) LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(14) }
                else LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) }
        }

        var duration = 0.0
        var posBase = 0.0; var posAt = 0L; var playing = false
        fun position(): Double = if (playing) posBase + (System.currentTimeMillis() - posAt) / 1000.0 else posBase
        val progress = WaveBar(ctx, 20f, 5f, 2.6f, 20f, 8f) { frac -> if (duration > 0) call("media_seek", JSONObject().put("seek_position", frac * duration)) }
        val tStart = M3.text(ctx, 10f, 400).apply { alpha = 0.55f }
        val tEnd = M3.text(ctx, 10f, 400).apply { alpha = 0.55f }
        val times = FrameLayout(ctx).apply { addView(tStart, FrameLayout.LayoutParams(-2, -2, Gravity.START)); addView(tEnd, FrameLayout.LayoutParams(-2, -2, Gravity.END)) }
        val progressBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(progress, M3.lp()); addView(times, M3.lp().apply { topMargin = ctx.dpi(2) }) }

        fun roundBtn(icon: String, size: Int, iconDp: Int, r: Float) = FrameLayout(ctx).apply {
            background = GradientDrawable().apply { cornerRadius = ctx.dpf(r) }
            addView(IconView(ctx, iconDp, false).apply { gravity = Gravity.CENTER; tag = icon }, FrameLayout.LayoutParams(-1, -1))
            layoutParams = LinearLayout.LayoutParams(ctx.dpi(size), ctx.dpi(size))
        }
        val shuffle = roundBtn("mdi:shuffle-variant", 40, 20, 20f)
        val prev = roundBtn("mdi:skip-previous", 48, 24, 24f)
        val play = roundBtn("mdi:play", 62, 30, 31f)
        val next = roundBtn("mdi:skip-next", 48, 24, 24f)
        val repeat = roundBtn("mdi:repeat", 40, 20, 20f)
        val output = roundBtn("mdi:speaker-multiple", 40, 20, 20f).apply { setOnClickListener { openOutput(it) } }
        // custom_buttons (m3-cards 2.19, #160): eigene Symbole mit Aktion neben den Wiedergabetasten (show_in card/both; details = nur im Blatt)
        val customCfg = M3.list(card.optJSONArray("custom_buttons")).mapNotNull { it as? JSONObject }
            .filter { M3.str(it, "icon") != null && it.optJSONObject("tap_action") != null && it.optString("show_in", "card") != "details" }
        val customBtns = customCfg.map { b -> roundBtn(M3.str(b, "icon")!!, 40, 20, 20f).also { v ->
            attachActions(v, p, b, id, "none", defHold = "none"); v.contentDescription = M3.str(b, "name") ?: M3.str(b, "icon") } }
        val transport = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            for ((i, b) in (listOf(shuffle, prev, play, next, repeat, output) + customBtns).withIndex()) { (b.layoutParams as LinearLayout.LayoutParams).marginStart = if (i > 0) ctx.dpi(10) else 0; addView(b) } }

        val muteBg = GradientDrawable()
        val muteIcon = IconView(ctx, 20, false).apply { gravity = Gravity.CENTER }
        val mute = FrameLayout(ctx).apply { background = muteBg; addView(muteIcon, FrameLayout.LayoutParams(-1, -1)) }
        val volume = WaveBar(ctx, 44f, 6f, 3.5f, 24f, 10f, seekable = true) { frac -> call("volume_set", JSONObject().put("volume_level", (frac * 100).roundToInt() / 100.0)) }
        val volDown = roundBtn("mdi:volume-minus", 40, 20, 20f); val volUp = roundBtn("mdi:volume-plus", 40, 20, 20f)
        val volSteps = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
            addView(volDown); addView(volUp.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = ctx.dpi(8) }) }
        val volRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(mute, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
            addView(volume, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(8) })
            addView(volSteps, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(8) }) }
        val sources = M3Flow(ctx, ctx.dpi(6), ctx.dpi(6))

        val browseIconBg = GradientDrawable().apply { cornerRadius = ctx.dpf(12f) }
        val browseIcon = IconView(ctx, 18, false).apply { gravity = Gravity.CENTER }
        val browseBg = GradientDrawable().apply { cornerRadius = ctx.dpf(19f) }
        val browseLabel = M3.text(ctx, 13f, 400)
        val browse = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = browseBg; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
            addView(FrameLayout(ctx).apply { background = browseIconBg; addView(browseIcon, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32)))
            addView(browseLabel, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) })
            addView(IconView(ctx, 20, false).apply { set("mdi:chevron-down", C.TEXT, false); alpha = 0.7f })
            setOnClickListener { M3MediaLibrary.show(p, card, id, accent()) }
        }
        val full = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
            addView(topBox, M3.lp()); addView(progressBox, M3.lp().apply { topMargin = ctx.dpi(12) })
            addView(transport, M3.lp().apply { topMargin = ctx.dpi(12) }); addView(volRow, M3.lp().apply { topMargin = ctx.dpi(12) })
            addView(sources, M3.lp().apply { topMargin = ctx.dpi(12) }); addView(browse, LinearLayout.LayoutParams(-1, ctx.dpi(44)).apply { topMargin = ctx.dpi(12) }) }

        // ---------- compact/mini playing row
        val cArtBg = GradientDrawable().apply { cornerRadius = ctx.dpf(18f) }
        val cArtImg = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val cArtIcon = IconView(ctx, 26, false).apply { gravity = Gravity.CENTER }
        val cArt = FrameLayout(ctx).apply { background = cArtBg; clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, ctx.dpf(18f)) } }
            addView(cArtIcon, FrameLayout.LayoutParams(-1, -1)); addView(cArtImg, FrameLayout.LayoutParams(-1, -1)) }
        val cTitle = M3.text(ctx, 14f, 700); val cArtist = M3.text(ctx, 12f, 400).apply { alpha = 0.7f }
        // show_device_chip in compact/mini (2.16.0): Gerätename klein über dem Titel
        val cDevIcon = IconView(ctx, 12, false); val cDevTxt = M3.text(ctx, 11f, 600).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val cDevMore = moreChip()
        val cDevice = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            addView(cDevIcon); addView(cDevTxt, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) })
            addView(cDevMore, LinearLayout.LayoutParams(-2, ctx.dpi(18)).apply { marginStart = ctx.dpi(4) }) }
        val cBar = View(ctx); val cBarFill = View(ctx)
        val cBarBox = FrameLayout(ctx).apply { addView(cBar, FrameLayout.LayoutParams(-1, -1)); addView(cBarFill, FrameLayout.LayoutParams(0, -1)) }
        val cButtons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val cFold = foldArrow()
        val cRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(cArt, LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)))
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(cDevice); addView(cTitle); addView(cArtist)
                addView(cBarBox, LinearLayout.LayoutParams(-1, ctx.dpi(4)).apply { topMargin = ctx.dpi(6) }) },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
            addView(cButtons, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
            addView(cFold, LinearLayout.LayoutParams(ctx.dpi(26), ctx.dpi(26)).apply { marginStart = ctx.dpi(8) }) }
        cArt.setOnClickListener { artTap(it) }
        val cProgress = WaveBar(ctx, 20f, 5f, 2.6f, 20f, 8f) { frac -> if (duration > 0) call("media_seek", JSONObject().put("seek_position", frac * duration)) }
        // cp-progress (2.20): Zeit | Welle | Restzeit oder „Live“-Feld | Ausgabe | Bibliothek in EINER Zeile (ab 3.4.6rc1)
        val cStart = M3.text(ctx, 10f, 400).apply { alpha = 0.55f; minWidth = ctx.dpi(28) }
        val cEnd = M3.text(ctx, 10f, 400).apply { alpha = 0.55f; minWidth = ctx.dpi(28); gravity = Gravity.END }
        val cOutput = roundBtn("mdi:speaker-multiple", 40, 20, 20f).apply { setOnClickListener { openOutput(it) } }
        val cBrowse = FrameLayout(ctx).apply {
            background = GradientDrawable().apply { cornerRadius = ctx.dpf(20f) }
            addView(IconView(ctx, 20, false).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
            setOnClickListener { M3MediaLibrary.show(p, card, id, accent()) } }
        val cWave = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(cStart, LinearLayout.LayoutParams(-2, -2))
            addView(cProgress, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(8) })
            addView(cEnd, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
            addView(cOutput.apply { layoutParams = LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)).apply { marginStart = ctx.dpi(8) } })
            addView(cBrowse, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)).apply { marginStart = ctx.dpi(8) }) }
        val compactPlaying = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
            addView(cRow, M3.lp()); addView(cWave, M3.lp().apply { topMargin = ctx.dpi(8) }) }

        f.add(cassBox); f.add(compact); f.add(full); f.add(compactPlaying)
        val volOnlyRow = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        var lastPic: String? = null
        lateinit var render: () -> Unit
        fun loadArt(pic: String?) {
            applyArtLayout(pic != null)
            if (pic == lastPic) return
            lastPic = pic
            if (pic == null) { artImg.setImageDrawable(null); cArtImg.setImageDrawable(null); cass.picture = null; artColor = null; return }
            Images.load(pic, artImg, ctx.dpi(176)) { ok ->
                val bmp = (artImg.drawable as? BitmapDrawable)?.bitmap
                if (ok && bmp != null) { cArtImg.setImageBitmap(bmp); cass.picture = bmp; artColor = artworkColor(bmp); artImg.post { render() } }
            }
        }

        val ticker = object : Runnable { override fun run() {
            if (!playing) return
            // ab 3.4.12b5: unter dem deckenden Schoner keine Position setzen (Text + Balken lösten jede Sekunde ein Layout des
            // ganzen Fensters aus, auch im Musik-Schoner); nach dem Schoner stimmt sie mit dem nächsten Takt wieder
            if (IdleAnim.covered(f)) { f.postDelayed(this, 1000); return }
            val pos = min(position(), if (duration > 0) duration else Double.MAX_VALUE)
            if (duration > 0) { progress.set((pos / duration).toFloat(), true); cProgress.set((pos / duration).toFloat(), true) }
            val endTxt = if (duration > 0) (if (card.optString("time_display") == "total") fmtTime(duration) else "-" + fmtTime(duration - pos)) else M3.t(ctx, "media_live")
            // ab 3.4.12b5: nur Geändertes setzen – jedes setText (auch gleicher Text) und requestLayout des kompakten Balkens
            // (auch ausgeblendet) löste ein Layout des ganzen Fensters aus, jede Sekunde
            val startTxt = fmtTime(pos)
            for ((tv, t) in listOf(tStart to startTxt, cStart to startTxt, tEnd to endTxt, cEnd to endTxt)) if (tv.text.toString() != t) tv.text = t
            if (cBarBox.visibility == View.VISIBLE) {
                val lp = cBarFill.layoutParams as FrameLayout.LayoutParams
                val w = if (duration > 0) (cBarBox.width * pos / duration).toInt() else 0
                if (lp.width != w) { lp.width = w; cBarFill.requestLayout() }
            }
            f.postDelayed(this, 1000)
        } }

        renderRef = { render() }
        render = render@{
            val st = p.state(id)
            val state = st?.state ?: "unavailable"
            val a = st?.attrs ?: JSONObject()
            val features = a.optInt("supported_features", 0)
            fun has(b: Int) = features and b != 0
            val name = M3.str(card, "name") ?: a.optString("friendly_name").ifEmpty { id }
            val acc = accent()
            val well = M3.tint(acc, 18f); val accInk = M3.ink(acc, surf)
            val isPlayback = state !in OFF && state !in IDLE
            playing = state == "playing"
            // fold_when_idle: hört die Wiedergabe auf, klappt die Karte zu (foldOnIdle)
            if (foldOn && card.optBoolean("fold_when_idle", false) && foldWasPlaying == true && !playing && !folded) writeFold(true)
            foldWasPlaying = playing
            f.unavailableLook(state == "unavailable")
            val offOrUnav = state in OFF
            // compact header (also volume_only)
            swBg.setColor(well); swIcon.set(M3.str(card, "icon") ?: "mdi:speaker", M3.ink(acc, well), false)
            // volume_only_title: source (2.16.0) = laufende Quelle als Titel, aus = Name
            val srcNow = a.optString("source").takeIf { it.isNotBlank() && it != "null" }
            cName.text = if (volumeOnly && card.optString("volume_only_title") == "source" && !offOrUnav && srcNow != null) srcNow else name
            // icon_toggle (2.16.0, volume_only): Symbol schaltet ein/aus, Einschaltknopf entfällt; aus = rund 22 + 60 %
            val iconToggle = volumeOnly && card.optBoolean("icon_toggle", false) && (has(TURN_ON) || has(TURN_OFF))
            swBg.cornerRadius = ctx.dpf(if (iconToggle && offOrUnav) 22f else 16f)
            swatch.alpha = if (iconToggle && offOrUnav) 0.6f else 1f
            if (iconToggle) swatch.setOnClickListener { if (state != "unavailable") call(if (offOrUnav) "turn_on" else "turn_off") }
            else { swatch.setOnClickListener(null); swatch.isClickable = false }
            val vol = a.optDouble("volume_level", 0.0); val muted = a.optBoolean("is_volume_muted")
            cStatus.text = when {
                state == "unavailable" -> M3.t(ctx, "unavailable")
                offOrUnav -> M3.t(ctx, "media_off")
                volumeOnly -> if (muted) M3.t(ctx, "media_muted") else "${(vol * 100).roundToInt()} %"
                else -> M3.t(ctx, "media_idle")
            }
            val pb = M3.tint(acc, 14f); powerBg.setColor(pb); powerIcon.set("mdi:power", M3.ink(acc, pb), false)
            power.visibility = if ((has(TURN_ON) || has(TURN_OFF)) && !iconToggle) View.VISIBLE else View.GONE
            power.setOnClickListener { call(if (offOrUnav) "turn_on" else "turn_off") }
            val layout = if (volumeOnly) "volume" else if (!isPlayback) "compact" else if (folded) "mini" else layoutCfg
            paintFold()
            cFold.visibility = if (foldOn) View.VISIBLE else View.GONE
            paintMore(cMore, C.TEXT)
            compact.visibility = if (layout == "compact" || layout == "volume") View.VISIBLE else View.GONE
            full.visibility = if (layout == "full") View.VISIBLE else View.GONE
            compactPlaying.visibility = if (layout == "compact" && isPlayback || layout == "mini") View.VISIBLE else View.GONE
            if (layout == "compact" && isPlayback) { compact.visibility = View.GONE; compactPlaying.visibility = View.VISIBLE }
            // Kassette: spielend nur im Layout full (statt Cover/Meta), Ruhe immer (leere Kassette über der Kompaktzeile)
            val cassNow = cassetteStyle && !volumeOnly && (if (isPlayback) layout == "full" else true)
            cassBox.visibility = if (cassNow) View.VISIBLE else View.GONE
            top.visibility = if (cassNow && isPlayback) View.GONE else View.VISIBLE
            fullFold.visibility = if (foldOn && isPlayback && layout == "full") View.VISIBLE else View.GONE
            if (cassNow) {
                cass.accent = acc; cass.state = state; cass.notice = if (state == "unavailable") M3.t(ctx, "unavailable") else ""
                cass.spinning = M3.bool(card, "animation", true)
                val pb2 = M3.tint(acc, 14f); cassPill.background = M3.rounded(pb2, 16f, ctx)
                cassPillIcon.set(M3.str(card, "icon") ?: "mdi:speaker", M3.ink(acc, pb2), false)
                paintMore(cassMore, M3.ink(acc, pb2))
                cassPillTxt.setTextColor(M3.ink(acc, pb2)); cassPillTxt.text = if (card.optBoolean("show_source_chip", true)) srcNow ?: name else name
                cassBtns.removeAllViews()
                if (isPlayback) {
                    val tb0 = M3.tint(acc, 8f); val on0 = M3.tint(acc, 24f)
                    fun hb(icon: String, active: Boolean, run: () -> Unit) = cassBtns.addView(FrameLayout(ctx).apply {
                        background = M3.rounded(if (active) on0 else tb0, 20f, ctx)
                        addView(IconView(ctx, 20, false).apply { gravity = Gravity.CENTER; set(icon, if (active) M3.ink(acc, on0) else C.TEXT, false) }, FrameLayout.LayoutParams(-1, -1))
                        setOnClickListener { run() } }, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)).apply { marginStart = ctx.dpi(6) })
                    val sr0 = card.optBoolean("show_shuffle_repeat", true)
                    val shOn = a.optBoolean("shuffle"); val rp = a.optString("repeat", "off").ifEmpty { "off" }
                    if (sr0 && has(SHUFFLE)) hb("mdi:shuffle-variant", shOn) { call("shuffle_set", JSONObject().put("shuffle", !shOn)) }
                    if (sr0 && has(REPEAT)) hb(if (rp == "one") "mdi:repeat-once" else "mdi:repeat", rp != "off") { call("repeat_set", JSONObject().put("repeat", when (rp) { "off" -> "all"; "all" -> "one"; else -> "off" })) }
                    if (M3.bool(card, "show_browser", true) && has(BROWSE)) hb("mdi:playlist-music", false) { M3MediaLibrary.show(p, card, id, accent()) }
                    cass.trackTitle = a.optString("media_title").takeIf { it.isNotEmpty() && it != "null" }?.let { if (M3.bool(card, "strip_track_number", true)) stripTrack(it) else it } ?: name
                    cass.artist = a.optString("media_artist").takeIf { it.isNotEmpty() && it != "null" } ?: ""
                    cass.album = a.optString("media_album_name").takeIf { it.isNotEmpty() && it != "null" } ?: ""
                    cass.year = M3CassetteView.localYear(card.opt("year"), a, p)
                    cass.side = M3.str(card, "side_label") ?: "A"; cass.aging = card.optBoolean("aging", true)
                    cass.position = a.optDouble("media_position").takeIf { !it.isNaN() }; cass.duration = a.optDouble("media_duration").takeIf { !it.isNaN() }
                    cass.updatedAt = WeatherMoreInfo.parseIso(a.optString("media_position_updated_at"))?.time
                }
                cass.update()
            }
            // active_fill (stateFill, MINI_ACTIVE_FILL_TINT 45): deckende Akzentfläche auch auf Glas (ab 3.4.6rc1, vorher 10 % + durchscheinend)
            f.bindSurface(if (M3.bool(card, "active_fill", false) && playing) M3.tint(acc, 45f) else null, null, opaque = true)
            if (M3.bool(card, "shape_by_state", false)) f.setCorner(ctx.dpf(if (playing) M3.R_ROW_ACTIVE else M3.R_CARD))

            // volume row (shared)
            val stepsCustom = card.has("volume_down_action") || card.has("volume_up_action")
            val showVol = M3.bool(card, "show_volume", true) && (stepsCustom || has(VOLUME_SET) || has(VOLUME_STEP)) && !(volumeOnly && offOrUnav)
            // show_volume in compact/mini (2.16.0): nur wenn ausdrücklich true, Zeile unter der Kompaktzeile
            val compactPlay = isPlayback && (layout == "compact" || layout == "mini")
            val compactVol = compactPlay && !folded && card.optBoolean("show_volume", false) && (stepsCustom || has(VOLUME_SET) || has(VOLUME_STEP))
            volRow.visibility = if (showVol && (layout == "full" || layout == "volume") || compactVol) View.VISIBLE else View.GONE
            if (layout == "volume" && volRow.parent !== f) { (volRow.parent as? android.view.ViewGroup)?.removeView(volRow); f.add(volRow) }
            else if (compactPlay && volRow.parent !== compactPlaying) { (volRow.parent as? android.view.ViewGroup)?.removeView(volRow); compactPlaying.addView(volRow, M3.lp().apply { topMargin = ctx.dpi(10) }) }
            else if (layout == "full" && volRow.parent !== full) { (volRow.parent as? android.view.ViewGroup)?.removeView(volRow); full.addView(volRow, 3, M3.lp().apply { topMargin = ctx.dpi(12) }) }
            mute.visibility = if (has(VOLUME_MUTE)) View.VISIBLE else View.GONE
            muteBg.cornerRadius = ctx.dpf(if (muted) 12f else 20f)
            val muteOn = M3.tint(acc, 20f)
            muteBg.setColor(if (muted) muteOn else M3.mix(surf, C.TEXT, 0.08f))
            muteIcon.set(if (muted) "mdi:volume-off" else "mdi:volume-high", if (muted) M3.ink(acc, muteOn) else C.TEXT, false)
            mute.setOnClickListener { call("volume_mute", JSONObject().put("is_volume_muted", !muted)) }
            val useSteps = stepsCustom || (!has(VOLUME_SET) && has(VOLUME_STEP))
            volume.visibility = if (useSteps) View.GONE else View.VISIBLE
            volSteps.visibility = if (useSteps) View.VISIBLE else View.GONE
            volume.accent = acc; volume.track = M3.mix(surf, C.TEXT, 0.16f)
            volume.set(vol.toFloat(), (if (volumeOnly) !offOrUnav else playing) && !muted && vol > 0)
            val tb = M3.tint(acc, 8f)
            for ((btn, dir) in listOf(volDown to "down", volUp to "up")) {
                (btn.background as GradientDrawable).setColor(tb)
                ((btn.getChildAt(0)) as IconView).set(btn.getChildAt(0).tag as String, C.TEXT, false)
                val act = card.optJSONObject("volume_${dir}_action")
                btn.setOnClickListener { if (act != null) M3.run(p, act, id, card = card) else call("volume_$dir") }
            }

            if (layout != "full" && layout != "compact" && layout != "mini") return@render
            if (!isPlayback) return@render
            // media info
            val pic = a.optString("entity_picture_local").ifEmpty { a.optString("entity_picture") }.takeIf { it.isNotEmpty() && it != "null" }
            loadArt(pic)
            val rawTitle = a.optString("media_title").takeIf { it.isNotEmpty() && it != "null" } ?: name
            val t = if (M3.bool(card, "strip_track_number", true)) stripTrack(rawTitle) else rawTitle
            val channel = a.optString("media_channel").takeIf { it.isNotEmpty() && it != "null" }
            val art0 = a.optString("media_artist").takeIf { it.isNotEmpty() && it != "null" } ?: channel
            val alb = a.optString("media_album_name").takeIf { it.isNotEmpty() && it != "null" }
            val year = a.opt("media_year")?.toString()?.takeIf { it.isNotEmpty() && it != "null" }
            val albumLine = if (alb != null) (if (year != null) "$alb · $year" else alb) else if (art0 == channel) null else channel
            title.text = t; cTitle.text = t
            val showDev = card.optBoolean("show_device_chip", false) && name != t && !folded
            paintMore(cDevMore, M3.ink(acc, surf, 4.5))
            cDevice.visibility = if (showDev && (layout == "compact" || layout == "mini")) View.VISIBLE else View.GONE
            cDevIcon.set(M3.str(card, "icon") ?: "mdi:speaker", M3.ink(acc, surf, 4.5), false); cDevTxt.text = name; cDevTxt.setTextColor(M3.ink(acc, surf, 4.5))
            artistRow.visibility = if (art0 != null) View.VISIBLE else View.GONE
            artist.text = art0 ?: ""; cArtist.text = art0 ?: ""; cArtist.visibility = if (art0 != null) View.VISIBLE else View.GONE
            artistIcon.set(if (art0 != null && art0 == channel) "mdi:radio-tower" else "mdi:account-music", C.TEXT, false)
            albumRow.visibility = if (albumLine != null) View.VISIBLE else View.GONE
            album.text = albumLine ?: ""
            artBg.setColor(well); artIcon.set(if (alb != null) "mdi:album" else "mdi:music-note", accInk, false)
            cArtBg.setColor(well); cArtIcon.set(if (alb != null) "mdi:album" else "mdi:music-note", accInk, false)
            artImg.visibility = if (pic != null) View.VISIBLE else View.GONE; cArtImg.visibility = artImg.visibility
            // chips
            chips.removeAllViews()
            val extras = M3.list(card.optJSONArray("meta_chips")).map { it.toString() }
            val list = mutableListOf<Triple<String, String, Boolean>>()
            if (M3.bool(card, "show_device_chip", true)) list += Triple(name, M3.str(card, "icon") ?: "mdi:speaker", true)
            val src = a.optString("source").takeIf { it.isNotEmpty() && it != "null" } ?: a.optString("app_name").takeIf { it.isNotEmpty() && it != "null" }
            if (src != null && M3.bool(card, "show_source_chip", true)) list += Triple(src, "mdi:music-box-outline", false)
            if ("track" in extras && a.opt("media_track") is Number) list += Triple(
                if (a.opt("media_playlist") is Number) M3.t(ctx, "media_track_of", "n" to a.optInt("media_track"), "total" to a.optInt("media_playlist")) else M3.t(ctx, "media_track_no", "n" to a.optInt("media_track")), "mdi:pound", false)
            if ("year" in extras && !(alb != null && year != null) && year != null) list += Triple(year, "mdi:calendar", false)
            if ("bitrate" in extras && a.has("media_bitrate")) list += Triple("${a.opt("media_bitrate")} kbit/s", "mdi:sine-wave", false)
            for ((txt, ic, accentChip) in list) {
                val bg = if (accentChip) well else tb
                val ink = if (accentChip) M3.ink(acc, bg) else C.TEXT
                chips.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(bg, 9f, ctx); setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0)
                    addView(IconView(ctx, 14, false).apply { set(ic, ink, false) })
                    addView(M3.text(ctx, 11f, 600, ink).apply { text = txt }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) })
                    if (accentChip && players != null) addView(moreChip().also { paintMore(it, ink) }, LinearLayout.LayoutParams(-2, ctx.dpi(18)).apply { marginStart = ctx.dpi(4) })
                }, android.view.ViewGroup.LayoutParams(-2, ctx.dpi(24)))
            }
            chips.visibility = if (chips.childCount > 0) View.VISIBLE else View.GONE
            // position
            duration = a.optDouble("media_duration", 0.0).takeIf { !it.isNaN() } ?: 0.0
            posBase = a.optDouble("media_position", 0.0).takeIf { !it.isNaN() } ?: 0.0
            posAt = WeatherMoreInfo.parseIso(a.optString("media_position_updated_at"))?.time ?: System.currentTimeMillis()
            val seekable = has(SEEK) && duration > 0
            progress.seekable = seekable; cProgress.seekable = seekable
            for (w in listOf(progress, cProgress)) { w.accent = acc; w.track = M3.mix(surf, C.TEXT, 0.16f); w.indeterminate = duration <= 0 }
            // „Live“ als Feld (live-chip: Akzent-Mulde 18 %, Akzentschrift fett), sonst gedämpfte Zeit
            for (tv in listOf(tEnd, cEnd)) {
                if (duration <= 0) { tv.alpha = 1f; tv.background = M3.rounded(well, 7f, ctx); tv.setPadding(ctx.dpi(7), ctx.dpi(1), ctx.dpi(7), ctx.dpi(1))
                    tv.setTextColor(M3.ink(acc, well, 4.5)); tv.typeface = android.graphics.Typeface.DEFAULT_BOLD; tv.letterSpacing = 0.04f }
                else { tv.alpha = 0.55f; tv.background = null; tv.setPadding(0, 0, 0, 0); tv.setTextColor(C.TEXT); tv.typeface = android.graphics.Typeface.DEFAULT; tv.letterSpacing = 0f }
            }
            val pos = min(position(), if (duration > 0) duration else 0.0)
            progress.set(if (duration > 0) (pos / duration).toFloat() else 0f, playing)
            cProgress.set(if (duration > 0) (pos / duration).toFloat() else 0f, playing)
            tStart.text = fmtTime(pos); cStart.text = tStart.text
            tEnd.text = if (duration > 0) (if (card.optString("time_display") == "total") fmtTime(duration) else "-" + fmtTime(duration - pos)) else M3.t(ctx, "media_live")
            cEnd.text = tEnd.text
            cBar.background = M3.rounded(M3.mix(surf, C.TEXT, 0.16f), 2f, ctx); cBarFill.background = M3.rounded(acc, 2f, ctx)
            f.removeCallbacks(ticker); if (playing) f.postDelayed(ticker, 1000)
            // transport
            val canPause = has(PAUSE); val canStop = has(STOP)
            val stopInstead = !canPause && canStop
            val playAction = if (playing) (if (stopInstead) "media_stop" else "media_pause") else "media_play"
            val playIcon = if (playing) (if (stopInstead) "mdi:stop" else "mdi:pause") else "mdi:play"
            fun style(b: FrameLayout, bg: Int, ink: Int, icon: String) { (b.background as GradientDrawable).setColor(bg); (b.getChildAt(0) as IconView).set(icon, ink, false) }
            style(prev, tb, M3.mix(surf, C.TEXT, 0.9f), "mdi:skip-previous"); style(next, tb, M3.mix(surf, C.TEXT, 0.9f), "mdi:skip-next")
            style(play, acc, 0xFF1C1C1C.toInt(), playIcon)
            (play.background as GradientDrawable).cornerRadius = ctx.dpf(if (playing) 22f else 31f)
            prev.visibility = if (has(PREV)) View.VISIBLE else View.GONE
            next.visibility = if (has(NEXT)) View.VISIBLE else View.GONE
            play.visibility = if (has(PLAY) || has(PAUSE) || has(STOP)) View.VISIBLE else View.GONE
            prev.setOnClickListener { call("media_previous_track") }; next.setOnClickListener { call("media_next_track") }
            play.setOnClickListener { call(playAction) }
            val sr = M3.bool(card, "show_shuffle_repeat", false)
            val shufOn = a.optBoolean("shuffle"); val rep = a.optString("repeat", "off").ifEmpty { "off" }
            val pillOn = M3.tint(acc, 24f)
            style(shuffle, if (shufOn) pillOn else tb, if (shufOn) M3.ink(acc, pillOn) else C.TEXT, "mdi:shuffle-variant")
            style(repeat, if (rep != "off") pillOn else tb, if (rep != "off") M3.ink(acc, pillOn) else C.TEXT, if (rep == "one") "mdi:repeat-once" else "mdi:repeat")
            shuffle.visibility = if (sr && has(SHUFFLE) && !cassNow) View.VISIBLE else View.GONE
            repeat.visibility = if (sr && has(REPEAT) && !cassNow) View.VISIBLE else View.GONE
            style(output, tb, C.TEXT, "mdi:speaker-multiple")
            customBtns.forEachIndexed { i, b -> style(b, tb, C.TEXT, M3.str(customCfg[i], "icon")!!) }
            output.visibility = if (outputMode() != null) View.VISIBLE else View.GONE
            shuffle.setOnClickListener { call("shuffle_set", JSONObject().put("shuffle", !shufOn)) }
            repeat.setOnClickListener { call("repeat_set", JSONObject().put("repeat", when (rep) { "off" -> "all"; "all" -> "one"; else -> "off" })) }
            // sources
            sources.removeAllViews()
            val srcList = a.optJSONArray("source_list")
            if (M3.bool(card, "show_source_select", false) && srcList != null) for (s in M3.list(srcList).map { it.toString() }) {
                val on = s == a.optString("source"); val bg = if (on) M3.tint(acc, 22f) else tb
                sources.addView(M3.text(ctx, 12f, 600, if (on) M3.ink(acc, bg) else C.TEXT).apply {
                    text = s; gravity = Gravity.CENTER; background = M3.rounded(bg, if (on) 10f else 16f, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                    setOnClickListener { call("select_source", JSONObject().put("source", s)) }
                }, android.view.ViewGroup.LayoutParams(-2, ctx.dpi(32)))
            }
            sources.visibility = if (sources.childCount > 0) View.VISIBLE else View.GONE
            // browse
            browse.visibility = if (M3.bool(card, "show_browser", true) && has(BROWSE) && !cassNow) View.VISIBLE else View.GONE
            browseBg.setColor(tb); browseIconBg.setColor(well); browseIcon.set("mdi:music-box-multiple", M3.ink(acc, well), false)
            browseLabel.text = M3.t(ctx, "media_browse_open")
            // compact buttons
            cButtons.removeAllViews()
            val mini = layout == "mini"
            val btns = card.optJSONArray("compact_buttons")?.let { M3.list(it).map { x -> x.toString() } } ?: if (mini) listOf("browse", "play", "next") else listOf("previous", "play", "next", "browse")
            (cBrowse.background as GradientDrawable).setColor(tb); (cBrowse.getChildAt(0) as IconView).set("mdi:playlist-music", C.TEXT, false)
            cBrowse.visibility = if (!mini && "browse" in btns && has(BROWSE)) View.VISIBLE else View.GONE
            style(cOutput, tb, C.TEXT, "mdi:speaker-multiple")
            cOutput.visibility = if (!mini && outputMode() != null) View.VISIBLE else View.GONE
            if (mini && outputMode() != null) cButtons.addView(roundBtn("mdi:speaker-multiple", 40, 20, 20f).also { style(it, tb, C.TEXT, "mdi:speaker-multiple"); it.setOnClickListener { v -> openOutput(v) } })
            for (b in btns) {
                if (b == "browse" && !mini) continue
                val v = when (b) {
                    "previous" -> if (has(PREV)) roundBtn("mdi:skip-previous", 40, 22, 20f).also { style(it, tb, C.TEXT, "mdi:skip-previous"); it.setOnClickListener { call("media_previous_track") } } else null
                    "next" -> if (has(NEXT)) roundBtn("mdi:skip-next", 40, 22, 20f).also { style(it, tb, C.TEXT, "mdi:skip-next"); it.setOnClickListener { call("media_next_track") } } else null
                    "play" -> roundBtn(playIcon, 48, 26, if (playing) 17f else 24f).also { style(it, acc, 0xFF1C1C1C.toInt(), playIcon); it.setOnClickListener { call(playAction) } }
                    "browse" -> if (has(BROWSE)) roundBtn("mdi:playlist-music", 40, 20, 20f).also { style(it, tb, C.TEXT, "mdi:playlist-music"); it.setOnClickListener { M3MediaLibrary.show(p, card, id, accent()) } } else null
                    else -> null
                } ?: continue
                (v.layoutParams as LinearLayout.LayoutParams).marginStart = if (cButtons.childCount > 0) ctx.dpi(6) else 0
                cButtons.addView(v)
            }
            cBarBox.visibility = if (mini && duration > 0) View.VISIBLE else View.GONE
            cWave.visibility = if (mini) View.GONE else View.VISIBLE
        }

        p.bind(id) { render() }
        render()
        return f
    }

    /** Wavy progress/volume bar: active wave to the value, gap, flat track, dot at the end; drag to set. */
    @SuppressLint("ViewConstructor")
    class WaveBar(ctx: Context, val hDp: Float, val strokeDp: Float, val ampDp: Float, val wlDp: Float, val gapDp: Float,
                  var seekable: Boolean = false, val onCommit: (Float) -> Unit) : View(ctx) {
        var accent = M3.MEDIA; var track = 0x29FFFFFF
        /** Keine Dauer (Live): ein kurzes Wellenstück wandert über die Leiste (MEDIA_INDETERMINATE 28 %, 2,2 s). */
        var indeterminate = false
        private var frac = 0f; private var amp = 0f; private var targetAmp = 0f; private var phase = 0f
        private var dragging = false; private var decided = false; private var downX = 0f; private var downY = 0f
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        private val pnt = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        fun set(f: Float, active: Boolean) { if (!dragging) frac = f.coerceIn(0f, 1f); targetAmp = if (active) ampDp else 0f; invalidate() }
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), context.dpi(hDp.toInt()))
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val w = width.toFloat(); val mid = height / 2f
            pnt.strokeWidth = strokeDp * d
            val inset = pnt.strokeWidth / 2
            val dotR = 4f * d; val trackEnd = w - dotR
            if (indeterminate && !dragging) { drawLive(c, d, mid, inset, dotR, trackEnd); return }
            val activeEnd = inset + frac * (trackEnd - inset)
            if (activeEnd > inset + d) {
                pnt.color = accent; path.reset()
                val a = amp * d; val wl = wlDp * d
                var x = inset; path.moveTo(x, mid + a * sin((x / wl) * 2 * Math.PI.toFloat() + phase))
                while (x < activeEnd) { x = min(activeEnd, x + 2f); path.lineTo(x, mid + a * sin((x / wl) * 2 * Math.PI.toFloat() + phase)) }
                c.drawPath(path, pnt)
            }
            val ts = if (activeEnd > inset + d) activeEnd + gapDp * d else inset
            if (ts < trackEnd - dotR) { pnt.color = track; c.drawLine(ts, mid, trackEnd - dotR - inset / 2, mid, pnt) }
            dot.color = accent; c.drawCircle(trackEnd, mid, dotR, dot)
            if (dragging) { dot.color = accent; c.drawCircle(activeEnd, mid, 6f * d, dot) }
            val easing = abs(amp - targetAmp) > 0.01f
            if (easing) amp += (targetAmp - amp) * 0.1f else amp = targetAmp
            val waving = targetAmp > 0f && isShown
            if (waving) phase = IdleAnim.wavePhase(0.12f)
            // ab 3.4.2b1: unter dem deckenden Schoner nur 1 Bild/s; ab 3.4.12b5: laufende Welle im Takt (20/10 Bilder/s) statt jedes vsync
            if (easing) IdleAnim.redraw(this) else if (waving) IdleAnim.loop(this)
        }
        private fun drawLive(c: Canvas, d: Float, mid: Float, inset: Float, dotR: Float, trackEnd: Float) {
            val span = trackEnd * 0.28f
            val t = (android.os.SystemClock.uptimeMillis() % 2200L) / 2200f
            val from = t * (trackEnd + span) - span
            val a0 = max(inset, from); val b0 = min(trackEnd, from + span); val gap = gapDp * d
            pnt.color = track
            if (a0 - gap > inset) c.drawLine(inset, mid, a0 - gap, mid, pnt)
            if (b0 > a0) {
                pnt.color = accent; path.reset()
                val a = amp * d; val wl = wlDp * d
                var x = a0; path.moveTo(x, mid + a * sin((x / wl) * 2 * Math.PI.toFloat() + phase))
                while (x < b0) { x = min(b0, x + 2f); path.lineTo(x, mid + a * sin((x / wl) * 2 * Math.PI.toFloat() + phase)) }
                c.drawPath(path, pnt)
            }
            val ts = min(trackEnd, b0 + gap)
            pnt.color = track
            if (ts < trackEnd - dotR) c.drawLine(ts, mid, trackEnd - dotR - inset / 2, mid, pnt)
            dot.color = accent; c.drawCircle(trackEnd, mid, dotR, dot)
            val easing = abs(amp - targetAmp) > 0.01f
            if (easing) amp += (targetAmp - amp) * 0.1f else amp = targetAmp
            if (targetAmp > 0f) phase = IdleAnim.wavePhase(0.12f)
            // wandert nur bei Wiedergabe; unter dem Schoner drosselt IdleAnim, ab 3.4.12b5 im Takt statt jedes vsync
            if (easing) IdleAnim.redraw(this) else if (targetAmp > 0f && isShown) IdleAnim.loop(this)
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!seekable) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; decided = false; return true }
                MotionEvent.ACTION_MOVE -> {
                    if (!decided) {
                        val dx = abs(e.x - downX); val dy = abs(e.y - downY)
                        if (dx < slop && dy < slop) return true
                        decided = true
                        if (dy > dx) { parent?.requestDisallowInterceptTouchEvent(false); return false }
                        dragging = true; parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (dragging) move(e.x)
                }
                MotionEvent.ACTION_UP -> { if (!decided || dragging) { move(e.x); onCommit(frac) }; dragging = false; invalidate() }
                MotionEvent.ACTION_CANCEL -> { dragging = false; invalidate() }
            }
            return true
        }
        private fun move(x: Float) { frac = (x / max(1f, width.toFloat())).coerceIn(0f, 1f); invalidate() }
    }
}
