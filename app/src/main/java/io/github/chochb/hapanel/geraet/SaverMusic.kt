package io.github.chochb.hapanel

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.TransitionDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * ab 3.3.6b9 (HP-149): Schoner-Ansicht „Musik läuft“ im Stil von HOMEii Music Flow – großes Cover, Hintergrund als
 * Farbverlauf aus dem Cover, Titel, Künstler, Album, Fortschritt und Tasten; Uhr und Wetter oben.
 * Liegt über Foto/Uhr des Schoners, solange eine Wiedergabe-Entität des Schoners „playing“ meldet.
 * Tasten: [Saver.targetAt] liefert "music:<taste>", die Berührung geht dann an die Ansicht statt den Schoner zu beenden.
 */
class SaverMusic(private val a: MainActivity, private val minDim: Float, land: Boolean) : FrameLayout(a) {
    var entity: String? = null; private set
    // ab 3.3.6rc4: deckender dunkler Grund – vorher schienen Foto und Kacheln durch, solange kein Bild geladen war.
    // ab 3.3.7b2: Verlauf aus der Cover-Farbe statt vergrößertem Cover (der Bild-Cache lieferte das scharfe große Cover → unruhig)
    private val bg = View(a).apply { setBackgroundColor(BG) }
    // ab 3.3.7b2: Hintergrund wahlweise das Schoner-Foto samt Wetteranimation/Glas darunter, abgedunkelt per Regler
    private val glass = View(a).apply { setBackgroundColor(Color.BLACK); visibility = GONE }
    private val cover = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    // ab 3.3.8b3: Coverwechsel blendet über – das alte Cover bleibt darunter stehen, bis das neue eingeblendet ist
    private val coverOld = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val coverBox = FrameLayout(a).apply { setBackgroundColor(0x33FFFFFF) }
    private lateinit var info: LinearLayout
    // ab 3.3.7b2: Schrift, Cover und Tasten größer (Uhr/Wetter waren am X2 kaum lesbar)
    private val title = text(minDim * 0.085f, Color.WHITE, bold = true)
    private val artist = text(minDim * 0.06f, 0xE6FFFFFF.toInt())
    private val album = text(minDim * 0.048f, 0xB3FFFFFF.toInt())
    private val app = text(minDim * 0.042f, 0x99FFFFFF.toInt())
    private val clock = text(minDim * 0.068f, Color.WHITE, bold = true)
    // ab 3.3.7b5: Wetter eigene Zeile, Uhr und Wetter je an eigener Position (music_clock_pos / music_weather_pos)
    private val weather = text(minDim * 0.052f, 0xE6FFFFFF.toInt())
    private val slots = HashMap<String, LinearLayout>()
    private var placed = ""
    private val pad = (minDim * 0.06f).toInt()
    private lateinit var box: LinearLayout
    private val land = land
    private val coverSize: Int
    // ab 3.4.1b3: Live-Badges oben im Schoner – Uhr/Wetter oben und der Inhalt weichen aus wie die Felder im normalen Schoner
    private var badges: android.graphics.Rect? = null
    // ab 3.4.10a1: Kreis „Am Display“ (Bildschirmfläche) – oben/unten wie die Badges, in der mittleren Reihe seitlich
    private var who: android.graphics.Rect? = null
    private var sideL = 0
    private var sideR = 0
    private var gap = 0
    private var padTop = 0
    private var inset = 0
    // ab 3.4.10a1 vor init deklariert (place() im init setzt sie; später deklariert hätte der Initialisierer sie wieder genullt)
    private var bottomInset = 0
    private var padBottom = 0
    private val avoidNow = Runnable { applyAvoid() }
    private val bar = View(a)
    private val barBg = FrameLayout(a)
    private val tPos = text(minDim * 0.04f, 0xB3FFFFFF.toInt())
    private val tDur = text(minDim * 0.04f, 0xB3FFFFFF.toInt())
    private val play = button(minDim * 0.2f, "mdi:play-circle")
    val buttons = listOf(button(minDim * 0.13f, "mdi:skip-previous") to "previous", play to "play_pause", button(minDim * 0.13f, "mdi:skip-next") to "next")
    private var pic: String? = null
    // ab 3.4.5 (HP-155): Pille „Quelle“ am Cover (Radiosender bzw. Playlist), Tippen öffnet Medien durchsuchen
    private val source = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = GONE
        val p = (minDim * 0.018f).toInt()
        setPadding(p * 2, p, p * 2, p)
        background = GradientDrawable().apply { cornerRadius = minDim; setColor(0x99000000.toInt()) }
    }
    private val sourceIcon = button(minDim * 0.04f, "mdi:radio")
    private val sourceText = text(minDim * 0.036f, Color.WHITE).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    // ab 3.4.5b7: Mini-Cover statt Pille (Bild des Senders/Albums), Position frei, optional auf dem Rand des Covers
    private val sourceImg = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = GONE; clipToOutline = true
        outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, minDim * 0.015f) } } }
    private var sourceImgUrl: String? = null
    private var sourcePos = "bottom_start"
    private var sourceEdge = false
    private var sourceCover = false
    /** ab 3.4.5b7: Lage und Art der Quelle am Cover (music_source_pos / music_source_edge / music_source_style). */
    fun sourceStyle(pos: String, edge: Boolean, style: String) {
        val p = pos.takeIf { it in POSITIONS } ?: "bottom_start"
        val c = style == "cover"
        if (p == sourcePos && edge == sourceEdge && c == sourceCover) return
        sourcePos = p; sourceEdge = edge; sourceCover = c; requestLayout()
    }
    /** ab 3.4.5 (HP-155): Unterkante der oberen Uhr-/Wetterzeile (Bildschirm-y, ohne Ausweichen), null = keine oben. */
    var onHeader: ((Int?) -> Unit)? = null
    private var lastHeader: Int? = -1
    private var pos = 0.0; private var posAt = 0L; private var dur = 0.0; private var playing = false

    init {
        addView(bg, LayoutParams(-1, -1))
        addView(glass, LayoutParams(-1, -1))
        // hochkant: Cover so groß, dass Text (bis 2 Zeilen Titel + Album/App) und Tasten darunter noch passen
        val dm = a.resources.displayMetrics
        val ratio = maxOf(dm.widthPixels, dm.heightPixels) / minDim
        coverSize = (minDim * (if (land) 0.68f else (ratio - 1.02f).coerceIn(0.45f, 0.78f))).toInt()
        coverBox.clipToOutline = true
        coverBox.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, minDim * 0.03f) }
        }
        coverBox.elevation = minDim * 0.02f
        coverBox.addView(coverOld, LayoutParams(-1, -1)); coverBox.addView(cover, LayoutParams(-1, -1))
        source.addView(sourceImg, LinearLayout.LayoutParams((minDim * 0.13f).toInt(), (minDim * 0.13f).toInt()))
        source.addView(sourceIcon); source.addView(sourceText, LinearLayout.LayoutParams(-2, -2).apply { marginStart = (minDim * 0.015f).toInt() })
        Probe.mark(source, "music.source")
        info = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = if (land) Gravity.START else Gravity.CENTER_HORIZONTAL }
        for (t in listOf(title, artist, album, app)) { t.maxLines = 2; t.ellipsize = android.text.TextUtils.TruncateAt.END; if (!land) t.gravity = Gravity.CENTER }
        Probe.mark(this, "music"); Probe.mark(title, "music.title"); Probe.mark(coverBox, "music.cover")
        Probe.mark(clock, "music.clock"); Probe.mark(weather, "music.weather")
        info.addView(title); info.addView(artist, lp(minDim * 0.01f)); info.addView(album, lp(minDim * 0.005f)); info.addView(app, lp(minDim * 0.005f))
        barBg.background = GradientDrawable().apply { cornerRadius = minDim; setColor(0x40FFFFFF) }
        bar.background = GradientDrawable().apply { cornerRadius = minDim; setColor(Color.WHITE) }
        barBg.addView(bar, LayoutParams(0, -1))
        info.addView(barBg, LinearLayout.LayoutParams(-1, (minDim * 0.014f).toInt().coerceAtLeast(4)).apply { topMargin = (minDim * 0.04f).toInt() })
        info.addView(LinearLayout(a).apply {
            addView(tPos, LinearLayout.LayoutParams(0, -2, 1f)); addView(tDur); tDur.gravity = Gravity.END
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (minDim * 0.01f).toInt() })
        info.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL or (if (land) Gravity.START else Gravity.CENTER_HORIZONTAL)
            buttons.forEachIndexed { i, (b, _) ->
                addView(b, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = (minDim * 0.08f).toInt() }) }
        }, (if (land) LinearLayout.LayoutParams(-2, -2) else LinearLayout.LayoutParams(-1, -2)).apply { topMargin = (minDim * 0.02f).toInt() })
        box = LinearLayout(a).apply {
            orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            // oben Platz für Uhr/Wetter
            setPadding(pad, pad + (minDim * 0.1f).toInt(), pad, pad)
            addView(coverBox, LinearLayout.LayoutParams(coverSize, coverSize))
            addView(info, if (land) LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = pad }
                else LinearLayout.LayoutParams(-1, -2).apply { topMargin = pad })
        }
        addView(box, LayoutParams(-1, -1))
        // ab 3.4.5b7: Quelle liegt über dem Cover (nicht darin), damit sie auch halb auf dem Rand stehen kann; Lage in onLayout
        source.elevation = minDim * 0.03f
        addView(source, LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        for (t in listOf(clock, weather)) { t.maxLines = 1; t.ellipsize = android.text.TextUtils.TruncateAt.END }
        for (k in POSITIONS) {
            val v = k.startsWith("top"); val h = k.substringAfter('_')
            val hg = when (h) { "start" -> Gravity.START; "end" -> Gravity.END; else -> Gravity.CENTER_HORIZONTAL }
            val slot = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = hg }
            slots[k] = slot
            addView(slot, LayoutParams(-2, -2, (if (v) Gravity.TOP else Gravity.BOTTOM) or hg).apply { setMargins(pad / 2, pad / 2, pad / 2, pad / 2) })
        }
        place("top_center", "top_center")
        isClickable = true
    }

    private fun lp(top: Float) = LinearLayout.LayoutParams(-2, -2).apply { topMargin = top.toInt() }

    private fun text(px: Float, color: Int, bold: Boolean = false) = TextView(a).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, px); setTextColor(color); includeFontPadding = false
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        setShadowLayer(px * 0.08f, 0f, px * 0.03f, 0x66000000)
    }

    private fun button(px: Float, icon: String) = TextView(a).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, px); setTextColor(Color.WHITE); typeface = Mdi.typeface
        text = Mdi.glyph(icon) ?: ""; includeFontPadding = false; gravity = Gravity.CENTER
    }

    /**
     * Hintergrund: [mode] "cover" = Farbverlauf aus dem Cover, "photo" = Foto/Wetteranimation des Schoners scheint durch,
     * [glassPct] 0–90 = Abdunkelung der Glasscheibe darüber.
     */
    fun background(mode: String, glassPct: Int, noCoverPhoto: Boolean = false, tintPct: Int = 0) {
        bgMode = mode; bgFallback = noCoverPhoto; bgTint = tintPct.coerceIn(0, 100)
        glass.alpha = glassPct.coerceIn(0, 90) / 100f
        applyBg()
    }

    // ab 3.3.7b5: „Ohne Cover: Schoner-Foto“ – kein (ladbares) Cover → Foto/Wetter hinter Glas statt dunklem Grund
    private var bgMode = "cover"; private var bgFallback = false; private var coverOk = false
    // ab 3.3.8b3: beim Foto-Hintergrund zusätzlich der Cover-Farbverlauf darüber, Deckkraft 0–100 % (music_photo_tint)
    private var bgTint = 0
    /** ab 3.4.1b6: Hintergrund deckt alles darunter ab (Wetteranimation des Schoners muss dann nicht laufen). */
    val opaque: Boolean get() = isShown && bg.visibility == VISIBLE && bg.alpha >= 0.99f
    private fun applyBg() {
        val photo = bgMode == "photo" || (bgFallback && !coverOk)
        val tinted = photo && coverOk && bgTint > 0
        bg.visibility = if (!photo || tinted) VISIBLE else GONE
        bg.alpha = if (photo) bgTint / 100f else 1f
        glass.visibility = if (photo) VISIBLE else GONE
    }

    /**
     * ab 3.3.7b5: Uhr und Wetter je an eine der sechs Positionen (oben/unten × links/mitte/rechts); gleiche Position =
     * untereinander (Uhr zuerst). Oben/unten bekommt der Inhalt Abstand, damit das Cover nichts verdeckt.
     */
    fun place(clockPos: String, weatherPos: String) {
        val c = clockPos.takeIf { it in POSITIONS } ?: "top_center"
        val w = weatherPos.takeIf { it in POSITIONS } ?: c
        if ("$c|$w" == placed) return
        placed = "$c|$w"
        for (t in listOf(clock, weather)) (t.parent as? android.view.ViewGroup)?.removeView(t)
        slots[c]?.addView(clock)
        slots[w]?.addView(weather, LinearLayout.LayoutParams(-2, -2).apply { if (w == c) topMargin = (minDim * 0.008f).toInt() })
        for (t in listOf(clock, weather)) t.gravity = (t.parent as LinearLayout).gravity
        val top = c.startsWith("top") || w.startsWith("top")
        val bottom = c.startsWith("bottom") || w.startsWith("bottom")
        val same = c == w
        val room = (minDim * (if (same) 0.15f else 0.1f)).toInt()
        padTop = pad + (if (top) room else 0)
        padBottom = pad + (if (bottom) room else 0)
        box.setPadding(maxOf(pad, sideL), maxOf(padTop, inset), maxOf(pad, sideR), maxOf(padBottom, bottomInset))
    }

    /**
     * ab 3.4.1b3: Live-Badges (Bildschirmfläche, null = keine) verdecken Uhr/Wetter oder Cover nicht mehr: verdeckte Felder
     * oben gleiten unter die Badges, der Inhalt bekommt oben Abstand und das Cover wird bei Bedarf kleiner (wie im Schoner).
     */
    fun avoid(b: android.graphics.Rect?, gapPx: Int) {
        badges = b; gap = gapPx
        removeCallbacks(avoidNow); post(avoidNow)
    }

    /** ab 3.4.10a1: Kreis „Am Display“ verdeckt Uhr, Wetter und Inhalt nicht (gleiches Ausweichen wie bei den Badges). */
    fun avoidWho(r: android.graphics.Rect?) {
        if (r == who) return
        who = r
        removeCallbacks(avoidNow); post(avoidNow)
    }

    private fun avoiding() = badges != null || who != null || inset != 0 || bottomInset != 0 || sideL != 0 || sideR != 0

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        placeSource()
        if (changed && avoiding()) { removeCallbacks(avoidNow); post(avoidNow) }
        reportHeader()
    }

    /** ab 3.4.5b7: Quelle an [sourcePos] des Covers – innen mit Abstand oder mittig auf dem oberen/unteren Rand. */
    private fun placeSource() {
        if (source.visibility != VISIBLE) return
        if (coverBox.visibility != VISIBLE || coverBox.width == 0) { source.alpha = 0f; return }
        source.alpha = 1f
        val m = minDim * 0.02f
        val cl = box.left + coverBox.left + coverBox.translationX; val ct = box.top + coverBox.top + coverBox.translationY
        val cw = coverBox.width.toFloat(); val ch = coverBox.height.toFloat()
        val sw = source.width.toFloat(); val sh = source.height.toFloat()
        val x = when { sourcePos.endsWith("start") -> cl + m; sourcePos.endsWith("end") -> cl + cw - sw - m; else -> cl + (cw - sw) / 2 }
        val top = sourcePos.startsWith("top")
        val y = if (sourceEdge) (if (top) ct - sh / 2 else ct + ch - sh / 2) else (if (top) ct + m else ct + ch - sh - m)
        source.translationX = x; source.translationY = y
    }

    /** Unterkante der Uhr-/Wetterzeile oben melden (nur bei Änderung), für „Badges unter der Uhr“. */
    private fun reportHeader() {
        val cb = onHeader ?: return
        val loc = IntArray(2)
        var hb: Int? = null
        for ((k, slot) in slots) if (k.startsWith("top") && slot.childCount > 0 && slot.height > 0 && (0 until slot.childCount).any { slot.getChildAt(it).visibility == VISIBLE }) {
            slot.getLocationOnScreen(loc)
            hb = maxOf(hb ?: 0, loc[1] - slot.translationY.toInt() + slot.height)
        }
        if (hb == lastHeader) return
        lastHeader = hb
        post { cb(hb) }
    }

    /**
     * ab 3.4.10a1: Hindernisse sind die Live-Badges und der Kreis „Am Display“. Oben: verdeckte Felder gleiten darunter, der
     * Inhalt bekommt oben Abstand. Unten: verdeckte Felder rücken hoch, der Inhalt bekommt unten Abstand (HP-155).
     * Mittlere Reihe (nur der Kreis): der Inhalt bekommt seitlich Abstand. Einmal verschoben bleibt der Inhalt, bis das
     * Hindernis weg ist.
     */
    private fun applyAvoid() {
        if (!isAttachedToWindow || width == 0) return
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val myLeft = loc[0]; val myTop = loc[1]; val myBottom = myTop + height
        val tops = ArrayList<android.graphics.Rect>(); val bottoms = ArrayList<android.graphics.Rect>(); val sides = ArrayList<android.graphics.Rect>()
        badges?.let { if (it.top > myTop + height / 2) bottoms.add(it) else tops.add(it) }
        who?.let { val cy = it.centerY() - myTop; when { cy < height / 3 -> tops.add(it); cy > height * 2 / 3 -> bottoms.add(it); else -> sides.add(it) } }
        val ease = android.view.animation.DecelerateInterpolator()
        // oben
        var limit = tops.maxOfOrNull { it.bottom } ?: Int.MIN_VALUE
        val movedTop = ArrayList<android.graphics.Rect>()
        for ((k, slot) in slots) {
            if (!k.startsWith("top")) continue
            var dy = 0
            if (slot.childCount > 0 && slot.width > 0) {
                slot.getLocationOnScreen(loc)
                val top = loc[1] - slot.translationY.toInt()
                val x = loc[0] - slot.translationX.toInt()
                for (b in tops) if (x < b.right && x + slot.width > b.left && top < b.bottom + gap && top + slot.height > b.top)
                    dy = maxOf(dy, b.bottom + gap - top)
                if (dy > 0) { limit = maxOf(limit, top + slot.height + dy); movedTop.add(android.graphics.Rect(x, top + dy, x + slot.width, top + slot.height + dy)) }
            }
            if (Math.abs(slot.translationY - dy) >= 1f) slot.animate().translationY(dy.toFloat()).setDuration(260).setInterpolator(ease).start()
        }
        // unten
        var limitB = bottoms.minOfOrNull { it.top } ?: Int.MAX_VALUE
        val movedBottom = ArrayList<android.graphics.Rect>()
        for ((k, slot) in slots) {
            if (!k.startsWith("bottom")) continue
            var dy = 0
            if (slot.childCount > 0 && slot.width > 0) {
                slot.getLocationOnScreen(loc)
                val top = loc[1] - slot.translationY.toInt()
                val x = loc[0] - slot.translationX.toInt()
                for (b in bottoms) if (x < b.right && x + slot.width > b.left && top + slot.height > b.top - gap && top < b.bottom)
                    dy = minOf(dy, b.top - gap - (top + slot.height))
                if (dy < 0) { limitB = minOf(limitB, top + dy); movedBottom.add(android.graphics.Rect(x, top + dy, x + slot.width, top + slot.height + dy)) }
            }
            if (Math.abs(slot.translationY - dy) >= 1f) slot.animate().translationY(dy.toFloat()).setDuration(260).setInterpolator(ease).start()
        }
        // Inhalt (Cover + Text/Tasten): nur ausweichen, wenn er verdeckt würde
        val c = android.graphics.Rect(); val q = android.graphics.Rect()
        for (v in listOf(coverBox, info)) if (v.visibility == VISIBLE && v.width > 0) {
            v.getLocationOnScreen(loc); q.set(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height); c.union(q)
        }
        fun across(list: List<android.graphics.Rect>) = !c.isEmpty && list.any { c.left < it.right && c.right > it.left }
        var want = 0
        if (tops.isNotEmpty()) {
            val need = limit + gap - myTop
            if (need > padTop && ((across(tops + movedTop) && c.top < limit + gap) || inset > 0)) want = need
        }
        var wantB = 0
        if (bottoms.isNotEmpty()) {
            val need = myBottom - limitB + gap
            // Badges unten: wie bisher immer Abstand; der Kreis nur, wenn er den Inhalt verdecken würde
            val hit = bottoms.any { it === badges } || (across(bottoms + movedBottom) && c.bottom > limitB - gap)
            if (need > padBottom && (hit || bottomInset > 0)) wantB = need
        }
        var sl = 0; var sr = 0
        for (b in sides) if (b.centerX() < myLeft + width / 2) sl = maxOf(sl, b.right + gap - myLeft) else sr = maxOf(sr, myLeft + width - b.left + gap)
        if (want != inset || wantB != bottomInset || sl != sideL || sr != sideR) {
            inset = want; bottomInset = wantB; sideL = sl; sideR = sr
            box.setPadding(maxOf(pad, sideL), maxOf(padTop, inset), maxOf(pad, sideR), maxOf(padBottom, bottomInset))
        }
    }

    /** ab 3.4.1b3: rückt der Inhalt unter die Badges und passt nicht mehr, wird das Cover kleiner statt unten abgeschnitten. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val lp = coverBox.layoutParams
        if (lp.width != coverSize) { lp.width = coverSize; lp.height = coverSize }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if ((inset <= 0 && bottomInset <= 0) || coverBox.visibility == GONE) return
        val used = if (land) maxOf(coverBox.measuredHeight, info.measuredHeight)
            else coverBox.measuredHeight + info.measuredHeight + (info.layoutParams as LinearLayout.LayoutParams).topMargin
        val over = used + box.paddingTop + box.paddingBottom - box.measuredHeight
        if (over <= 0) return
        val s = (coverSize - over).coerceAtLeast(coverSize / 2)
        lp.width = s; lp.height = s
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** Uhrzeit und Wetterzeile (fertige Texte vom Schoner); leeres Wetter blendet die Zeile aus. */
    fun header(time: CharSequence, weatherLine: CharSequence?) {
        clock.put(time)
        weather.put(weatherLine ?: "")
        weather.visibility = if (weatherLine.isNullOrEmpty()) GONE else VISIBLE
    }

    /**
     * ab 3.3.6rc4: [content] wie die Schoner-Karte „Wiedergabe“ (title, artist, album, app), [showCover] = Cover anzeigen.
     * Ohne Cover bleibt der dunkle Grund, Text und Tasten stehen allein in der Mitte.
     */
    fun bind(id: String, st: EntityState, content: Set<String>, showCover: Boolean, showSource: Boolean = false, onAction: (String, String) -> Unit) {
        if (id != entity) { entity = id; pic = null; for ((b, k) in buttons) b.setOnClickListener { onAction(id, k) } }
        val at = st.attrs
        fun attr(k: String) = at.optString(k).takeIf { it != "null" } ?: ""
        title.put(if ("title" in content) attr("media_title").ifEmpty { at.optString("friendly_name", id) } else "")
        artist.put(if ("artist" in content) attr("media_artist") else "")
        album.put(if ("album" in content) attr("media_album_name") else "")
        app.put(if ("app" in content) attr("app_name").ifEmpty { attr("source") } else "")
        for (t in listOf(title, artist, album, app)) t.visibility = if (t.text.isNullOrEmpty()) GONE else VISIBLE
        // ab 3.4.5 (HP-155): Quelle (Radiosender/Playlist) als Pille am Cover
        val pl = if (showSource) playlistOf(id, at) else null
        val src = if (showSource) sourceOf(at, albumKnown(id, at), pl?.title?.takeIf { it.isNotEmpty() }, pl?.type == "album") else null
        // ab 3.4.5b8: Mini-Cover nur bei Radio/Playlist und nur, wenn sein Bild ein anderes ist als das Titelbild – sonst Badge
        val img = if (sourceCover && src != null) miniCover(src.first, queueImage(id, at), at.optString("entity_picture")) else null
        if (src == null) source.visibility = GONE else {
            val was = source.visibility == VISIBLE
            source.visibility = VISIBLE; sourceText.put(src.second); sourceIcon.put(Mdi.glyph(src.first) ?: "")
            // Mini-Cover: nur Bild, ohne Bild bleibt die Pille
            val asImg = img != null
            sourceImg.visibility = if (asImg) VISIBLE else GONE
            sourceIcon.visibility = if (asImg) GONE else VISIBLE; sourceText.visibility = if (asImg) GONE else VISIBLE
            val p = (minDim * 0.018f).toInt()
            if (asImg) source.setPadding(p / 2, p / 2, p / 2, p / 2) else source.setPadding(p * 2, p, p * 2, p)
            (source.background as? GradientDrawable)?.cornerRadius = if (asImg) minDim * 0.022f else minDim
            if (asImg && img != sourceImgUrl) { sourceImgUrl = img; Images.load(img, sourceImg, (minDim * 0.13f).toInt()) }
            if (!was) post { placeSource() }
        }
        playing = st.state == "playing"
        play.put(Mdi.glyph(if (playing) "mdi:pause-circle" else "mdi:play-circle") ?: "")
        dur = at.optDouble("media_duration", 0.0).takeIf { !it.isNaN() } ?: 0.0
        pos = at.optDouble("media_position", 0.0).takeIf { !it.isNaN() } ?: 0.0
        posAt = WeatherMoreInfo.parseIso(at.optString("media_position_updated_at"))?.time ?: 0L
        val p = if (!showCover) null else (at.optString("entity_picture_local").ifEmpty { at.optString("entity_picture") }).takeIf { it.isNotEmpty() && it != "null" }
        // ab 3.3.6rc4: ohne Bild keine leere Cover-Fläche
        coverBox.visibility = if (p != null) VISIBLE else GONE
        if (p != pic) {
            // auch beim Wechsel des Players (pic wurde dann zurückgesetzt) überblenden, solange ein Cover zu sehen war
            val had = cover.drawable != null
            pic = p
            if (p == null) { coverOk = false; applyBg(); cover.setImageDrawable(null); coverOld.setImageDrawable(null); fadeBg(ColorDrawable(BG)) }
            else {
                // altes Cover bleibt sichtbar (coverOld), das neue blendet nach dem Laden darüber ein
                cover.animate().cancel()
                if (had) { coverOld.setImageDrawable(cover.drawable); cover.alpha = 0f } else coverOld.setImageDrawable(null)
                Images.load(p, cover, coverBox.layoutParams.width.coerceAtLeast(128)) { ok ->
                    if (pic != p) return@load
                    val was = coverOk
                    coverOk = ok
                    if (ok) tint() else if (was) fadeBg(ColorDrawable(BG))
                    applyBg()
                    if (had) cover.animate().alpha(1f).setDuration(FADE_MS).withEndAction { if (pic == p) coverOld.setImageDrawable(null) }.start()
                    else cover.alpha = 1f
                }
            }
        }
        tick()
        // ab 3.4.1b3: Cover/Text können sich geändert haben – Ausweichen neu prüfen
        if (avoiding()) { removeCallbacks(avoidNow); post(avoidNow) }
    }

    /** Hintergrund: ruhiger Verlauf aus der mittleren Cover-Farbe (abgedunkelt) nach fast Schwarz. */
    private fun tint() {
        val bmp = (cover.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return
        val c = try { android.graphics.Bitmap.createScaledBitmap(bmp, 1, 1, true).getPixel(0, 0) } catch (e: Exception) { return }
        val hsv = FloatArray(3); Color.colorToHSV(c, hsv)
        hsv[1] = (hsv[1] * 1.1f).coerceAtMost(0.8f); hsv[2] = hsv[2].coerceIn(0.25f, 0.42f)
        val top = Color.HSVToColor(hsv)
        hsv[2] = 0.08f
        fadeBg(GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, Color.HSVToColor(hsv))))
    }

    /** ab 3.3.8b3: Hintergrund weich vom alten zum neuen Verlauf überblenden statt schlagartig. */
    private fun fadeBg(next: android.graphics.drawable.Drawable) {
        val old = (bg.background as? TransitionDrawable)?.getDrawable(1) ?: bg.background
        if (old == null || !bg.isShown) { bg.background = next; return }
        val t = TransitionDrawable(arrayOf(old, next)).apply { isCrossFadeEnabled = true }
        bg.background = t
        t.startTransition(FADE_MS.toInt())
    }

    /** Fortschritt je Sekunde (vom Schoner-Takt). */
    fun tick() {
        val now = System.currentTimeMillis()
        val cur = HomeiiFlow.position(pos, posAt, playing, now, dur)
        tPos.put(if (dur > 0 || cur > 0) HomeiiFlow.time(cur) else "")
        tDur.put(if (dur > 0) HomeiiFlow.time(dur) else "")
        barBg.visibility = if (dur > 0) VISIBLE else INVISIBLE
        val w = barBg.width
        if (w > 0) {
            val bw = if (dur > 0) (w * (cur / dur)).toInt().coerceIn(0, w) else 0
            val lp = bar.layoutParams as LayoutParams
            if (lp.width != bw) { lp.width = bw; bar.layoutParams = lp }
        }
    }

    /**
     * ab 3.4.1b4: Text nur bei Änderung setzen. setText löst auch bei gleichem Text ein neues Layout aus; bind() kommt bei
     * jedem Zustands-Update (z. B. media_position) und tick() jede Sekunde – der Musik-Schoner baute so laufend neu.
     */
    private fun TextView.put(v: CharSequence) { if (text.toString() != v.toString()) text = v }

    /**
     * ab 3.3.8b3: Tippen auf Cover oder Titel/Künstler/Album/App öffnet wie die Medienzeile des Schoners das Pop-up
     * der Wiedergabe-Entität (Einstellung „Tippen auf Musik“); null = außerhalb, dann bleibt es beim Schoner-Verhalten.
     */
    fun entityAt(x: Float, y: Float): String? {
        val id = entity ?: return null
        val loc = IntArray(2)
        fun hit(v: View): Boolean {
            if (!v.isShown || v.width == 0) return false
            v.getLocationOnScreen(loc)
            return x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height
        }
        return id.takeIf { hit(coverBox) || listOf(title, artist, album, app).any { hit(it) } }
    }

    /** ab 3.4.5 (HP-155): Pille „Quelle“ unter (x, y) → Wiedergabe-Entität, sonst null. */
    fun sourceAt(x: Float, y: Float): String? {
        if (!source.isShown || source.width == 0) return null
        val loc = IntArray(2)
        source.getLocationOnScreen(loc)
        return entity.takeIf { x >= loc[0] && x <= loc[0] + source.width && y >= loc[1] && y <= loc[1] + source.height }
    }

    /** Bildschirmfläche der Taste unter (x, y) oder null. */
    fun buttonAt(x: Float, y: Float): String? {
        val loc = IntArray(2)
        for ((b, k) in buttons) {
            if (!b.isShown) continue
            b.getLocationOnScreen(loc)
            if (x >= loc[0] && x <= loc[0] + b.width && y >= loc[1] && y <= loc[1] + b.height) return k
        }
        return null
    }

    /** Wohin „Medien durchsuchen“ beim Tippen auf die Pille springt: Ebene (media_content_id, -type) und optional ein Eintrag darin (Titel), der gleich geöffnet wird. */
    /** ab 3.4.5b7: Warteschlange des laufenden Titels/Senders (music_assistant.get_queue). */
    data class QueueInfo(val album: Boolean, val albumUri: String?, val image: String?, val current: String?, val next: String?, val queueId: String? = null, val items: Int = 0)
    /** ab 3.4.5b7: Herkunft der Warteschlange (Playlist oder Album aus Music Assistant). */
    data class PlaylistHit(val id: String, val type: String, val title: String, val thumb: String?, val tracks: List<String>)
    data class BrowseStart(val id: String, val type: String, val open: String? = null, val artist: String? = null, val find: String? = null, val next: String? = null)

    companion object {
        /** ab 3.3.8b2: läuft eine der [apps] (Groß-/Kleinschreibung egal) laut app_name, source oder app_id? Leer = ja. */
        fun appMatches(apps: List<String>, attrs: JSONObject): Boolean {
            val want = apps.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            if (want.isEmpty()) return true
            val have = listOf("app_name", "source", "app_id").map { attrs.optString(it).trim().lowercase() }.filter { it.isNotEmpty() && it != "null" }
            return have.any { it in want }
        }
        /**
         * Music Assistant media_content_id: Schema vor :// (library, spotify, spotify--InstanzId, …).
         * Provider-Instanz-IDs enthalten Bindestriche, Ziffern und Großbuchstaben – früher nur [a-z_]+.
         */
        private fun massUri(cid: String, path: String = "") =
            Regex("^[A-Za-z0-9_-]+://" + path).containsMatchIn(cid)

        /** ab 3.4.5 (HP-155): Quelle der Wiedergabe – Radiosender (media_channel) oder Playlist (media_playlist), sonst null. */
        fun sourceOf(at: JSONObject, album: Boolean? = null, playlist: String? = null, playlistIsAlbum: Boolean = false): Pair<String, String>? {
            fun attr(k: String) = at.optString(k).trim().takeIf { it.isNotEmpty() && it != "null" }
            attr("media_channel")?.let { return "mdi:radio" to it }
            attr("media_playlist")?.let { return "mdi:playlist-music" to it }
            // ab 3.4.5b2: Music Assistant setzt kein media_channel – Radiosender stehen als library://radio/… bzw. …://radio/…, der Sendername in media_album_name
            val cid = attr("media_content_id").orEmpty()
            if (massUri(cid, "radio/")) (attr("media_album_name") ?: attr("media_artist"))?.let { return "mdi:radio" to it }
            // ab 3.4.5b5: Music-Assistant-Titel – ab b7 entscheidet die Warteschlange ([album]): Album → Album-Pille, erkannte
            // Playlist ([playlist]) → ihr Name, sonst (Playlist noch nicht gesucht, Mix) „Playlists“. Solange unbekannt (null) keine Pille.
            if (massUri(cid, "track/")) return when {
                playlist != null -> (if (playlistIsAlbum) "mdi:album" else "mdi:playlist-music") to playlist
                album == null -> null
                album -> attr("media_album_name")?.let { "mdi:album" to it } ?: ("mdi:playlist-music" to I18n.s(R.string.source_playlists))
                else -> "mdi:playlist-music" to I18n.s(R.string.source_playlists)
            }
            return null
        }

        /** Passt ein Eintrag der Albenliste (Music Assistant: „Künstler - Album“) zum gesuchten Album? */
        fun matchesAlbum(title: String, album: String, artist: String?): Boolean {
            val t = title.trim()
            return t.equals(album, true) || (artist != null && t.equals("$artist - $album", true)) || t.endsWith(" - $album", true)
        }

        /** Titel wie Music Assistant ihn in Listen und der Warteschlange nennt: „Künstler - Titel“. */
        fun trackName(at: JSONObject?): String? {
            at ?: return null
            fun attr(k: String) = at.optString(k).trim().takeIf { it.isNotEmpty() && it != "null" }
            val t = attr("media_title") ?: return null
            return attr("media_artist")?.let { "$it - $t" } ?: t
        }

        /** ab 3.4.5b5: Music Assistant – Radio → Radiosender, Playlist → die Playlist bzw. Playlists, Album → das Album; sonst null (Wurzel). */
        fun browseStart(at: JSONObject?, q: QueueInfo? = null, pl: PlaylistHit? = null): BrowseStart? {
            at ?: return null
            fun attr(k: String) = at.optString(k).trim().takeIf { it.isNotEmpty() && it != "null" }
            val cid = attr("media_content_id").orEmpty()
            if (!massUri(cid) && attr("app_id") != "music_assistant") return null
            val track = massUri(cid, "track/")
            return when {
                massUri(cid, "radio/") -> BrowseStart("radio", "music_assistant")
                massUri(cid, "playlist/") || attr("media_playlist") != null -> BrowseStart("playlists", "playlist")
                // ab 3.4.5b7: Album direkt über seine ID aus der Warteschlange (vorher Suche nach Namen in allen Alben)
                track && pl != null -> BrowseStart(pl.id, pl.type)   // Herkunft von Music Assistant
                track && q?.album == true && q.albumUri != null -> BrowseStart(q.albumUri, "album")
                track && q?.album == true && attr("media_album_name") != null -> BrowseStart("albums", "album", attr("media_album_name"), attr("media_artist"))
                // Titel aus einer Playlist (HA meldet sie nicht): Playlists öffnen, die laufende über die Herkunft (HOMEii Flow Engine) suchen
                track -> BrowseStart("playlists", "playlist", find = q?.current ?: trackName(at), next = q?.next)
                else -> null
            }
        }


        /** Läuft ein ganzes Album? Nächster Titel aus demselben Album → Album, sonst Playlist/nicht erkennbar. */
        fun isAlbumQueue(q: JSONObject?): Boolean {
            fun albumUri(k: String) = q?.optJSONObject(k)?.optJSONObject("media_item")?.optJSONObject("album")?.optString("uri").orEmpty()
            val cur = albumUri("current_item")
            return cur.isNotEmpty() && cur == albumUri("next_item")
        }
        /**
         * Bild für das Mini-Cover aus der Warteschlange: nur der Radiosender selbst. ab 3.4.5b9 kein Albumbild mehr für Titel –
         * das wäre unter „Playlists“ das falsche Bild; Playlist-Bilder kommen aus der Herkunft (HOMEii Flow Engine).
         */
        fun queueImageOf(q: JSONObject?): String? {
            val mi = q?.optJSONObject("current_item")?.optJSONObject("media_item") ?: return null
            return if (mi.optString("media_type") == "radio") mi.optString("image").takeIf { it.isNotEmpty() && it != "null" } else null
        }
        fun queueInfoOf(q: JSONObject?): QueueInfo {
            fun name(k: String) = q?.optJSONObject(k)?.optString("name")?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
            val uri = q?.optJSONObject("current_item")?.optJSONObject("media_item")?.optJSONObject("album")?.optString("uri")?.takeIf { it.isNotEmpty() && it != "null" }
            return QueueInfo(isAlbumQueue(q), uri, queueImageOf(q), name("current_item"), name("next_item"), q?.optString("queue_id")?.takeIf { it.isNotEmpty() }, q?.optInt("items", 0) ?: 0)
        }
        private val queues = java.util.concurrent.ConcurrentHashMap<String, QueueInfo>()        // "Player|ID" → Warteschlange
        private val queuePending = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
        /** Titel oder Radiosender von Music Assistant – dafür lohnt die Warteschlange. */
        private fun queueKey(eid: String, at: JSONObject?): String? {
            val cid = at?.optString("media_content_id").orEmpty()
            return if (massUri(cid, "(track|radio)/")) "$eid|$cid" else null
        }
        fun queueInfo(eid: String, at: JSONObject?): QueueInfo? = queueKey(eid, at)?.let { queues[it] }
        /** Bekanntes Ergebnis der Warteschlange für den laufenden Titel (Album ja/nein), sonst null. */
        fun albumKnown(eid: String, at: JSONObject?): Boolean? =
            if (massUri(at?.optString("media_content_id").orEmpty(), "track/")) queueInfo(eid, at)?.album else null
        /**
         * ab 3.4.5b7: Herkunft der Warteschlange (Playlist/Album, aus dem sie gestartet wurde). Music Assistant kennt sie
         * (QueueItem.origin.container), HA gibt sie nicht weiter – die HOMEii Flow Engine schon (homeii_flow/queue/get).
         * Gilt, solange Warteschlange und Anzahl der Titel gleich bleiben. ab 3.4.12b5 auch „keine Herkunft“ (hit null),
         * damit große Warteschlangen nicht bei jedem Titelwechsel neu geholt werden.
         */
        private data class Origin(val queueId: String?, val items: Int, val hit: PlaylistHit?)
        private val origins = java.util.concurrent.ConcurrentHashMap<String, Origin>()
        @Volatile private var engineMissing = false
        /** Herkunft aus der Antwort von homeii_flow/queue/get (current_item.origin.container), nur Playlist/Album. */
        fun originOf(r: JSONObject?): PlaylistHit? {
            val q = r?.optJSONObject("normalized") ?: r
            val c = q?.optJSONObject("current_item")?.optJSONObject("origin")?.optJSONObject("container") ?: return null
            val type = c.optString("media_type")
            val uri = c.optString("uri").takeIf { it.isNotEmpty() && it != "null" } ?: return null
            if (type != "playlist" && type != "album") return null
            val img = c.optString("homeii_artwork_url").ifEmpty { c.optJSONObject("image")?.optString("homeii_artwork_url").orEmpty() }.takeIf { it.isNotEmpty() && it != "null" }
            return PlaylistHit(uri, type, c.optString("name").trim(), img, emptyList())
        }
        /** Bekannte Herkunft für den laufenden Titel (gleiche Warteschlange), sonst null. */
        fun originKnown(eid: String, at: JSONObject?): PlaylistHit? {
            val o = origins[eid] ?: return null
            val q = queueInfo(eid, at) ?: return null
            return o.hit?.takeIf { o.queueId == q.queueId && o.items == q.items }
        }
        /** Fragt die HOMEii Flow Engine nach der Herkunft; ohne Engine einmal merken und nicht wieder fragen. */
        fun fetchOrigin(c: HaClient?, eid: String, at: JSONObject?, done: (PlaylistHit?) -> Unit) {
            if (c == null || !c.ready || engineMissing) { done(null); return }
            val q = queueInfo(eid, at)
            c.request(JSONObject().put("type", "homeii_flow/queue/get").put("entity_id", eid)) { ok, msg ->
                if (!ok) { if (msg.optJSONObject("error")?.optString("code") == "unknown_command") engineMissing = true; done(null); return@request }
                val hit = originOf(msg.optJSONObject("result"))
                if (hit != null || q?.queueId != null) origins[eid] = Origin(q?.queueId, q?.items ?: 0, hit)
                done(hit)
            }
        }
        /** Herkunft (Playlist/Album) des laufenden Titels, wenn bekannt. */
        fun playlistOf(eid: String, at: JSONObject?): PlaylistHit? = originKnown(eid, at)
        /**
         * ab 3.4.5b8: Bild für das Mini-Cover oder null (dann Badge). Alben nie – ihr Bild ist fast immer das Titelbild.
         * Radio/Playlist nur, wenn [img] nicht dasselbe Bild ist wie das Titelbild [cover].
         */
        fun miniCover(icon: String, img: String?, cover: String?): String? =
            img?.takeIf { it.isNotEmpty() && it != "null" && icon != "mdi:album" && !sameImage(it, cover) }
        /** Gleiches Bild? Adresse ohne Abfrageteil (Größe/Format), bei Music Assistant der Schlüssel im imageproxy. */
        fun sameImage(a: String?, b: String?): Boolean {
            fun key(u: String?): String? {
                val s = u?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
                Regex("/imageproxy/([^/?#]+)").find(s)?.let { return "mass:" + it.groupValues[1] }
                return s.substringBefore('#').substringBefore('?').substringAfter("://").substringAfter('/', s)
            }
            val ka = key(a) ?: return false
            return ka == key(b)
        }
        /** Bild für das Mini-Cover: gefundene Playlist, sonst Sender/Album aus der Warteschlange. */
        fun queueImage(eid: String, at: JSONObject?): String? = playlistOf(eid, at)?.thumb ?: queueInfo(eid, at)?.image
        /**
         * Bis zu so vielen Titeln holt die App die Herkunft (ganze Queue von der HOMEii Flow Engine) vorab, einmal je
         * Warteschlange. ab 3.4.12b5 500 statt 100: Playlists mit 150 Titeln zeigten sonst nur das Badge „Playlists“
         * statt des Mini-Covers, bis man darauf tippte.
         */
        const val ORIGIN_PREFETCH_MAX = 500
        /** Herkunft vorab holen? Nur bei Titeln, passender Größe und neuer/geänderter Warteschlange. */
        fun needsOrigin(isTrack: Boolean, items: Int, queueId: String?, knownQueueId: String?, knownItems: Int?): Boolean =
            isTrack && items in 1..ORIGIN_PREFETCH_MAX && (knownItems == null || knownQueueId != queueId || knownItems != items)
        /** Fragt die Warteschlange einmal je Titel/Sender ab; [done] läuft nach der Antwort (Pille neu zeichnen). */
        fun checkQueue(c: HaClient?, eid: String, at: JSONObject?, done: () -> Unit) {
            val key = queueKey(eid, at) ?: return
            if (c == null || !c.ready || queues.containsKey(key) || !queuePending.add(key)) return
            c.request(JSONObject().put("type", "call_service").put("domain", "music_assistant").put("service", "get_queue")
                .put("service_data", JSONObject()).put("target", JSONObject().put("entity_id", eid)).put("return_response", true)) { ok, msg ->
                queuePending.remove(key)
                if (queues.size > 64) queues.clear()
                val info = if (ok) queueInfoOf(msg.optJSONObject("result")?.optJSONObject("response")?.optJSONObject(eid)) else QueueInfo(false, null, null, null, null)
                queues[key] = info
                // Herkunft (Playlist/Album) von der HOMEii Flow Engine – sie liefert alle Titel mit, daher nur bis ORIGIN_PREFETCH_MAX
                // vorab (einmal je Warteschlange); größere erst beim Tippen. Neue Warteschlange oder andere Anzahl → neu fragen.
                val o = origins[eid]
                if (needsOrigin(massUri(at?.optString("media_content_id").orEmpty(), "track/"), info.items, info.queueId, o?.queueId, o?.items))
                    fetchOrigin(c, eid, at) { done() } else done()
            }
        }
        val POSITIONS = listOf("top_start", "top_center", "top_end", "bottom_start", "bottom_center", "bottom_end")
        private const val BG = 0xFF181818.toInt()
        private const val FADE_MS = 700L
        fun service(key: String) = when (key) { "previous" -> "media_player.media_previous_track"; "next" -> "media_player.media_next_track"; else -> "media_player.media_play_pause" }
    }
}
