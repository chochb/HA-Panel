package io.github.chochb.hapanel

import android.content.Context
import android.view.View
import android.view.ViewGroup

/**
 * ab 3.4.5b3 (HA-Panel#87): Zeile/Spalte mit Abschnitten der Sections-Ansicht. In HA ist ein ausgeblendeter Abschnitt
 * (alle Karten hidden) nicht im Raster, sein row-gap entfällt. Hier liegen Abschnitte in eigenen Zeilen-Layouts mit
 * Abstand oben: sind alle Abschnitte darin ausgeblendet, blendet sich die Zeile mit aus, sonst bliebe ihr Rand als Lücke.
 */
class SectionRow(ctx: Context, vertical: Boolean = false) : android.widget.LinearLayout(ctx) {
    private var selfHidden = false
    private val emptyCheck = android.view.ViewTreeObserver.OnGlobalLayoutListener { checkEmpty() }
    init { orientation = if (vertical) VERTICAL else HORIZONTAL; isBaselineAligned = false }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); viewTreeObserver.addOnGlobalLayoutListener(emptyCheck); checkEmpty() }
    override fun onDetachedFromWindow() { viewTreeObserver.removeOnGlobalLayoutListener(emptyCheck); super.onDetachedFromWindow() }
    private fun checkEmpty() {
        if (childCount == 0) return
        val empty = (0 until childCount).all { getChildAt(it).visibility == View.GONE }
        if (empty && visibility == View.VISIBLE) { selfHidden = true; visibility = View.GONE }
        else if (!empty && selfHidden) { selfHidden = false; visibility = View.VISIBLE }
    }
}

/**
 * 12-Spalten-Raster wie hui-section: Zeile --ha-section-grid-row-height (56), Abstände --ha-section-grid-column-gap
 * und --ha-section-grid-row-gap (je 8). Ausgeblendete Karten ruecken nach.
 */
class SectionGrid(ctx: Context, private val columns: Int = 12) : ViewGroup(ctx) {
    private val gap = ctx.dpf(Theme.len("var(--ha-section-grid-column-gap, 8px)") ?: 8f).toInt()
    private val rgap = ctx.dpf(Theme.len("var(--ha-section-grid-row-gap, 8px)") ?: 8f).toInt()
    private val rowH = ctx.dpf(Theme.len("var(--ha-section-grid-row-height, 56px)") ?: 56f).toInt()
    // Höhe fester Zeilen ungerundet rechnen (n × 56 + (n − 1) × 8), sonst fehlen je Zeile Bruchteile (X2: 92,75 → 92)
    private val rowHf = ctx.dpf(Theme.len("var(--ha-section-grid-row-height, 56px)") ?: 56f)
    private val rgapf = ctx.dpf(Theme.len("var(--ha-section-grid-row-gap, 8px)") ?: 8f)
    private val xs = ArrayList<Int>()
    private val ys = ArrayList<Int>()
    // ab 3.3.4b7 (Int#56): Karten, die beim Messen/Anordnen/Zeichnen einen Fehler warfen – bis zum Austausch gegen die
    // Fehlerkarte ([CardGuard.replace]) mit Höhe 0 übergangen, statt die App abstürzen zu lassen
    private val broken = HashSet<View>()

    private fun fail(c: View, phase: String, e: Exception) {
        if (!broken.add(c)) return
        CardGuard.record(CardGuard.typeOf(c), phase, e)
        CardGuard.replace(this, c)
    }

    override fun onViewRemoved(child: View?) { super.onViewRemoved(child); broken.remove(child) }

    private val cull = ScrollCull(this)
    override fun dispatchDraw(canvas: android.graphics.Canvas) { cull.beforeDraw(canvas); super.dispatchDraw(canvas) }

    override fun drawChild(canvas: android.graphics.Canvas, child: View, drawingTime: Long): Boolean {
        if (child in broken || cull.skip(canvas, child)) return false
        return try { super.drawChild(canvas, child, drawingTime) } catch (e: Exception) { fail(child, "draw", e); false }
    }

    class LP(val cols: Int, val rows: Int) : ViewGroup.LayoutParams(MATCH, WRAP)

    /**
     * Abschnitt wie hui-section ausblenden, wenn alle Karten ausgeblendet sind; der Rand des Abschnitts (Abstand
     * in der Ansicht) entfällt dann mit. Eigene Sichtbarkeit (visibility des Abschnitts) bleibt davon unberührt.
     */
    var hideWhenEmpty = false
    private var selfHidden = false

    // Sichtbarkeit der Karten ändert sich über Bedingungen: nach jedem Layout-Durchlauf prüfen (auch wenn der Abschnitt selbst ausgeblendet ist)
    private val emptyCheck = android.view.ViewTreeObserver.OnGlobalLayoutListener { checkEmpty() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (hideWhenEmpty) viewTreeObserver.addOnGlobalLayoutListener(emptyCheck); checkEmpty(); cull.attached() }
    override fun onDetachedFromWindow() { viewTreeObserver.removeOnGlobalLayoutListener(emptyCheck); cull.detached(); super.onDetachedFromWindow() }

    private fun checkEmpty() {
        if (!hideWhenEmpty) return
        val empty = (0 until childCount).all { getChildAt(it).visibility == View.GONE }
        if (empty && visibility == View.VISIBLE) { selfHidden = true; visibility = View.GONE }
        else if (!empty && selfHidden) { selfHidden = false; visibility = View.VISIBLE }
    }

    override fun generateDefaultLayoutParams(): ViewGroup.LayoutParams = LP(columns, 0)
    override fun checkLayoutParams(p: ViewGroup.LayoutParams?) = p is LP
    override fun generateLayoutParams(p: ViewGroup.LayoutParams?): ViewGroup.LayoutParams = LP(columns, 0)

    /**
     * Wie das CSS-Raster von hui-grid-section (HA 2026.11): grid-auto-rows auto, Platzierung zeilenweise ohne „dense“
     * (Cursor wandert nur vorwärts), Karten mit Zeilenzahl belegen so viele Spuren (feste Höhe, .fit-rows), Karten mit
     * Höhe „auto“ eine Spur und werden auf deren Höhe gestreckt. Spurhöhen nach dem CSS-Grid-Algorithmus ([trackSizes]).
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val colW = (w - (columns - 1) * gap) / columns.toFloat()
        xs.clear(); ys.clear()
        val n = childCount
        val place = GridMath.place(columns, (0 until n).map { i ->
            val c = getChildAt(i)
            if (c.visibility == View.GONE) null else (c.layoutParams as? LP ?: LP(columns, 0)).let { it.cols to it.rows }
        })
        val pr = IntArray(n) { place.cells[it]?.row ?: -1 }; val pc = IntArray(n) { place.cells[it]?.col ?: 0 }
        val prs = IntArray(n) { place.cells[it]?.rows ?: 0 }
        for (i in 0 until n) {
            val c = getChildAt(i)
            val cell = place.cells[i] ?: continue
            val lp = c.layoutParams as? LP ?: LP(columns, 0)
            val span = cell.span
            val cw = (colW * span + gap * (span - 1)).toInt()
            val hs = if (lp.rows > 0) MeasureSpec.makeMeasureSpec(Math.round(rowHf * lp.rows + rgapf * (lp.rows - 1)), MeasureSpec.EXACTLY)
            else MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            if (c in broken) continue
            try { c.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), hs) } catch (e: Exception) { fail(c, "measure", e) }
        }
        // Schutz: einmal (22.11.2026, X2) lieferte eine Karte im ersten Durchgang eine Höhe um 2^29 – Seite dann leer.
        // Solche Werte als 0 werten und mit Klasse protokollieren (Ursache offen).
        fun h(i: Int): Int { if (getChildAt(i) in broken) return 0
            val v = getChildAt(i).measuredHeight
            if (v > 100_000) { android.util.Log.w("HaPanelLog", "Kartenhöhe unplausibel: ${getChildAt(i).javaClass.simpleName} $v"); return 0 }
            return v }
        val tracks = GridMath.trackSizes(place.rowCount, rgap, (0 until n).filter { pr[it] >= 0 }.map { Triple(pr[it], prs[it], h(it)) })
        val top = IntArray(tracks.size + 1)
        for (t in tracks.indices) top[t + 1] = top[t] + tracks[t] + rgap
        for (i in 0 until n) {
            if (pr[i] < 0) { xs += 0; ys += 0; continue }
            val c = getChildAt(i)
            val lp = c.layoutParams as? LP ?: LP(columns, 0)
            // „auto“: wie align-items: stretch auf die Spurhöhe
            if (c !in broken && lp.rows <= 0 && c.measuredHeight < tracks[pr[i]])
                try { c.measure(MeasureSpec.makeMeasureSpec(c.measuredWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(tracks[pr[i]], MeasureSpec.EXACTLY)) }
                catch (e: Exception) { fail(c, "measure", e) }
            xs += (pc[i] * (colW + gap)).toInt(); ys += top[pr[i]]
        }
        val any = tracks.isNotEmpty()
        setMeasuredDimension(w, if (any) top[tracks.size] - rgap else 0)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == View.GONE || i >= xs.size || c in broken) continue
            try { c.layout(xs[i], ys[i], xs[i] + c.measuredWidth, ys[i] + c.measuredHeight) } catch (e: Exception) { fail(c, "layout", e) }
        }
    }
}

/**
 * Masonry-Ansicht wie hui-masonry-view (ab 3.3.5b3): Spalten nach Breite ([GridMath.masonryColumns], 300/600/900/1200 px),
 * je Spalte flex 1 bis höchstens 500 px, mittig; Karten mit margin 4 4 8 (unter 500 px seitlich 0), Spaltenreihe mit
 * 4 px Rand links/rechts. Einsortiert wird wie getColumnIndex nach getCardSize – hier aus der gemessenen Höhe
 * (eine Einheit 50 px, aufgerundet). HA sortiert nur beim Aufbau ein; damit Karten nicht springen, wenn sich später
 * eine Höhe ändert, gilt die Verteilung nach den ersten Sekunden (erste Zustände) fest, bis sich Spalten- oder
 * Kartenzahl ändert.
 */
class MasonryLayout(ctx: Context, private val widthDp: Int) : ViewGroup(ctx) {
    private val dens = ctx.resources.displayMetrics.density
    private val edge = ctx.dpi(4)
    private val mSide = if (widthDp <= 500) 0 else ctx.dpi(4)
    private val mTop = ctx.dpi(4)
    private val mBottom = ctx.dpi(8)
    private val maxCol = ctx.dpi(500)
    private var assign = IntArray(0)
    private var assignCols = -1
    private var attachedAt = 0L
    private var settlePosted = false
    private val xs = ArrayList<Int>()
    private val ys = ArrayList<Int>()
    private val broken = HashSet<View>()

    private fun fail(c: View, phase: String, e: Exception) {
        if (!broken.add(c)) return
        CardGuard.record(CardGuard.typeOf(c), phase, e)
        CardGuard.replace(this, c)
    }

    override fun onViewRemoved(child: View?) { super.onViewRemoved(child); broken.remove(child) }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (attachedAt == 0L) attachedAt = android.os.SystemClock.uptimeMillis(); cull.attached() }
    override fun onDetachedFromWindow() { cull.detached(); super.onDetachedFromWindow() }

    private val cull = ScrollCull(this)
    override fun dispatchDraw(canvas: android.graphics.Canvas) { cull.beforeDraw(canvas); super.dispatchDraw(canvas) }

    override fun drawChild(canvas: android.graphics.Canvas, child: View, drawingTime: Long): Boolean {
        if (child in broken || cull.skip(canvas, child)) return false
        return try { super.drawChild(canvas, child, drawingTime) } catch (e: Exception) { fail(child, "draw", e); false }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val n = childCount
        val cols = GridMath.masonryColumns(widthDp, n)
        // Messbreite: alle Spalten gleich breit, solange noch keine leer ist (wie #columns.placing)
        val inner = w - 2 * edge
        val colW0 = minOf(maxCol, inner / cols)
        for (i in 0 until n) {
            val c = getChildAt(i)
            if (c.visibility == View.GONE || c in broken) continue
            try { c.measure(MeasureSpec.makeMeasureSpec(maxOf(0, colW0 - 2 * mSide), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)) }
            catch (e: Exception) { fail(c, "measure", e) }
        }
        val settling = attachedAt == 0L || android.os.SystemClock.uptimeMillis() - attachedAt < SETTLE_MS
        if (settling || cols != assignCols || assign.size != n) {
            assign = GridMath.masonryAssign(cols, (0 until n).map { i ->
                val c = getChildAt(i)
                if (c.visibility == View.GONE || c in broken) null
                else { val h = c.measuredHeight.takeIf { it in 0..100_000 } ?: 0; Math.ceil(h / dens / 50.0).toInt().coerceAtLeast(1) }
            })
            assignCols = cols
        }
        // leere Spalten fallen weg (flex-grow 0); die übrigen teilen sich die Breite, höchstens 500 px, mittig
        val used = (0 until cols).filter { k -> (0 until n).any { assign[it] == k && getChildAt(it).visibility != View.GONE && getChildAt(it) !in broken } }
        val vis = maxOf(1, used.size)
        val colW = minOf(maxCol, inner / vis)
        val left = edge + (inner - colW * vis) / 2
        val bottoms = IntArray(cols)
        xs.clear(); ys.clear()
        for (i in 0 until n) {
            val c = getChildAt(i)
            val k = assign[i]
            if (c.visibility == View.GONE || c in broken) { xs += 0; ys += 0; continue }
            if (colW != colW0) try { c.measure(MeasureSpec.makeMeasureSpec(maxOf(0, colW - 2 * mSide), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)) }
                catch (e: Exception) { fail(c, "measure", e); xs += 0; ys += 0; continue }
            val slot = used.indexOf(k).coerceAtLeast(0)
            xs += left + slot * colW + mSide
            ys += bottoms[k] + mTop
            bottoms[k] += mTop + c.measuredHeight.coerceIn(0, 100_000) + mBottom
        }
        setMeasuredDimension(w, bottoms.maxOrNull() ?: 0)
        if (settling && !settlePosted) { settlePosted = true; postDelayed({ requestLayout() }, SETTLE_MS) }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == View.GONE || i >= xs.size || c in broken) continue
            try { c.layout(xs[i], ys[i], xs[i] + c.measuredWidth, ys[i] + c.measuredHeight) } catch (e: Exception) { fail(c, "layout", e) }
        }
    }

    private companion object { const val SETTLE_MS = 2500L }
}

/**
 * Zeilenumbruch fuer Badges (hui-view-badges: flex-wrap, justify-content --badges-aligmnent, gap 8).
 * align: -1 Anfang, 0 Mitte (Standard), 1 Ende. nowrap (ab 2.13, HP-094 badges_wrap: scroll): eine Zeile in
 * voller Inhaltsbreite, der Bildlauf kommt vom umgebenden HorizontalScrollView.
 */
class FlowRow(ctx: Context) : ViewGroup(ctx) {
    private val gap = ctx.dpi(8)
    private val pos = ArrayList<IntArray>()
    var align = 0
        set(v) { if (field != v) { field = v; requestLayout() } }
    var nowrap = false
        set(v) { if (field != v) { field = v; requestLayout() } }
    /** ab 3.4.5 (HP-155): höchstens so viele Zeilen (0 = beliebig); was nicht passt, bleibt unsichtbar (0×0). */
    var maxRows = 0
        set(v) { if (field != v) { field = v; requestLayout() } }
    /** Zeilen, die der Inhalt ohne [maxRows] bräuchte (nach dem letzten Messen). */
    var lineCount = 0; private set
    /** Kinder, die wegen [maxRows] nicht gezeigt werden. */
    var hiddenCount = 0; private set
    /** ab 3.4.9a5: freier Rand [links, oben, rechts] in px, z. B. Platz für den Kreis „Am Display“ (Padding kennt FlowRow bewusst nicht). */
    var reserve = intArrayOf(0, 0, 0)
        set(v) { if (!field.contentEquals(v)) { field = v.copyOf(); requestLayout() } }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val full = MeasureSpec.getSize(widthMeasureSpec)
        val avail = (full - reserve[0] - reserve[2]).coerceAtLeast(0)
        pos.clear()
        val rows = ArrayList<MutableList<Int>>()
        var cur = mutableListOf<Int>()
        var x = 0
        val childW = if (nowrap || mode == MeasureSpec.UNSPECIFIED) MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            else MeasureSpec.makeMeasureSpec(avail, MeasureSpec.AT_MOST)
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == View.GONE) continue
            c.measure(childW, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (!nowrap && mode != MeasureSpec.UNSPECIFIED && x > 0 && x + c.measuredWidth > avail) { rows += cur; cur = mutableListOf(); x = 0 }
            cur += i
            x += c.measuredWidth + gap
        }
        if (cur.isNotEmpty()) rows += cur
        lineCount = rows.size
        hiddenCount = if (maxRows > 0 && rows.size > maxRows) rows.drop(maxRows).sumOf { it.size } else 0
        if (maxRows > 0) while (rows.size > maxRows) rows.removeAt(rows.size - 1)
        val widest = rows.maxOfOrNull { r -> r.sumOf { getChildAt(it).measuredWidth } + gap * (r.size - 1) } ?: 0
        // nowrap/UNSPECIFIED: so breit wie der Inhalt, sonst die angebotene Breite (Ausrichtung je Zeile)
        val w = if (nowrap || mode == MeasureSpec.UNSPECIFIED) widest else avail
        var y = reserve[1]
        for (r in rows) {
            val rowW = r.sumOf { getChildAt(it).measuredWidth } + gap * (r.size - 1)
            var cx = reserve[0] + when { align < 0 -> 0; align > 0 -> w - rowW; else -> (w - rowW) / 2 }.coerceAtLeast(0)
            val rh = r.maxOf { getChildAt(it).measuredHeight }
            for (i in r) {
                val c = getChildAt(i)
                pos += intArrayOf(i, cx, y)
                cx += c.measuredWidth + gap
            }
            y += rh + gap
        }
        setMeasuredDimension(w + reserve[0] + reserve[2], if (rows.isEmpty()) 0 else y - gap)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val shown = HashSet<Int>()
        for (p in pos) {
            val c = getChildAt(p[0])
            shown += p[0]
            c.layout(p[1], p[2], p[1] + c.measuredWidth, p[2] + c.measuredHeight)
        }
        if (hiddenCount > 0) for (i in 0 until childCount) if (i !in shown) getChildAt(i).layout(0, 0, 0, 0)
    }
}

/** Rahmen mit Höchstbreite (CSS max-width), z. B. Titel im Kopf der Ansicht (700 px); mittig bzw. am Anfang je nach gravity. */
class MaxWidthFrame(ctx: Context, private val maxW: Int) : android.widget.FrameLayout(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val spec = if (mode == MeasureSpec.UNSPECIFIED || w > maxW) MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.EXACTLY) else widthMeasureSpec
        super.onMeasure(spec, heightMeasureSpec)
    }
}

/**
 * ab 3.4.7b6 (HA-Panel#94): Hintergrund eines Abschnitts wie hui-section-background/section-container (HA 2026.12):
 * Option `background` am Abschnitt (true oder {color, opacity}). Fläche --ha-section-background-color bzw.
 * --secondary-background-color (color über computeCssColor), Deckkraft opacity % (Standard 50), Rand 8
 * (--ha-space-2), Rundung --ha-section-border-radius (16). Die Fläche liegt hinter dem Abschnitt, die Karten
 * bleiben voll deckend. Ist der Abschnitt ausgeblendet, blendet sich die Fläche mit aus.
 */
class SectionBox(ctx: Context, val grid: SectionGrid, bg: Any?, theme: String?) : android.widget.FrameLayout(ctx) {
    private val emptyCheck = android.view.ViewTreeObserver.OnGlobalLayoutListener { follow() }
    init {
        val o = bg as? org.json.JSONObject
        val color = Theme.withVars(Theme.themeVars(theme.orEmpty())) {
            o?.optString("color")?.trim()?.takeIf { it.isNotEmpty() && it != "null" }?.let { StateColor.named(it) }
                ?: Theme.color(arrayOf("ha-section-background-color", "secondary-background-color"), C.BTN)
        }
        val opacity = (o?.opt("opacity") as? Number)?.toFloat()?.coerceIn(0f, 100f) ?: DEFAULT_OPACITY
        val alpha = (android.graphics.Color.alpha(color) * opacity / 100f + 0.5f).toInt().coerceIn(0, 255)
        val radius = ctx.dpf(Theme.len("var(--ha-section-border-radius, 16px)") ?: 16f)
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(android.graphics.Color.argb(alpha, android.graphics.Color.red(color), android.graphics.Color.green(color), android.graphics.Color.blue(color)))
            cornerRadius = radius
        }
        val pad = ctx.dpi(8)
        setPadding(pad, pad, pad, pad)
        addView(grid, android.widget.FrameLayout.LayoutParams(MATCH, WRAP))
        visibility = grid.visibility
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); viewTreeObserver.addOnGlobalLayoutListener(emptyCheck); follow() }
    override fun onDetachedFromWindow() { viewTreeObserver.removeOnGlobalLayoutListener(emptyCheck); super.onDetachedFromWindow() }
    private fun follow() { val v = if (grid.visibility == View.GONE) View.GONE else View.VISIBLE; if (visibility != v) visibility = v }

    companion object {
        const val DEFAULT_OPACITY = 50f
        /** HA resolveSectionBackground: true → {}, false/fehlend → keiner, Objekt → Objekt. */
        fun has(s: org.json.JSONObject): Boolean = when (val b = s.opt("background")) {
            is Boolean -> b
            is org.json.JSONObject -> true
            else -> false
        }
    }
}
