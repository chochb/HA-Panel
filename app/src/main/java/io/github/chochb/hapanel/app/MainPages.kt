package io.github.chochb.hapanel

import android.graphics.Color
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

// Seitenaufbau einer Ansicht und Statuszeile, aus MainActivity ausgelagert (HP-061).

/** Karten, die in einer Panel-Ansicht (hui-panel-view) die ganze Fläche füllen statt im Bildlauf zu stehen. */
private val PANEL_FILL = setOf("map", "custom:homeii-music-flow")

/** Erste ScrollView (senkrecht) in einer Seite. */
internal fun MainActivity.firstScroll(v: View): android.widget.ScrollView? {
    if (v is android.widget.ScrollView) return v
    if (v is android.view.ViewGroup) for (i in 0 until v.childCount) firstScroll(v.getChildAt(i))?.let { return it }
    return null
}

internal fun MainActivity.buildPageInner(view: JSONObject, p: Panel): LinearLayout {
    val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
    // Breite wie hui-sections-view: Rand 32 (8 bis 600 dp), Abschnitte 320..500 dp, Abstand 32,
    // Anzahl begrenzt durch max_columns (Standard 4) und die Summe der column_span
    // dp-Breite aus Pixeln und App-Dichte (configuration.screenWidthDp bleibt bei der Systemdichte)
    val wDp = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
    // Theme: --ha-view-sections-column-gap (32), -narrow-column-gap (8, bis 600 dp), -column-min-width (320), -column-max-width (500)
    val colGap = (if (wDp <= 600) Theme.px("ha-view-sections-narrow-column-gap") ?: 8f else Theme.px("ha-view-sections-column-gap") ?: 32f).toInt()
    val colMin = (Theme.px("ha-view-sections-column-min-width") ?: 320f).toInt().coerceAtLeast(1)
    val colMax = (Theme.px("ha-view-sections-column-max-width") ?: 500f).toInt().coerceAtLeast(colMin)
    val secs = view.optJSONArray("sections")
    val fit = ((wDp + colGap) / (colMin + colGap)).coerceIn(1, view.optInt("max_columns", 4).coerceAtLeast(1))
    // Bedingung view_columns (HA 2026.12) bezieht sich auf diese Spaltenzahl (max_columns-Provider der Ansicht)
    p.viewColumns = if (secs != null) fit else null
    // Summe der column_span nur sichtbarer Abschnitte (hui-sections-view _computeSectionsCount)
    val spanSum = secs?.let { a -> (0 until a.length()).sumOf { i -> a.optJSONObject(i)
        ?.takeIf { Visibility.eval(it.optJSONArray("visibility"), p, null) }?.optInt("column_span", 1)?.coerceAtLeast(1) ?: 0 } } ?: 0
    // Seitenleiste der Ansicht (sidebar, HA 2026.12): eigene Spalte rechts, bei einer Spalte unter dem Inhalt
    val sidebar = view.optJSONObject("sidebar")?.takeIf { secs != null && Visibility.eval(it.optJSONArray("visibility"), p, null) }
    val total = spanSum + (if (sidebar != null) 1 else 0)
    // ab 3.1b10 (HA-Panel#47): columns and rows depend on which sections are visible. The page is often built before
    // the first states (cached layout) – conditional sections count as hidden then and the view stays one column.
    // Like hui-sections-view (_computeSectionsCount on every hass change): rebuild once the visible set changes.
    if (secs != null) watchSectionLayout(view, secs, p)
    val colCount = if (total > 0) minOf(fit, total) else 1
    val contentCols = if (sidebar != null && colCount > 1) colCount - 1 else colCount
    val contentW = minOf(wDp - 2 * colGap, colCount * colMax + (colCount - 1) * colGap)
    val side = if (secs == null) 12 else ((wDp - contentW) / 2).coerceAtLeast(colGap)
    val col = ShadowHost(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpi(side), 0, dpi(side), 0)
    }
    fun add(v: View, top: Int = 8) = col.addView(v, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(top) })
    // Abstände wie hui-sections-view: Kopf mit padding-top row-gap, Raster mit padding row-gap oben/unten
    // und row-gap zwischen den Abschnitten (--ha-view-sections-row-gap, Standard 24px)
    val rowGap = (Theme.px("ha-view-sections-row-gap") ?: 24f).toInt()
    var headerFirst = true
    fun addHead(v: View) { add(v, if (headerFirst) rowGap else 8); headerFirst = false }

    // Kopf der Ansicht (hui-view-header): Titelkarte und Badges, ab 2.13 (HP-094) mit allen Optionen
    // ab 2.28: Pfad und Nummer der Ansicht für „Dynamic Badges auf diesen Seiten“ (Einstellung in HA)
    val vKeys = config?.optJSONArray("views")?.let { vs -> (0 until vs.length()).firstOrNull { vs.optJSONObject(it) === view } }
        ?.let { i -> listOfNotNull(i.toString(), view.optString("path").ifEmpty { null }) } ?: listOfNotNull(view.optString("path").ifEmpty { null })
    viewHeader(view.optJSONObject("header"), view.optJSONArray("badges"), p, wDp, vKeys)?.let { addHead(it) }

    val footers = ArrayList<Pair<View, JSONObject>>()
    p.footerHost = { v, c -> footers += v to c }
    // zeilenweise wie das CSS-Grid in HA (align-items: flex-start), Breiten in Pixeln exakt
    val innerPx = resources.displayMetrics.widthPixels - 2 * dpi(side)
    val gapPx = dpi(colGap)
    val colPx = (innerPx - (colCount - 1) * gapPx) / colCount.toFloat()
    // Inhalt und Seitenleiste nebeneinander: linke Spalte(n) für die Abschnitte, rechts die Seitenleiste
    var body: LinearLayout = col
    var sideCol: LinearLayout? = null
    if (sidebar != null && colCount > 1) {
        val wrap = SectionRow(this)
        // ab 3.4.5b3 (HA-Panel#87): Abstand zwischen den Abschnitten als Trenner (LinearLayout lässt ihn bei GONE-Kindern
        // weg), sonst bekäme der erste sichtbare Abschnitt unter einem ausgeblendeten einen doppelten row-gap
        fun gapCol() = SectionRow(this, vertical = true).apply {
            dividerDrawable = android.graphics.drawable.GradientDrawable().apply { setColor(Color.TRANSPARENT); setSize(1, dpi(rowGap)) }
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        }
        val left = gapCol()
        val right = gapCol()
        wrap.addView(left, LinearLayout.LayoutParams((colPx * contentCols + gapPx * (contentCols - 1)).toInt(), WRAP))
        wrap.addView(right, LinearLayout.LayoutParams(colPx.toInt(), WRAP).apply { marginStart = gapPx })
        add(wrap, rowGap)
        body = left; sideCol = right
    }
    fun addBody(v: View, top: Int) {
        if (body === col) add(v, top) else body.addView(v, LinearLayout.LayoutParams(MATCH, WRAP))
    }
    fun section(s: JSONObject, gridCols: Int): SectionGrid {
        val g = Theme.withVars(Theme.themeVars(s.optString("theme"))) { SectionGrid(this, gridCols).also { Cards.addAll(it, s.optJSONArray("cards"), p) } }
        p.visibility(g, s.optJSONArray("visibility"), null)
        return g
    }
    secs?.let { a ->
        var row: LinearLayout? = null
        var used = 0
        // ab 3.4.7b6 (HA-Panel#94): wie computeSectionsBackgroundAlignment – Abschnitte ohne Hintergrund in einer Zeile
        // mit Hintergrund-Abschnitt bekommen oben/unten 8 (--ha-space-2), damit sie mit dessen Innenrand fluchten
        val alignBg = HashSet<Int>()
        if (contentCols > 1) {
            var idx = ArrayList<Int>(); var u = 0; var bgRow = false
            fun flush() { if (bgRow) idx.filterTo(alignBg) { a.optJSONObject(it)?.let(SectionBox::has) != true }; idx = ArrayList(); u = 0; bgRow = false }
            for (i in 0 until a.length()) {
                val s = a.optJSONObject(i) ?: continue
                val span = s.optInt("column_span", 1).coerceIn(1, contentCols)
                if (u + span > contentCols) flush()
                u += span; idx += i
                if (SectionBox.has(s)) bgRow = true
            }
            flush()
        }
        for (i in 0 until a.length()) {
            val s = a.optJSONObject(i) ?: continue
            // Option `theme` am Abschnitt (hui-section wendet sie wie an Karten an)
            // HA hui-grid-section: --grid-column-count = 12 × column_span (begrenzt auf die Spalten der Ansicht)
            val gridCols = 12 * s.optInt("column_span", 1).coerceIn(1, contentCols)
            val g = section(s, gridCols)
            // wie hui-section: Abschnitt ausblenden, wenn alle Karten ausgeblendet sind (oder keine darstellbar ist).
            // Ausnahme: Abschnitt mit Bubble-Pop-ups ohne andere Karten – in HA bleibt er mit Höhe 0 stehen (Pop-up-Karten
            // sind nicht „hidden“), sein Abstand zählt mit (HA-Messung 21.11.2026: +24 px)
            val cs = s.optJSONArray("cards")
            val onlyPopups = cs != null && cs.length() > 0 && g.childCount == 0 &&
                (0 until cs.length()).all { cs.optJSONObject(it)?.optString("card_type") == "pop-up" }
            g.hideWhenEmpty = !onlyPopups
            val v: View = if (SectionBox.has(s)) SectionBox(this, g, s.opt("background"), s.optString("theme")) else g
            if (contentCols == 1) { addBody(v, rowGap); continue }
            val span = s.optInt("column_span", 1).coerceIn(1, contentCols)
            var r = row
            if (r == null || used + span > contentCols) {
                r = SectionRow(this)
                addBody(r, rowGap); row = r; used = 0
            }
            val wPx = (colPx * span + gapPx * (span - 1)).toInt()
            r.addView(v, LinearLayout.LayoutParams(wPx, WRAP).apply {
                if (used > 0) marginStart = gapPx
                if (i in alignBg) { topMargin = dpi(8); bottomMargin = dpi(8) }
            })
            used += span
        }
    }
    // Seitenleiste (hui-view-sidebar): Abschnitte untereinander, je 12 Spalten, Abstand row-gap
    sidebar?.optJSONArray("sections")?.let { a ->
        for (i in 0 until a.length()) {
            val s = a.optJSONObject(i) ?: continue
            val g = section(s, 12).apply { hideWhenEmpty = true }
            val v: View = if (SectionBox.has(s)) SectionBox(this, g, s.opt("background"), s.optString("theme")) else g
            val host = sideCol
            if (host != null) host.addView(v, LinearLayout.LayoutParams(MATCH, WRAP))
            else add(v, rowGap)
        }
    }
    // Panel-Ansicht mit Karte „map“: Karte füllt die Ansicht (hui-panel-view, Höhe 100 %), ohne Bildlauf
    // ab 3.3.2b4: auch HOMEii Music Flow (rechnet im Original mit der Viewport-Höhe und füllt die Panel-Ansicht randlos)
    val panelCard = view.optJSONArray("cards")?.optJSONObject(0)?.takeIf { view.optString("type") == "panel" && it.optString("type") in PANEL_FILL }
    if (panelCard == null) view.optJSONArray("cards")?.takeIf { it.length() > 0 }?.let { cards ->
        // ab 3.3.5b3: Masonry-Ansicht (Standardtyp ohne Abschnitte) ab 600 dp in Spalten wie hui-masonry-view; schmaler
        // hat HA ebenfalls eine Spalte, dort bleibt das bisherige Raster
        if (secs == null && view.optString("type", "masonry").ifEmpty { "masonry" } == "masonry" && wDp >= 600) {
            val m = MasonryLayout(this, wDp)
            for (i in 0 until cards.length()) { val c = cards.optJSONObject(i) ?: continue; Cards.create(c, p)?.let { m.addView(it) } }
            // Rand der Spaltenreihe 4 px statt des Seitenrands
            col.addView(m, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(4); marginStart = dpi(4 - side); marginEnd = dpi(4 - side) })
        } else {
            val g = SectionGrid(this)
            Cards.addAll(g, cards, p, full = true)
            add(g, 12)
        }
    }
    val footer = view.optJSONObject("footer")?.optJSONObject("card")?.let { c -> Cards.create(c, p) }
    p.footerHost = null

    col.setPadding(col.paddingLeft, 0, col.paddingRight, dpi(rowGap))
    scroll.addView(col)
    val holder = FrameLayout(this)
    // hui-panel-view: Karte randlos, ohne Rundung und Rahmen
    val panelView = panelCard?.let { Cards.create(it, p) }?.also { v ->
        // HOMEii behält die eigene dunkle Fläche (sonst ohne Cover durchsichtig), nur ohne Rundung
        if (panelCard.optString("type") == "map") v.background = null else v.clipToOutline = false
        (v as? android.view.ViewGroup)?.let { g -> for (i in 0 until g.childCount) (g.getChildAt(i) as? MapCardView)?.clipToOutline = false }
    }
    if (panelView != null) holder.addView(panelView, FrameLayout.LayoutParams(MATCH, MATCH))
    else holder.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
    page.addView(holder, LinearLayout.LayoutParams(MATCH, 0, 1f))
    // Bubble sub-buttons footer_mode: unten schwebend; Breite footer_full_width (Rand 8 schmal bzw. 4) oder footer_width
    // (Standard 500, unter 600 dp ganze Breite), höchstens Breite − 16; bottom footer_bottom_offset (16).
    // Platz am Ende der Seite wie applyFooterPadding (Höhe + Abstand).
    for ((fv, fc) in footers) {
        val narrow = wDp < 600
        val maxW = wDp - 16
        val wFoot = when {
            fc.optBoolean("footer_full_width") -> if (narrow) maxW else wDp - 8
            else -> minOf(fc.optInt("footer_width", if (narrow) wDp else 500), maxW)
        }
        val off = fc.optInt("footer_bottom_offset", 16)
        holder.addView(fv, FrameLayout.LayoutParams(dpi(wFoot), WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dpi(off) })
        fv.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) col.setPadding(col.paddingLeft, col.paddingTop, col.paddingRight, dpi(rowGap) + (b - t) + dpi(off)) }
    }
    footer?.let {
        // Fußzeile wie hui-view-footer: hoechstens max_width (Standard 600), mittig, Rand 8 oben/unten; „sticky“
        // (bottom: row-gap 8): steht im Fluss nach den Abschnitten und bleibt beim Scrollen am unteren Rand über dem Inhalt
        val fW = minOf(view.optJSONObject("footer")?.optInt("max_width", 600) ?: 600, wDp - 2 * colGap)
        val fSide = ((wDp - fW) / 2).coerceAtLeast(colGap)
        val box = FrameLayout(this).apply { setPadding(dpi(fSide), dpi(8), dpi(fSide), dpi(8)) }
        box.addView(it, FrameLayout.LayoutParams(MATCH, WRAP))
        holder.addView(box, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))
        // wie hui-sections-view: Seite mindestens so hoch wie der Bildschirm, Fußzeile am Ende (Füller dazwischen)
        col.addView(View(this), LinearLayout.LayoutParams(MATCH, 0, 1f))
        val spacer = View(this)
        col.addView(spacer, LinearLayout.LayoutParams(MATCH, 0))
        col.setPadding(col.paddingLeft, col.paddingTop, col.paddingRight, 0)
        // sticky bottom: var(--row-gap), in hui-sections-view = --ha-view-sections-row-gap (24)
        val bottomGap = dpi(rowGap)
        fun place() {
            // Platz am Ende = Fußzeile + Abstand über dem unteren Rand (sticky bottom), sonst liegt sie am Ende über der letzten Karte
            val need = box.height + bottomGap
            if (spacer.layoutParams.height != need) { spacer.layoutParams = spacer.layoutParams.apply { height = need }; return }
            val flow = col.top + spacer.top - scroll.scrollY
            val stuck = holder.height - box.height - bottomGap
            box.translationY = minOf(flow, stuck).toFloat()
        }
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> place() }
        box.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
        holder.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
        col.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
    }
    return page
}

internal fun MainActivity.addStatus(root: FrameLayout) {
    val st = TextView(this).apply {
        textSize = 13f; setTextColor(Color.WHITE)
        background = roundBg(0xE6303540.toInt(), dpf(10f))   // Toast wie HA: unabhängig vom Theme
        setPadding(dpi(14), dpi(8), dpi(14), dpi(8))
        visibility = View.GONE
    }
    root.addView(st, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
        bottomMargin = dpi(80); marginStart = dpi(16); marginEnd = dpi(16)
    })
    status = st
    val d = View(this).apply {
        background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0xFFE53935.toInt()) }
        visibility = if (connected) View.GONE else View.VISIBLE
        setOnLongClickListener { showLog(); true }
    }
    root.addView(d, FrameLayout.LayoutParams(dpi(12), dpi(12), Gravity.TOP or Gravity.END).apply { topMargin = dpi(6); marginEnd = dpi(6) })
    dot = d
}

/**
 * Kopf einer Ansicht wie hui-view-header (ab 2.13, HP-094):
 * - layout: center (Standard; Titel und Badges mittig), start (linksbündig), responsive (ab 768 px Breite mit Titel:
 *   Titel links, Badges rechtsbündig in einer Zeile, unten bündig; schmaler wie start)
 * - badges_position: bottom (Standard) | top (Badges über dem Titel; responsive breit oben bündig)
 * - badges_wrap: wrap (Standard) | scroll (eine Zeile mit seitlichem Bildlauf; responsive breit wieder Umbruch)
 * Abstände wie .layout (gap 16px senkrecht, 8px waagrecht), Titel höchstens 700 px breit.
 */
internal fun MainActivity.viewHeader(header: JSONObject?, badges: org.json.JSONArray?, p: Panel, wDp: Int, viewKeys: Collection<String> = emptyList()): View? {
    val layout = header?.optString("layout")?.ifEmpty { null } ?: "center"
    val top = header?.optString("badges_position") == "top"
    val scroll = header?.optString("badges_wrap") == "scroll"
    val center = layout == "center"
    val card = header?.optJSONObject("card")?.let { c ->
        Theme.withVars(mapOf("card-text-align" to if (center) "center" else "start")) { Cards.create(c, p) } }
    val hasBadges = badges != null && badges.length() > 0
    // ab 2.27b7 (HP-079): Dynamic Badges sortieren sich in die Badge-Leiste ein; ohne Leiste wird eine angelegt
    val dyn = Notifications.dynOnView(viewKeys, hasBadges) || WhoBadge.inRow("dash")
    if (card == null && !hasBadges && !dyn) return null
    val row = layout == "responsive" && card != null && wDp >= 768
    val flow = if (hasBadges || dyn) (if (hasBadges) Badges.row(badges!!, p) else FlowRow(this))
        .also { f -> f.align = if (row) 1 else if (center) 0 else -1; f.nowrap = scroll && !row } else null
    val badgeView: View? = flow?.let { f ->
        if (!f.nowrap) f else android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
            addView(f, FrameLayout.LayoutParams(WRAP, WRAP))
        }
    }
    // ab 3.4.9a6: jede Badge-Leiste im Kopf lässt Platz für den Kreis „Am Display“ (auch ohne Dynamic Badges)
    flow?.let { Notifications.trackReserve(it) }
    val head = card?.let { c -> MaxWidthFrame(this, dpi(700)).apply { addView(c, FrameLayout.LayoutParams(MATCH, WRAP)) } }
    val box = LinearLayout(this).apply { orientation = if (row) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
    val parts = listOfNotNull(head, badgeView).let { if (top && !row) it.reversed() else it }
    parts.forEachIndexed { i, v ->
        val lp = if (row) LinearLayout.LayoutParams(0, WRAP, 1f).apply {
            if (i > 0) marginStart = dpi(8)
            gravity = if (top) android.view.Gravity.TOP else android.view.Gravity.BOTTOM
        } else {
            // Badges mit Umbruch füllen die Breite (FlowRow richtet selbst aus); Bildlauf und Titel nach layout ausrichten
            val w = if (v === flow) MATCH else WRAP
            LinearLayout.LayoutParams(if (v === head) MATCH else w, WRAP).apply {
                if (i > 0) topMargin = dpi(16)
                gravity = if (center) android.view.Gravity.CENTER_HORIZONTAL else android.view.Gravity.START
            }
        }
        box.addView(v, lp)
    }
    // Kopf nur für Dynamic Badges: ohne laufende Aktivität ausgeblendet
    if (dyn && flow != null) Notifications.registerHeader(flow, if (card == null && !hasBadges) box else null)
    return box
}

/** Visible sections + sidebar as a key; when it differs from the one the page was built with, rebuild the pages. */
private fun MainActivity.watchSectionLayout(view: JSONObject, secs: org.json.JSONArray, p: Panel) {
    val conds = org.json.JSONArray()
    for (i in 0 until secs.length()) secs.optJSONObject(i)?.optJSONArray("visibility")?.let { conds.put(it) }
    view.optJSONObject("sidebar")?.optJSONArray("visibility")?.let { conds.put(it) }
    if (conds.length() == 0) return
    fun key(): String = buildString {
        for (i in 0 until secs.length()) append(if (Visibility.eval(secs.optJSONObject(i)?.optJSONArray("visibility"), p, null)) '1' else '0')
        view.optJSONObject("sidebar")?.let { append(if (Visibility.eval(it.optJSONArray("visibility"), p, null)) 'S' else 's') }
    }
    val built = key()
    val ids = mutableSetOf<String>()
    Visibility.collectEntities(conds, ids)
    var requested = false
    for (id in ids) p.bind(id) {
        if (!requested && key() != built) { requested = true; requestRender("abschnitte", rebuild = true) }
    }
}
