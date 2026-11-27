package io.github.chochb.hapanel

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * media-control wie hui-media-control-card: Farbfläche (aus dem Cover), Cover rechts (quadratisch in Kartenhöhe,
 * Verlauf nach links), oben Symbol + Name und ⋮, Titel (1,2em) und Beschreibung, Tasten (Play 56/40, sonst 44/30).
 * Ohne Cover: --primary-color, Text --text-primary-color.
 */
object MediaControlCardType : CardType {
    override val types = setOf("media-control")
    override val specs = mapOf("media-control" to """
        {"keys": ["entity", "name", "theme"]}
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    private const val PAUSE = 1; private const val PREV = 16; private const val NEXT = 32; private const val TURN_ON = 128
    private const val TURN_OFF = 256; private const val STOP = 4096; private const val PLAY = 16384
    private const val BROWSE = 131072; private const val GROUPING = 524288

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { return null }
        var playerRef: View? = null
        val root = object : FrameLayout(ctx) {
            // Höhe aus dem Spieler-Teil; Farbfläche, Cover (quadratisch) und Verlauf in dieser Höhe
            override fun onMeasure(w: Int, h: Int) {
                val width = MeasureSpec.getSize(w)
                val pl = playerRef ?: return super.onMeasure(w, h)
                pl.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                val hh = if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else pl.measuredHeight
                for (i in 0 until childCount) {
                    val c = getChildAt(i); if (c === pl) continue
                    val lp = c.layoutParams
                    val cw = when { lp.width == MATCH -> width; lp.width == 0 -> hh; lp.width > 0 -> lp.width; else -> width }
                    val ch = if (lp.height > 0) lp.height else hh
                    c.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY))
                }
                setMeasuredDimension(width, hh)
            }
        }.apply {
            background = cardShape(ctx); clipToOutline = true
            val radius = ctx.dpf(Theme.cardRadius())
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, radius) }
            }
        }
        val block = View(ctx)
        val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val grad = View(ctx)
        root.addView(block, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(img, FrameLayout.LayoutParams(0, MATCH, Gravity.END))
        root.addView(grad, FrameLayout.LayoutParams(0, MATCH, Gravity.END))
        val player = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(16), ctx.dpi(16), ctx.dpi(16), 0) }
        root.addView(player, FrameLayout.LayoutParams(MATCH, WRAP)); playerRef = player
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val icon = IconView(ctx, 24, false)
        val name = StdUtil.text(ctx, 14f, C.TEXT)
        top.addView(icon, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { rightMargin = ctx.dpi(8) })
        top.addView(name, LinearLayout.LayoutParams(0, WRAP, 1f))
        player.addView(top, LinearLayout.LayoutParams(MATCH, ctx.dpi(24)))
        val more = iconButton(ctx, "mdi:dots-vertical") { MoreInfo.show(p, id) }.apply { background = null }
        root.addView(more, FrameLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48), Gravity.TOP or Gravity.END).apply { topMargin = ctx.dpi(4); rightMargin = ctx.dpi(4) })
        val titleCtl = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, ctx.dpi(16), 0, 0) }
        val title = StdUtil.text(ctx, 16.8f, C.TEXT)
        val desc = StdUtil.text(ctx, 14f, C.TEXT)
        titleCtl.addView(title, StdUtil.lh(title, ctx.dpf(16.8f * 1.2f)).apply { bottomMargin += ctx.dpi(4) })
        titleCtl.addView(desc, StdUtil.lh(desc, ctx.dpf(22.4f)))
        val controls = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, ctx.dpi(8), ctx.dpi(8), 0) }
        val start = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val end = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        controls.addView(start, LinearLayout.LayoutParams(0, WRAP, 1f)); controls.addView(end)
        titleCtl.addView(controls, LinearLayout.LayoutParams(MATCH, WRAP).apply { leftMargin = -ctx.dpi(12) })
        player.addView(titleCtl, LinearLayout.LayoutParams(MATCH, WRAP))
        var fg = C.TEXT; var bg = Theme.color("primary-color", 0xFF03A9F4.toInt())
        var lastPic: String? = null
        fun applyColors() {
            block.setBackgroundColor(bg)
            grad.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(bg, bg and 0x00FFFFFF))
            for (t in listOf(name, title, desc)) t.setTextColor(fg)
            icon.setTextColor(fg); more.setTextColor(fg)
            for (g in listOf(start, end)) for (i in 0 until g.childCount) (g.getChildAt(i) as? android.widget.TextView)?.setTextColor(fg)
        }
        fun btn(ic: String, sizeDp: Int, iconDp: Float, onClick: () -> Unit) = iconButton(ctx, ic, onClick).apply {
            background = null; setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, iconDp); setTextColor(fg)
            layoutParams = LinearLayout.LayoutParams(ctx.dpi(sizeDp), ctx.dpi(sizeDp))
        }
        p.bind(id) {
            val st = p.state(id)
            val s = st?.state ?: "unavailable"
            val f = st?.attrs?.optLong("supported_features") ?: 0L
            fun has(b: Int) = f and b.toLong() != 0L
            name.text = Ha.cardName(card, "name", st, id) ?: id
            icon.set(Icons.forEntity(id, st), fg, false)
            val off = !StateColor.isActive(id, st) && s != "unavailable" && s != "unknown"
            val unavailable = s == "unavailable" || (off && !has(TURN_ON))
            val mt = st?.attrs?.let { Ha.str(it, "media_title") }.orEmpty()
            val artist = st?.attrs?.let { Ha.str(it, "media_artist").ifEmpty { Ha.str(it, "media_series_title") }.ifEmpty { Ha.str(it, "app_name") } }.orEmpty()
            title.text = mt.ifEmpty { artist }
            desc.text = if (mt.isNotEmpty()) artist else ""
            title.visibility = if (title.text.isEmpty() || unavailable) View.GONE else View.VISIBLE
            desc.visibility = if (desc.text.isEmpty() || unavailable) View.GONE else View.VISIBLE
            start.removeAllViews(); end.removeAllViews()
            if (!unavailable) {
                if (off) { if (has(TURN_ON)) start.addView(btn("mdi:power", 44, 30f) { p.callEntity("media_player.turn_on", id) }) }
                else {
                    if (has(TURN_OFF)) start.addView(btn("mdi:power", 44, 30f) { p.callEntity("media_player.turn_off", id) })
                    val pl = s == "playing"; val pa = s == "paused"
                    if ((pl || pa) && has(PREV)) start.addView(btn("mdi:skip-previous", 44, 30f) { p.callEntity("media_player.media_previous_track", id) })
                    if ((pl && (has(PAUSE) || has(STOP))) || ((pa || s == "idle") && has(PLAY)) || (s == "on" && (has(PLAY) || has(PAUSE)))) {
                        val ic = if (pl) (if (has(PAUSE)) "mdi:pause" else "mdi:stop") else "mdi:play"
                        start.addView(btn(ic, 56, 40f) {
                            p.callEntity(if (pl && !has(PAUSE)) "media_player.media_stop" else "media_player.media_play_pause", id)
                        })
                    }
                    if ((pl || pa) && has(NEXT)) start.addView(btn("mdi:skip-next", 44, 30f) { p.callEntity("media_player.media_next_track", id) })
                    if (has(BROWSE)) end.addView(btn("mdi:play-box-multiple", 44, 24f) { MediaExtras.browse(p, id) })
                    if (has(GROUPING)) end.addView(btn("mdi:speaker-multiple", 44, 24f) { MediaExtras.group(p, id) })
                }
            }
            controls.visibility = if (start.childCount + end.childCount == 0) View.GONE else View.VISIBLE
            titleCtl.visibility = if (unavailable) View.GONE else View.VISIBLE
            val pic = st?.attrs?.let { Ha.str(it, "entity_picture_local").ifEmpty { Ha.str(it, "entity_picture") } }?.ifEmpty { null }
            val showImg = pic != null && !off && !unavailable
            if (!showImg) {
                lastPic = null; img.setImageDrawable(null); img.visibility = View.GONE; grad.visibility = View.GONE
                fg = Theme.color("text-primary-color", Color.WHITE); bg = Theme.color("primary-color", 0xFF03A9F4.toInt())
                applyColors()
                block.alpha = if (off || unavailable) 0.6f else 1f
            } else if (pic != lastPic) {
                lastPic = pic
                img.visibility = View.VISIBLE; grad.visibility = View.VISIBLE; block.alpha = 1f
                Images.load(pic, img, ctx.resources.displayMetrics.widthPixels / 2) { ok ->
                    val bmp = (img.drawable as? BitmapDrawable)?.bitmap
                    if (ok && bmp != null) { val (f2, b2) = MediaColors.extract(bmp); fg = f2; bg = b2; img.post { applyColors() } }
                }
            } else applyColors()
        }
        attachActions(root, p, card, id, "more-info")
        return root
    }
}

/** Vordergrund/Hintergrund aus einem Bild (wie HA extractColors: häufigste Farbe Hintergrund, Vordergrund mit Kontrast ≥ 4,5). */
object MediaColors {
    fun extract(src: Bitmap): Pair<Int, Int> {
        val b = Bitmap.createScaledBitmap(src, 32, 32, true)
        val counts = HashMap<Int, IntArray>()   // Schlüssel 5-bit-Farbe → (Anzahl, r, g, b)
        for (y in 0 until b.height) for (x in 0 until b.width) {
            val c = b.getPixel(x, y)
            if (Color.alpha(c) < 128) continue
            val key = ((Color.red(c) shr 3) shl 10) or ((Color.green(c) shr 3) shl 5) or (Color.blue(c) shr 3)
            val a = counts.getOrPut(key) { IntArray(4) }
            a[0]++; a[1] += Color.red(c); a[2] += Color.green(c); a[3] += Color.blue(c)
        }
        val sorted = counts.values.sortedByDescending { it[0] }.map { Color.rgb(it[1] / it[0], it[2] / it[0], it[3] / it[0]) }
        val bg = sorted.firstOrNull() ?: Color.BLACK
        val fg = sorted.firstOrNull { contrast(it, bg) >= 4.5 }
            ?: if (contrast(Color.WHITE, bg) >= contrast(Color.BLACK, bg)) Color.WHITE else Color.BLACK
        return fg to bg
    }

    private fun lum(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch(Color.red(c)) + 0.7152 * ch(Color.green(c)) + 0.0722 * ch(Color.blue(c))
    }

    fun contrast(a: Int, b: Int): Double { val la = lum(a); val lb = lum(b); return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05) }
}
