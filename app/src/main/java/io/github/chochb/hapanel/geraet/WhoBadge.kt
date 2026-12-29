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
 * und Größe je Dashboard und Schoner. Badge = kleine Pille oben rechts. Antippen: nichts, Auswahl oder Durchschalten.
 * Liegt als eigene Ebene über allem (decorView), im Schoner über der Schoner-Ansicht.
 */
object WhoBadge {
    private var act: MainActivity? = null
    private var box: FrameLayout? = null
    private val loc = IntArray(2)

    fun attach(a: MainActivity) { act = a; refresh() }

    private fun ind(k: String, d: String) = OpMode.indicator.optString(k).ifEmpty { d }

    /** Neu zeichnen (Modus/Benutzer/Einstellung geändert, Schoner an/aus). */
    fun refresh() {
        val a = act ?: return
        val decor = a.window?.decorView as? ViewGroup ?: return
        box?.let { (it.parent as? ViewGroup)?.removeView(it) }
        box = null
        val show = ind("show", "off")
        val wantMode = OpMode.indicator.optBoolean("mode", true) && OpMode.known
        val wantUser = OpMode.indicator.optBoolean("user", true) && OpMode.persons.size > 1
        if (show == "off" || (!wantMode && !wantUser)) return
        val saver = Screen.saverShown
        val w = if (saver) "saver" else "dash"
        val modeCol = OpMode.color?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: C.TEXT
        val v: View = if (show == "badge") badge(a, wantMode, wantUser, modeCol) else circle(a, w, wantMode, wantUser, modeCol)
        v.setOnClickListener { tap() }
        val root = FrameLayout(a).apply { isClickable = false; isFocusable = false }
        val pos = if (show == "badge") 2 else OpMode.indicator.optInt("pos_$w", if (saver) 8 else 2).coerceIn(0, 8)
        val inset = a.dpi(if (show == "badge" || ind("place_$w", "edge") == "edge") 8 else 28)
        val g = (when (pos % 3) { 0 -> Gravity.START; 1 -> Gravity.CENTER_HORIZONTAL; else -> Gravity.END }) or
            (when (pos / 3) { 0 -> Gravity.TOP; 1 -> Gravity.CENTER_VERTICAL; else -> Gravity.BOTTOM })
        // im Dashboard oben unter die Titelleiste (sonst liegt das Symbol über Menü/Zahnrad)
        val top = if (!saver && pos / 3 == 0) inset + a.dpi(56) else inset
        root.addView(v, FrameLayout.LayoutParams(-2, -2, g).apply { setMargins(inset, top, inset, inset) })
        decor.addView(root, FrameLayout.LayoutParams(-1, -1))
        // Ebene selbst lässt Berührungen durch, nur das Symbol nimmt sie
        root.setOnTouchListener { _, _ -> false }
        box = root
    }

    private fun sizeDp(w: String) = when (ind("size_$w", "m")) { "s" -> 36; "l" -> 72; else -> 52 }

    private fun circle(a: MainActivity, w: String, wantMode: Boolean, wantUser: Boolean, modeCol: Int): View {
        val s = a.dpi(sizeDp(w))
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
            f.addView(IconView(a, (sizeDp(w) * 0.5f).toInt(), false).apply { set(icon, col, false); gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(inner, inner, Gravity.CENTER))
        }
        if (wantUser && wantMode) {
            val m = (s * 0.38f).toInt()
            val mini = FrameLayout(a).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(modeCol) } }
            mini.addView(IconView(a, (sizeDp(w) * 0.22f).toInt(), false).apply { set(OpMode.icon, Color.WHITE, false); gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(-1, -1))
            f.addView(mini, FrameLayout.LayoutParams(m, m, Gravity.END or Gravity.BOTTOM))
        }
        return FrameLayout(a).apply { addView(f, FrameLayout.LayoutParams(s, s)); contentDescription = label() }
    }

    private fun badge(a: MainActivity, wantMode: Boolean, wantUser: Boolean, modeCol: Int): View {
        val l = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dpi(8), a.dpi(4), a.dpi(10), a.dpi(4))
            background = GradientDrawable().apply { cornerRadius = a.dpi(14).toFloat(); setColor(0xCC202124.toInt()); setStroke(a.dpi(1), modeCol) } }
        if (wantMode) l.addView(IconView(a, 16, false).apply { set(OpMode.icon, modeCol, false); gravity = Gravity.CENTER })
        val t = TextView(a).apply { setTextColor(Color.WHITE); textSize = 13f; text = label(wantMode, wantUser); setPadding(a.dpi(6), 0, 0, 0) }
        l.addView(t)
        return l
    }

    private fun label(wantMode: Boolean = true, wantUser: Boolean = true): String = listOfNotNull(
        if (wantUser) OpMode.person?.name?.takeIf { OpMode.persons.size > 1 } else null,
        if (wantMode) OpMode.name.ifEmpty { null } else null).joinToString(" · ")

    /** Für den Schoner (nimmt alle Berührungen): liegt (x, y) auf dem Symbol? */
    fun targetAt(x: Float, y: Float): String? {
        val v = (box?.getChildAt(0)) ?: return null
        if (ind("tap", "pick") == "none") return null
        v.getLocationOnScreen(loc)
        return if (x >= loc[0] && y >= loc[1] && x < loc[0] + v.width && y < loc[1] + v.height) ID else null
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
