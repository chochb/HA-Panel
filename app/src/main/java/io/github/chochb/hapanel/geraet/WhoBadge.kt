package io.github.chochb.hapanel

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * ab 3.4.9a2 (Integration ab 3.2.9a18, Karte „Am Display“): Modus und Benutzer am Display.
 * Kreis = Benutzerbild (oder Symbol) mit Ring in der Modusfarbe und kleinem Modus-Symbol; Lage (9er-Raster, Rand/Bild)
 * und Größe je Dashboard und Schoner. Antippen: nichts, Auswahl oder Durchschalten.
 * Kreis liegt als eigene Ebene über allem (decorView), im Schoner über der Schoner-Ansicht.
 * ab 3.4.9a3: Badge steht wie ein Live-Badge vorn in der Badge-Leiste der Ansicht bzw. des Schoners (Notifications),
 * ohne eigene Lage. Bei Standard und Gast kein Symbol, außer „always“ (Auch bei Standard und Gast zeigen).
 * ab 3.4.9a7 (Christoph: „wie Live-Aktivitäten“): ob es im Schoner bzw. in der großen Wiedergabe-Ansicht erscheint, steht in
 * den Schoner-Einstellungen (saver.who / saver.music_who). Im Schoner ist der Kreis ein Feld der Anordnung (3×3-Raster,
 * positions.who/sizes.who) und überdeckt damit nichts; in der Wiedergabe-Ansicht Badge-Größe neben den Live-Badges.
 */
object WhoBadge {
    private var act: MainActivity? = null
    private var box: FrameLayout? = null
    private val loc = IntArray(2)

    fun attach(a: MainActivity) { act = a; refresh() }

    private fun ind(k: String, d: String) = OpMode.indicator.optString(k).ifEmpty { d }
    private var lastInRow = false
    /** ab 3.4.9a5 (Christoph: „Leiste weicht aus“): Platz, den der Kreis oben braucht, [links, oben, rechts] in px. */
    var reserve = intArrayOf(0, 0, 0); private set
    /** ab 3.4.9a6: Höhe der Titelleiste in px (0 = ausgeblendet); der Kreis oben sitzt darunter, auf Höhe der Badge-Leiste. */
    var headerPx = 0
        set(v) { if (field != v) { field = v; act?.window?.decorView?.post { refresh() } } }
    private fun setReserve(r: IntArray) { if (!reserve.contentEquals(r)) { reserve = r; Notifications.whoChanged() } }

    private fun wantMode() = OpMode.indicator.optBoolean("mode", true) && OpMode.known
    private fun wantUser() = OpMode.indicator.optBoolean("user", true) && OpMode.persons.size > 1

    /** Symbol jetzt zeigen? Aus, nichts gewählt oder (ohne „always“) Standard und Gast → nein.
     *  where: dash | saver | music – Schoner und Wiedergabe-Ansicht nur, wenn dort eingeschaltet (ab 3.4.9a7). */
    private fun visibleNow(where: String): Boolean {
        if (ind("show", "off") == "off") return false
        if (where == "saver" && !Saver.whoOn()) return false
        if (where == "music" && !Saver.musicWhoOn()) return false
        val m = wantMode(); val u = wantUser()
        if (!m && !u) return false
        if (OpMode.indicator.optBoolean("always", false)) return true
        val modeSet = m && OpMode.id.isNotEmpty() && OpMode.id != "standard"
        val userSet = u && OpMode.person?.id?.let { it != "guest" } == true
        return modeSet || userSet
    }

    /** ab 3.4.9a7: Ansicht „Musik läuft“ kam oder ging → Kreis neu legen, Schoner-Leiste neu füllen (Badge-Form). */
    fun musicChanged() { refresh(); Notifications.whoChanged() }

    /** Badge-Form: die Badge-Leisten (Ansicht, Schoner) nehmen es auf; die Ansicht braucht dafür eine Leiste. */
    fun inRow(): Boolean = ind("show", "off") == "badge" && (wantMode() || wantUser())
    /** ab 3.4.9a7: Kreis-Form – im Schoner ein Feld der Anordnung (Saver legt dafür ein Feld „who“ an). */
    fun circleMode(): Boolean = ind("show", "off") == "circle" && (wantMode() || wantUser())
    /** ab 3.4.9a7: Schoner zeigt das Symbol (Kreis im Raster oder Badge in der Leiste) → altes Modus-Symbol entfällt dort. */
    fun inSaver(): Boolean = (inRow() || circleMode()) && Saver.whoOn()

    /** Badge für die Badge-Leiste (vorn), sonst null. saver = Leiste des Schoners (sonst Ansicht). */
    fun rowBadge(a: MainActivity, saver: Boolean = false): View? {
        val where = if (!saver) "dash" else if (Saver.musicShown) "music" else "saver"
        if (!inRow() || !visibleNow(where)) return null
        val modeCol = OpMode.color?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: C.TEXT
        return badge(a, wantMode(), wantUser(), modeCol).apply { tag = ID; setOnClickListener { tap() } }
    }

    /** Neu zeichnen (Modus/Benutzer/Einstellung geändert, Schoner an/aus). */
    fun refresh() {
        val a = act ?: return
        val decor = a.window?.decorView as? ViewGroup ?: return
        box?.let { (it.parent as? ViewGroup)?.removeView(it) }
        box = null
        // Badge-Form neu an/aus: Ansichten neu bauen (die Leiste entsteht beim Aufbau)
        val row = inRow()
        if (row != lastInRow) { lastInRow = row; a.requestRender("who_badge") }
        val saver = Screen.saverShown
        val music = saver && Saver.musicShown
        // ab 3.4.9a7: im Schoner ist der Kreis ein Feld im Raster – das Feld neu füllen (leert sich selbst, wenn nicht gewünscht)
        if (saver) Saver.whoChanged()
        val where = if (music) "music" else if (saver) "saver" else "dash"
        if (row || !visibleNow(where) || (saver && !music)) { setReserve(intArrayOf(0, 0, 0)); return }
        val wantMode = wantMode(); val wantUser = wantUser()
        val w = if (saver) "saver" else "dash"
        val modeCol = OpMode.color?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: C.TEXT
        // ab 3.4.9a7: in der Wiedergabe-Ansicht in Badge-Größe neben den Live-Badges (oben bzw. unten wie diese),
        // nie über Cover, Titel, Tasten
        val force = if (music) 36 else null
        val v: View = circle(a, w, wantMode, wantUser, modeCol, force)
        v.setOnClickListener { tap() }
        val root = FrameLayout(a).apply { isClickable = false; isFocusable = false }
        val pos = if (music) (if (Saver.musicBadgesBottom()) 8 else 2) else OpMode.indicator.optInt("pos_$w", 2).coerceIn(0, 8)
        val inset = a.dpi(if (music) 16 else if (ind("place_$w", "edge") == "edge") 8 else 28)
        val g = (when (pos % 3) { 0 -> Gravity.START; 1 -> Gravity.CENTER_HORIZONTAL; else -> Gravity.END }) or
            (when (pos / 3) { 0 -> Gravity.TOP; 1 -> Gravity.CENTER_VERTICAL; else -> Gravity.BOTTOM })
        // im Dashboard oben unter die Titelleiste (sonst liegt das Symbol über Menü/Zahnrad); ohne Titelleiste ganz oben
        val top = if (!saver && pos / 3 == 0) inset + headerPx else inset
        root.addView(v, FrameLayout.LayoutParams(-2, -2, g).apply { setMargins(inset, top, inset, inset) })
        // oben: die Badge-Leisten lassen auf seiner Seite Platz (Mitte: Badges darunter)
        val need = inset + a.dpi(force ?: sizeDp(w))
        val rtl = decor.layoutDirection == View.LAYOUT_DIRECTION_RTL
        // Wiedergabe-Ansicht: die Leiste lässt auch unten Platz (Live-Badges unten = gleiche Zeile)
        setReserve(if (pos / 3 != 0 && !music) intArrayOf(0, 0, 0) else when (pos % 3) {
            0 -> if (rtl) intArrayOf(0, 0, need) else intArrayOf(need, 0, 0)
            2 -> if (rtl) intArrayOf(need, 0, 0) else intArrayOf(0, 0, need)
            else -> intArrayOf(0, need, 0)
        })
        decor.addView(root, FrameLayout.LayoutParams(-1, -1))
        // Ebene selbst lässt Berührungen durch, nur das Symbol nimmt sie
        root.setOnTouchListener { _, _ -> false }
        box = root
    }

    private fun sizeDp(w: String) = when (ind("size_$w", "m")) { "s" -> 36; "l" -> 72; else -> 52 }

    /** ab 3.4.9a7: Feld „who“ im Schoner-Raster füllen (dp = Größe aus saver.sizes.who); leer, wenn es nicht erscheinen soll. */
    fun fillCell(a: MainActivity, cell: FrameLayout, dp: Int) {
        cell.removeAllViews()
        if (!circleMode() || Saver.musicShown || !visibleNow("saver")) return
        val modeCol = OpMode.color?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: C.TEXT
        val v = circle(a, "saver", wantMode(), wantUser(), modeCol, dp)
        v.setOnClickListener { tap() }
        cell.addView(v, FrameLayout.LayoutParams(-2, -2))
    }

    private fun circle(a: MainActivity, w: String, wantMode: Boolean, wantUser: Boolean, modeCol: Int, force: Int? = null): View {
        val dp = force ?: sizeDp(w)
        val s = a.dpi(dp)
        val ring = (s * 0.08f).toInt().coerceAtLeast(a.dpi(2))
        val f = FrameLayout(a)
        val bg = View(a).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL
            setColor(0xCC202124.toInt()); if (wantMode) setStroke(ring, modeCol) } }
        f.addView(bg, FrameLayout.LayoutParams(s, s))
        val inner = s - ring * 2 - a.dpi(2)
        val p = OpMode.person
        if (wantUser && !p?.picture.isNullOrEmpty()) {
            val iv = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF303134.toInt()) } }
            iv.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            Images.load(p?.picture, iv, inner)
            f.addView(iv, FrameLayout.LayoutParams(inner, inner, Gravity.CENTER))
        } else {
            val icon = if (wantUser) (p?.icon ?: "mdi:account-outline") else OpMode.icon
            val col = if (wantUser) (p?.color?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: C.TEXT) else modeCol
            f.addView(IconView(a, (dp * 0.5f).toInt(), false).apply { set(icon, col, false); gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(inner, inner, Gravity.CENTER))
        }
        if (wantUser && wantMode) {
            val m = (s * 0.38f).toInt()
            val mini = FrameLayout(a).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(modeCol) } }
            mini.addView(IconView(a, (dp * 0.22f).toInt(), false).apply { set(OpMode.icon, Color.WHITE, false); gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(-1, -1))
            f.addView(mini, FrameLayout.LayoutParams(m, m, Gravity.END or Gravity.BOTTOM))
        }
        return FrameLayout(a).apply { addView(f, FrameLayout.LayoutParams(s, s)); contentDescription = label() }
    }

    /** Wie ein Live-Badge: Pille 36 dp, Rahmen in der Modusfarbe (Benutzer: seine Farbe), Symbol + Name. */
    private fun badge(a: MainActivity, wantMode: Boolean, wantUser: Boolean, modeCol: Int): View {
        val p = OpMode.person
        val userCol = p?.color?.let { runCatching { Color.parseColor(it) }.getOrNull() }
        val modeSet = wantMode && OpMode.id != "standard"
        val col = if (modeSet || !wantUser) modeCol else (userCol ?: C.TEXT)
        val l = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = a.dpi(36); setPadding(a.dpi(10), 0, a.dpi(12), 0)
            background = GradientDrawable().apply { cornerRadius = a.dpf(18f); setColor(Notifications.surface()); setStroke(a.dpi(2), HaUi.alpha(col, 0.8f)) }
            elevation = a.dpf(6f); contentDescription = label(wantMode, wantUser) }
        // ab 3.4.9a4: Benutzerbild (aus HA oder eigenes) rund wie das Bild eines Live-Badges, sonst Symbol
        val pic = p?.picture?.takeIf { wantUser && it.isNotEmpty() }
        if (pic != null) {
            l.setPadding(a.dpi(6), 0, a.dpi(12), 0)
            val iv = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF303134.toInt()) }
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND }
            Images.load(pic, iv, a.dpi(24))
            l.addView(iv, LinearLayout.LayoutParams(a.dpi(24), a.dpi(24)))
        } else if (wantUser) l.addView(IconView(a, 20, false).apply { set(p?.icon ?: "mdi:account-outline", userCol ?: C.TEXT, false); gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(a.dpi(20), a.dpi(20)))
        if (wantMode && (modeSet || !wantUser)) l.addView(IconView(a, 20, false).apply { set(OpMode.icon, modeCol, false); gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(a.dpi(20), a.dpi(20)).apply { if (wantUser) marginStart = a.dpi(4) })
        val t = TextView(a).apply { haFont("m", 12f); setTextColor(C.TEXT); maxLines = 1; text = label(wantMode, wantUser) }
        l.addView(t, LinearLayout.LayoutParams(-2, -2).apply { marginStart = a.dpi(8) })
        return l
    }

    private fun label(wantMode: Boolean = true, wantUser: Boolean = true): String = listOfNotNull(
        if (wantUser) OpMode.person?.name?.takeIf { OpMode.persons.size > 1 } else null,
        if (wantMode) OpMode.name.ifEmpty { null } else null).joinToString(" · ")

    /** Für den Schoner (nimmt alle Berührungen): liegt (x, y) auf dem Symbol? */
    fun targetAt(x: Float, y: Float): String? {
        if (ind("tap", "pick") == "none") return null
        // ab 3.4.9a7: Ebene (Dashboard, Wiedergabe-Ansicht) oder Feld im Schoner-Raster
        for (v in listOfNotNull(box?.getChildAt(0), Saver.whoView())) {
            if (!v.isShown) continue
            v.getLocationOnScreen(loc)
            if (x >= loc[0] && y >= loc[1] && x < loc[0] + v.width && y < loc[1] + v.height) return ID
        }
        return null
    }

    const val ID = "who:badge"

    fun tap() {
        val a = act ?: return
        when (ind("tap", "pick")) {
            "none" -> Unit
            "cycle" -> if (OpMode.indicator.optBoolean("user", true) && OpMode.persons.size > 1) a.cyclePerson() else a.cycleOpMode()
            else -> a.pickWho()
        }
    }
}
