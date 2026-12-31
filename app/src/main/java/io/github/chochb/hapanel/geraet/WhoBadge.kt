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
 * ab 3.4.9a7 („wie Live-Aktivitäten“): ob es im Schoner bzw. in der großen Wiedergabe-Ansicht erscheint, steht in
 * den Schoner-Einstellungen (saver.who / saver.music_who). Im Schoner ist der Kreis ein Feld der Anordnung (3×3-Raster,
 * positions.who/sizes.who) und überdeckt damit nichts; in der Wiedergabe-Ansicht Badge-Größe neben den Live-Badges.
 * ab 3.4.10a1 (Integration ab 3.3.2a1, Reiter Dashboard / Bildschirmschoner / Musikschoner): je Ort Anzeigen, Position,
 * Lage, Größe, Antippen. Dashboard: indicator.dash. Schoner: Lage „Im Bild“ = Feld im Raster (wie bisher), „Auf dem Rand“ =
 * Ebene dicht am Rand, das Feld bleibt als Platzhalter frei. Musikschoner: pos_music (ohne Mitte = Cover), place_music,
 * size_music; Uhr, Wetter, Inhalt und Live-Badges weichen dem Kreis aus (Saver.whoRect → SaverMusic.avoidWho).
 * Antippen: tap_<ort>, leer = tap.
 * ab 3.4.10a2 (Integration ab 3.3.2a2): auch Form (show_<ort>), Inhalt (mode_/user_<ort>) und „Auch ohne“ (always_<ort>)
 * je Ort; show bleibt Hauptschalter, fehlende Ortswerte = gemeinsame Werte (ältere Integration).
 */
object WhoBadge {
    private var act: MainActivity? = null
    private var box: FrameLayout? = null
    private val loc = IntArray(2)

    fun attach(a: MainActivity) { act = a; refresh() }

    private fun ind(k: String, d: String) = OpMode.indicator.optString(k).ifEmpty { d }
    private var lastInRow = false
    /** ab 3.4.9a5 („Leiste weicht aus“): Platz, den der Kreis oben braucht, [links, oben, rechts] in px. */
    var reserve = intArrayOf(0, 0, 0); private set
    /** ab 3.4.9a6: Höhe der Titelleiste in px (0 = ausgeblendet); der Kreis oben sitzt darunter, auf Höhe der Badge-Leiste. */
    var headerPx = 0
        set(v) { if (field != v) { field = v; act?.window?.decorView?.post { refresh() } } }
    private fun setReserve(r: IntArray) { if (!reserve.contentEquals(r)) { reserve = r; Notifications.whoChanged() } }

    /** ab 3.4.10a2 (Integration ab 3.3.2a2): Wert je Ort (<key>_<ort>), fehlt er, gilt der gemeinsame. */
    private fun pb(k: String, w: String, d: Boolean): Boolean {
        val j = OpMode.indicator
        return if (j.has("${k}_$w")) j.optBoolean("${k}_$w", d) else j.optBoolean(k, d)
    }
    /** Form je Ort: off (Hauptschalter show aus), circle oder badge. */
    private fun shape(w: String): String = ind("show", "off").let { if (it == "off") it else ind("show_$w", it) }
    private fun wantMode(w: String) = pb("mode", w, true) && OpMode.known
    private fun wantUser(w: String) = pb("user", w, true) && OpMode.persons.size > 1

    /** Symbol jetzt zeigen? Aus, nichts gewählt oder (ohne „always“) Standard und Gast → nein.
     *  where: dash | saver | music – Schoner und Wiedergabe-Ansicht nur, wenn dort eingeschaltet (ab 3.4.9a7). */
    private fun visibleNow(where: String): Boolean {
        if (shape(where) == "off") return false
        if (where == "dash" && !OpMode.indicator.optBoolean("dash", true)) return false
        if (where == "saver" && !Saver.whoOn()) return false
        if (where == "music" && !Saver.musicWhoOn()) return false
        val m = wantMode(where); val u = wantUser(where)
        if (!m && !u) return false
        if (pb("always", where, false)) return true
        val modeSet = m && OpMode.id.isNotEmpty() && OpMode.id != "standard"
        val userSet = u && OpMode.person?.id?.let { it != "guest" } == true
        return modeSet || userSet
    }

    /** ab 3.4.9a7: Ansicht „Musik läuft“ kam oder ging → Kreis neu legen, Schoner-Leiste neu füllen (Badge-Form). */
    fun musicChanged() { refresh(); Notifications.whoChanged() }

    /** Badge-Form: die Badge-Leisten (Ansicht, Schoner) nehmen es auf; die Ansicht braucht dafür eine Leiste. */
    fun inRow(w: String): Boolean = shape(w) == "badge" && (wantMode(w) || wantUser(w))
    /** ab 3.4.9a7: Kreis-Form – im Schoner ein Feld der Anordnung (Saver legt dafür ein Feld „who“ an). */
    fun circleMode(w: String): Boolean = shape(w) == "circle" && (wantMode(w) || wantUser(w))
    /** ab 3.4.9a7: Schoner zeigt das Symbol (Kreis im Raster oder Badge in der Leiste) → altes Modus-Symbol entfällt dort. */
    fun inSaver(): Boolean = (inRow("saver") || circleMode("saver")) && Saver.whoOn()

    /** Badge für die Badge-Leiste (vorn), sonst null. saver = Leiste des Schoners (sonst Ansicht). */
    fun rowBadge(a: MainActivity, saver: Boolean = false): View? {
        val where = if (!saver) "dash" else if (Saver.musicShown) "music" else "saver"
        if (!inRow(where) || !visibleNow(where)) return null
        val modeCol = OpMode.color?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: C.TEXT
        return badge(a, wantMode(where), wantUser(where), modeCol).apply { tag = ID; setOnClickListener { tap() } }
    }

    /** Neu zeichnen (Modus/Benutzer/Einstellung geändert, Schoner an/aus). */
    fun refresh() {
        val a = act ?: return
        val decor = a.window?.decorView as? ViewGroup ?: return
        box?.let { (it.parent as? ViewGroup)?.removeView(it) }
        box = null
        // Badge-Form neu an/aus: Ansichten neu bauen (die Leiste entsteht beim Aufbau)
        // Badge-Leiste der Ansicht entsteht beim Aufbau: Dashboard-Form neu an/aus → neu bauen
        val row = inRow("dash")
        if (row != lastInRow) { lastInRow = row; a.requestRender("who_badge") }
        val saver = Screen.saverShown
        val music = saver && Saver.musicShown
        // ab 3.4.9a7: im Schoner ist der Kreis ein Feld im Raster – das Feld neu füllen (leert sich selbst, wenn nicht gewünscht)
        if (saver) Saver.whoChanged()
        val where = if (music) "music" else if (saver) "saver" else "dash"
        // ab 3.4.10a1: im Schoner nur „Auf dem Rand“ als Ebene, „Im Bild“ ist das Feld im Raster
        if (!circleMode(where) || !visibleNow(where) || (saver && !music && !saverEdge())) { setReserve(intArrayOf(0, 0, 0)); Saver.whoRect(null); return }
        val wantMode = wantMode(where); val wantUser = wantUser(where)
        val modeCol = OpMode.color?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: C.TEXT
        val dp = sizeDp(where)
        val v: View = circle(a, where, wantMode, wantUser, modeCol, dp)
        v.setOnClickListener { tap() }
        val root = FrameLayout(a).apply { isClickable = false; isFocusable = false }
        val pos = posOf(where)
        val inset = a.dpi(if (ind("place_$where", "edge") == "edge") 8 else 28)
        val g = (when (pos % 3) { 0 -> Gravity.START; 1 -> Gravity.CENTER_HORIZONTAL; else -> Gravity.END }) or
            (when (pos / 3) { 0 -> Gravity.TOP; 1 -> Gravity.CENTER_VERTICAL; else -> Gravity.BOTTOM })
        // im Dashboard oben unter die Titelleiste (sonst liegt das Symbol über Menü/Zahnrad); ohne Titelleiste ganz oben
        val top = if (!saver && pos / 3 == 0) inset + headerPx else inset
        root.addView(v, FrameLayout.LayoutParams(-2, -2, g).apply { setMargins(inset, top, inset, inset) })
        // in der Zeile der Badge-Leiste lassen die Leisten auf seiner Seite Platz (Mitte: Badges darunter);
        // Wiedergabe-Ansicht: Live-Badges oben oder unten
        val need = inset + a.dpi(dp)
        val rtl = decor.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val inBadgeRow = if (music) pos / 3 == (if (Saver.musicBadgesBottom()) 2 else 0) else pos / 3 == 0
        setReserve(if (!inBadgeRow) intArrayOf(0, 0, 0) else when (pos % 3) {
            0 -> if (rtl) intArrayOf(0, 0, need) else intArrayOf(need, 0, 0)
            2 -> if (rtl) intArrayOf(need, 0, 0) else intArrayOf(0, 0, need)
            else -> intArrayOf(0, need, 0)
        })
        decor.addView(root, FrameLayout.LayoutParams(-1, -1))
        // Ebene selbst lässt Berührungen durch, nur das Symbol nimmt sie
        root.setOnTouchListener { _, _ -> false }
        box = root
        // ab 3.4.10a1: Musikschoner – Uhr, Wetter, Inhalt und Live-Badges weichen dem Kreis aus
        if (!music) Saver.whoRect(null)
        else v.post {
            if (box !== root || !v.isAttachedToWindow) return@post
            v.getLocationOnScreen(loc)
            Saver.whoRect(android.graphics.Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height))
        }
    }

    /** ab 3.4.10a1: Lage im Schoner „Auf dem Rand“ (Ebene) statt „Im Bild“ (Feld im Raster, Standard). */
    private fun saverEdge() = ind("place_saver", "image") == "edge"

    /** ab 3.4.10a1: Position 0–8 je Ort; Schoner aus seinem Feld (positions.who), Musikschoner ohne Mitte (Cover). */
    private fun posOf(where: String): Int = when (where) {
        "saver" -> Saver.whoSlot()
        "music" -> OpMode.indicator.optInt("pos_music", 2).coerceIn(0, 8).let { if (it == 4) 2 else it }
        else -> OpMode.indicator.optInt("pos_dash", 2).coerceIn(0, 8)
    }

    /** Ort, an dem das Display gerade steht (für Antippen je Ort). */
    private fun whereNow() = if (!Screen.saverShown) "dash" else if (Saver.musicShown) "music" else "saver"

    /** ab 3.4.10a1: Antippen je Ort (tap_<ort>), leer = wie „tap“. */
    private fun tapMode(where: String = whereNow()) = ind("tap_$where", "").ifEmpty { ind("tap", "pick") }

    private fun sizeDp(w: String) = when (w) {
        "saver" -> Saver.whoSizeDp()
        else -> when (ind("size_$w", if (w == "music") "s" else "m")) { "s" -> 36; "l" -> 72; else -> 52 }
    }

    /** ab 3.4.9a7: Feld „who“ im Schoner-Raster füllen (dp = Größe aus saver.sizes.who); leer, wenn es nicht erscheinen soll. */
    fun fillCell(a: MainActivity, cell: FrameLayout, dp: Int) {
        cell.removeAllViews()
        // „Auf dem Rand“ in der oberen Reihe: Platzhalter vor dem übrigen Inhalt des Felds, damit z. B. Termine unter dem Kreis beginnen
        placeInCell(cell, saverEdge() && Saver.whoSlot() / 3 == 0)
        if (!circleMode("saver") || Saver.musicShown || !visibleNow("saver")) return
        // ab 3.4.10a1: „Auf dem Rand“ – der Kreis liegt als Ebene dicht am Rand, das Feld bleibt als Platzhalter frei
        if (saverEdge()) { cell.addView(View(a), FrameLayout.LayoutParams(a.dpi(dp), a.dpi(dp))); return }
        val modeCol = OpMode.color?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: C.TEXT
        val v = circle(a, "saver", wantMode("saver"), wantUser("saver"), modeCol, dp)
        v.setOnClickListener { tap() }
        cell.addView(v, FrameLayout.LayoutParams(-2, -2))
    }

    /** ab 3.4.10a1: Feld des Kreises im Stapel seiner Stelle an den Anfang (oben am Rand) oder ans Ende (sonst) stellen.
     *  Der Abstand zum Nachbarn wandert mit: nur ein Element mit Vorgänger hat einen oberen Rand. */
    private val cellGap = java.util.WeakHashMap<View, Int>()
    private fun placeInCell(cell: View, first: Boolean) {
        val p = cell.parent as? android.widget.LinearLayout ?: return
        if (p.childCount < 2) return
        val at = p.indexOfChild(cell)
        val want = if (first) 0 else p.childCount - 1
        if (at == want) return
        val lp = cell.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val gap = cellGap[cell] ?: lp.topMargin.takeIf { it > 0 } ?: return
        cellGap[cell] = gap
        p.removeView(cell)
        if (first) {
            (p.getChildAt(0)?.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = gap
            lp.topMargin = 0
            p.addView(cell, 0, lp)
        } else {
            (p.getChildAt(0)?.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = 0
            lp.topMargin = gap
            p.addView(cell, lp)
        }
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
        if (tapMode() == "none") return null
        // ab 3.4.9a7: Ebene (Dashboard, Wiedergabe-Ansicht) oder Feld im Schoner-Raster (nicht der Platzhalter bei „Auf dem Rand“)
        for (v in listOfNotNull(box?.getChildAt(0), Saver.whoView()?.takeIf { !saverEdge() })) {
            if (!v.isShown) continue
            v.getLocationOnScreen(loc)
            if (x >= loc[0] && y >= loc[1] && x < loc[0] + v.width && y < loc[1] + v.height) return ID
        }
        return null
    }

    const val ID = "who:badge"

    fun tap() {
        val a = act ?: return
        when (tapMode()) {
            "none" -> Unit
            "cycle" -> if (OpMode.indicator.optBoolean("user", true) && OpMode.persons.size > 1) a.cyclePerson() else a.cycleOpMode()
            else -> a.pickWho()
        }
    }
}
