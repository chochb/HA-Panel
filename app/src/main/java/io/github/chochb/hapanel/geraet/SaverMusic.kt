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
    private var gap = 0
    private var padTop = 0
    private var inset = 0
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
        source.addView(sourceIcon); source.addView(sourceText, LinearLayout.LayoutParams(-2, -2).apply { marginStart = (minDim * 0.015f).toInt() })
        coverBox.addView(source, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { val m = (minDim * 0.02f).toInt(); setMargins(m, m, m, m) })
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
        box.setPadding(pad, maxOf(padTop, inset), pad, maxOf(padBottom, bottomInset))
    }

    /**
     * ab 3.4.1b3: Live-Badges (Bildschirmfläche, null = keine) verdecken Uhr/Wetter oder Cover nicht mehr: verdeckte Felder
     * oben gleiten unter die Badges, der Inhalt bekommt oben Abstand und das Cover wird bei Bedarf kleiner (wie im Schoner).
     */
    fun avoid(b: android.graphics.Rect?, gapPx: Int) {
        badges = b; gap = gapPx
        removeCallbacks(avoidNow); post(avoidNow)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed && (badges != null || inset != 0)) { removeCallbacks(avoidNow); post(avoidNow) }
        reportHeader()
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

    private fun applyAvoid() {
        if (!isAttachedToWindow || width == 0) return
        val b = badges
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val myTop = loc[1]
        // ab 3.4.5 (HP-155): Badges am unteren Rand – untere Uhr/Wetter rücken hoch, der Inhalt bekommt unten Abstand
        if (b != null && b.top > myTop + height / 2) { avoidBottom(b, loc[1] + height); return }
        if (bottomInset != 0) { bottomInset = 0; box.setPadding(box.paddingLeft, box.paddingTop, pad, padBottom) }
        for ((k, slot) in slots) if (k.startsWith("bottom") && slot.translationY != 0f) slot.animate().translationY(0f).setDuration(260).start()
        var limit = b?.bottom ?: Int.MIN_VALUE
        for ((k, slot) in slots) {
            if (!k.startsWith("top")) continue
            var dy = 0f
            if (b != null && slot.childCount > 0 && slot.width > 0) {
                slot.getLocationOnScreen(loc)
                val top = loc[1] - slot.translationY.toInt()
                val x = loc[0] - slot.translationX.toInt()
                if (x < b.right && x + slot.width > b.left && top < b.bottom + gap && top + slot.height > b.top) {
                    dy = (b.bottom + gap - top).toFloat().coerceAtLeast(0f)
                    limit = maxOf(limit, top + slot.height + dy.toInt())
                }
            }
            if (Math.abs(slot.translationY - dy) >= 1f)
                slot.animate().translationY(dy).setDuration(260).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
        // Inhalt (Cover + Text/Tasten): nur ausweichen, wenn er verdeckt würde; einmal verschoben bleibt er bis die Badges weg sind
        var want = 0
        if (b != null) {
            val c = android.graphics.Rect(); val q = android.graphics.Rect()
            for (v in listOf(coverBox, info)) if (v.visibility == VISIBLE && v.width > 0) {
                v.getLocationOnScreen(loc); q.set(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height); c.union(q)
            }
            val need = limit + gap - myTop
            val hit = !c.isEmpty && c.left < b.right && c.right > b.left && c.top < limit + gap
            if (need > padTop && (hit || inset > 0)) want = need
        }
        if (want != inset) {
            inset = want
            box.setPadding(pad, maxOf(padTop, inset), pad, box.paddingBottom)
        }
    }

    private var bottomInset = 0
    private var padBottom = 0
    private fun avoidBottom(b: android.graphics.Rect, myBottom: Int) {
        val loc = IntArray(2)
        var limit = b.top
        for ((k, slot) in slots) {
            if (k.startsWith("top")) { if (slot.translationY != 0f) slot.animate().translationY(0f).setDuration(260).start(); continue }
            var dy = 0f
            if (slot.childCount > 0 && slot.width > 0) {
                slot.getLocationOnScreen(loc)
                val top = loc[1] - slot.translationY.toInt()
                val x = loc[0] - slot.translationX.toInt()
                if (x < b.right && x + slot.width > b.left && top + slot.height > b.top - gap && top < b.bottom) {
                    dy = -(top + slot.height - (b.top - gap)).toFloat().coerceAtLeast(0f)
                    limit = minOf(limit, top + dy.toInt())
                }
            }
            if (Math.abs(slot.translationY - dy) >= 1f)
                slot.animate().translationY(dy).setDuration(260).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
        val need = myBottom - limit + gap
        if (inset != 0) { inset = 0; box.setPadding(pad, padTop, pad, box.paddingBottom) }
        val want = if (need > padBottom) need else 0
        if (want != bottomInset) { bottomInset = want; box.setPadding(pad, box.paddingTop, pad, maxOf(padBottom, want)) }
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
        val src = if (showSource) sourceOf(at) else null
        if (src == null) source.visibility = GONE else {
            source.visibility = VISIBLE; sourceText.put(src.second); sourceIcon.put(Mdi.glyph(src.first) ?: "")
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
        if (badges != null || inset != 0) { removeCallbacks(avoidNow); post(avoidNow) }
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
    data class BrowseStart(val id: String, val type: String, val open: String? = null, val artist: String? = null)

    companion object {
        /** ab 3.3.8b2: läuft eine der [apps] (Groß-/Kleinschreibung egal) laut app_name, source oder app_id? Leer = ja. */
        fun appMatches(apps: List<String>, attrs: JSONObject): Boolean {
            val want = apps.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            if (want.isEmpty()) return true
            val have = listOf("app_name", "source", "app_id").map { attrs.optString(it).trim().lowercase() }.filter { it.isNotEmpty() && it != "null" }
            return have.any { it in want }
        }
        /** ab 3.4.5 (HP-155): Quelle der Wiedergabe – Radiosender (media_channel) oder Playlist (media_playlist), sonst null. */
        fun sourceOf(at: JSONObject): Pair<String, String>? {
            fun attr(k: String) = at.optString(k).trim().takeIf { it.isNotEmpty() && it != "null" }
            attr("media_channel")?.let { return "mdi:radio" to it }
            attr("media_playlist")?.let { return "mdi:playlist-music" to it }
            // ab 3.4.5b2: Music Assistant setzt kein media_channel – Radiosender stehen als library://radio/… bzw. …://radio/…, der Sendername in media_album_name
            val cid = attr("media_content_id").orEmpty()
            if (Regex("^[a-z_]+://radio/").containsMatchIn(cid)) (attr("media_album_name") ?: attr("media_artist"))?.let { return "mdi:radio" to it }
            // ab 3.4.5b5: Music-Assistant-Titel aus einem Album – das Album als Pille (Tippen öffnet das Album)
            if (Regex("^[a-z_]+://track/").containsMatchIn(cid)) attr("media_album_name")?.let { return "mdi:album" to it }
            return null
        }

        /** Passt ein Eintrag der Albenliste (Music Assistant: „Künstler - Album“) zum gesuchten Album? */
        fun matchesAlbum(title: String, album: String, artist: String?): Boolean {
            val t = title.trim()
            return t.equals(album, true) || (artist != null && t.equals("$artist - $album", true)) || t.endsWith(" - $album", true)
        }

        /** ab 3.4.5b5: Music Assistant – Radio → Radiosender, Playlist → Playlists, Album → das Album; sonst null (Wurzel). */
        fun browseStart(at: JSONObject?): BrowseStart? {
            at ?: return null
            fun attr(k: String) = at.optString(k).trim().takeIf { it.isNotEmpty() && it != "null" }
            val cid = attr("media_content_id").orEmpty()
            if (!Regex("^[a-z_]+://").containsMatchIn(cid) && attr("app_id") != "music_assistant") return null
            return when {
                Regex("^[a-z_]+://radio/").containsMatchIn(cid) -> BrowseStart("radio", "music_assistant")
                Regex("^[a-z_]+://playlist/").containsMatchIn(cid) || attr("media_playlist") != null -> BrowseStart("playlists", "playlist")
                Regex("^[a-z_]+://track/").containsMatchIn(cid) && attr("media_album_name") != null -> BrowseStart("albums", "album", attr("media_album_name"), attr("media_artist"))
                else -> null
            }
        }
        val POSITIONS = listOf("top_start", "top_center", "top_end", "bottom_start", "bottom_center", "bottom_end")
        private const val BG = 0xFF181818.toInt()
        private const val FADE_MS = 700L
        fun service(key: String) = when (key) { "previous" -> "media_player.media_previous_track"; "next" -> "media_player.media_next_track"; else -> "media_player.media_play_pause" }
    }
}
