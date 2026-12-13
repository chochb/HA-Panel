package io.github.chochb.hapanel

import android.animation.TimeAnimator
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableContainer
import android.util.LongSparseArray
import android.util.SparseArray
import android.view.View
import android.view.ViewGroup

/**
 * ab 3.2bX (Int#40): spielt card_mod-Animationen ([CssAnim]) an Karten und Symbolen ab, dazu animierte Bilder
 * (GIF/WebP). Je animierter View ein [TimeAnimator] (android.animation), gestartet beim Anhängen ans Fenster, beendet
 * beim Abhängen. Pausiert, solange die Einstellung „Animationen“ aus ist ([Screen.animations], Integration: `animations`),
 * der Bildschirmschoner läuft, der Bildschirm aus ist, die App im Hintergrund ist oder Android die Animationsdauer
 * auf 0 setzt (Entwickleroptionen/Bedienungshilfen). Je Bild nur Werte setzen und die betroffene View invalidieren;
 * höchstens 30 Bilder/s für Flächen und Symbolfarben, nicht sichtbare Views werden übersprungen.
 */
object CardAnims {
    /** Gemeinsame Steuerung (Animation oder animiertes Bild). */
    interface Ctl { fun update() }

    private val ctls = java.util.WeakHashMap<Ctl, Boolean>()

    /** App im Vordergrund (MainActivity onStart/onStop). */
    var foreground = true
        set(v) { if (field != v) { field = v; refresh() } }

    /** Dürfen Animationen gerade laufen? */
    fun allowed(ctx: android.content.Context): Boolean =
        Screen.animations && Screen.on && !Screen.saverShown && foreground && !scaleOff(ctx)

    private fun scaleOff(ctx: android.content.Context): Boolean = try {
        android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (e: Exception) { false }

    /** Zustand geändert (Einstellung, Schoner, Bildschirm, Vordergrund): alle Animationen starten bzw. anhalten. */
    fun refresh() {
        val l = synchronized(ctls) { ctls.keys.toList() }
        for (c in l) c.update()
    }

    private fun register(c: Ctl) { synchronized(ctls) { ctls[c] = true } }

    /** Kartenanimation (ha-card) an der Wurzel-View einer Karte. */
    fun card(v: View, pg: CssAnim.Program) { Driver(v, pg, null).also { register(it); it.init() } }

    /** Symbolanimation (ha-state-icon, ha-tile-icon, mushroom-shape-icon, ha-icon) an einem Symbol. */
    fun icon(v: IconView, pg: CssAnim.Program, glowBlur: Float?, glowColor: Int?) {
        Driver(v, pg, v).also { d ->
            if (glowBlur != null && glowBlur > 0f) { d.base[CssAnim.SHADOW][2] = glowBlur; CssAnim.premul(glowColor ?: android.graphics.Color.WHITE, d.base[CssAnim.SHADOW], 4) }
            register(d); d.init()
        }
    }

    private val drawables = java.util.WeakHashMap<View, DrawableCtl>()

    /** Animiertes Bild (AnimatedImageDrawable) in [v]: läuft nur, solange Animationen erlaubt sind (je View eine Steuerung). */
    fun drawable(v: View, d: Animatable) {
        drawables[v]?.let { c -> c.set(d); return }
        DrawableCtl(v, d).also { drawables[v] = it; register(it); it.init() }
    }

    /** Wird gerade eine Karte mit ha-card-Animation gebaut? Dann liefert [cardShape] immer eine [CardSurface]. */
    var buildingAnimated = false
        private set

    inline fun <T> building(animated: Boolean, block: () -> T): T {
        val old = buildingAnimated
        setBuilding(animated || old)
        try { return block() } finally { setBuilding(old) }
    }

    @PublishedApi internal fun setBuilding(v: Boolean) { buildingAnimated = v }

    private val animators = java.util.WeakHashMap<View, AnimatorCtl>()

    /**
     * Endlos-Animator einer Karte (z. B. button-card `spin`/`rotate`): läuft nur, solange [view] angehängt ist und
     * Animationen erlaubt sind; null beendet ihn. Je View eine Steuerung, ein neuer Animator ersetzt den alten.
     */
    fun animator(view: View, a: android.animation.Animator?) {
        animators[view]?.let { c -> c.set(a); return }
        if (a == null) return
        AnimatorCtl(view, a).also { animators[view] = it; register(it); it.init() }
    }

    private class AnimatorCtl(val view: View, private var a: android.animation.Animator?) : Ctl, View.OnAttachStateChangeListener {
        private var attached = false
        fun set(n: android.animation.Animator?) { if (n !== a) { a?.cancel(); a = n }; update() }
        fun init() { view.addOnAttachStateChangeListener(this); attached = view.isAttachedToWindow; update() }
        override fun onViewAttachedToWindow(v: View) { attached = true; update() }
        override fun onViewDetachedFromWindow(v: View) { attached = false; update() }
        override fun update() {
            val x = a ?: return
            val run = attached && allowed(view.context)
            if (run && !x.isStarted) x.start() else if (!run && x.isStarted) x.cancel()
        }
    }

    // ------------------------------------------------------------ Kartenfläche

    /** Werte der laufenden Animation für eine [CardSurface] (Schatten, Rahmen-, Flächenfarbe). */
    class SurfaceAnim {
        var shadow = false
        /** [x, y, blur, spread] in dp und Farbe vormultipliziert (wie [CssAnim.SHADOW]). */
        val sh = FloatArray(8)
        var border = false; var borderColor = 0
        var bg = false; var bgColor = 0

        // Schattenmasken (ALPHA_8, mit der Farbe gezeichnet) je gerundetem blur/spread/x/y; gilt für eine Kartengröße
        private val masks = LongSparseArray<Bitmap>()
        private var mw = -1; private var mh = -1; private var mr = -1f
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val dst = RectF()

        fun drawShadow(c: Canvas, rect: RectF, r: Float, density: Float) {
            val color = CssAnim.argb(sh, 4)
            if (color ushr 24 == 0 || rect.width() <= 0f || rect.height() <= 0f) return
            val w = rect.width().toInt(); val h = rect.height().toInt()
            if (w != mw || h != mh || r != mr) { masks.clear(); mw = w; mh = h; mr = r }
            val qb = Math.round(sh[2]).coerceIn(0, 255); val qs = Math.round(sh[3]).coerceIn(-127, 127)
            val qx = Math.round(sh[0]).coerceIn(-127, 127); val qy = Math.round(sh[1]).coerceIn(-127, 127)
            val key = qb.toLong() or ((qs + 128).toLong() shl 8) or ((qx + 128).toLong() shl 16) or ((qy + 128).toLong() shl 24)
            val ext = Math.ceil(((maxOf(Math.abs(qx), Math.abs(qy)) + qb * 1.5f + maxOf(qs, 0)) * density + 2f).toDouble()).toFloat()
            var bmp = masks.get(key)
            if (bmp == null) {
                if (masks.size() >= 40) masks.clear()
                bmp = Shadows.renderMask(rect.width(), rect.height(), minOf(r, rect.width() / 2f, rect.height() / 2f), qx.toFloat(), qy.toFloat(), qb.toFloat(), qs.toFloat(), density, ext)
                masks.put(key, bmp)
            }
            paint.color = color
            dst.set(rect.left - ext, rect.top - ext, rect.right + ext, rect.bottom + ext)
            c.drawBitmap(bmp, null, dst, paint)
        }
    }

    // ------------------------------------------------------------ Abspielen

    private class Driver(val view: View, val pg: CssAnim.Program, val icon: IconView?) : Ctl, View.OnAttachStateChangeListener, TimeAnimator.TimeListener {
        val base: Array<FloatArray> = Array(CssAnim.PROPS) { FloatArray(CssAnim.CHANNELS[it]).also { a -> CssAnim.identity(it, a) } }
        private val out = CssAnim.Out()
        private var animator: TimeAnimator? = null
        private var attached = false
        private var done = false
        private var elapsed = 0L
        private var lastFrame = -1000L
        private var based = false
        private val density = view.resources.displayMetrics.density
        // Fläche (Karte): Views mit CardSurface und deren Spalte, die die Außenschatten zeichnet
        private var surfaceView: View? = null
        private var surfaces: List<CardSurface> = emptyList()
        private var host: ShadowHost? = null
        private val surfAnim = SurfaceAnim()
        private val redraw = pg.has(CssAnim.SHADOW) || pg.has(CssAnim.BORDER) || pg.has(CssAnim.BACKGROUND) || pg.has(CssAnim.COLOR)
        private val minMs = if (redraw) 33L else 16L
        private val vis = Rect()
        private val colors = SparseArray<ColorStateList>()

        fun init() {
            view.addOnAttachStateChangeListener(this)
            if (view.isAttachedToWindow) { attached = true; update() }
        }

        override fun onViewAttachedToWindow(v: View) { attached = true; update() }
        override fun onViewDetachedFromWindow(v: View) { attached = false; update() }

        override fun update() {
            val run = attached && !done && allowed(view.context)
            if (run && animator == null) start()
            else if (!run && animator != null) stop(true)
        }

        private fun start() {
            if (!based) { captureBase(); based = true }
            if (icon == null && surfaces.isEmpty() && (pg.has(CssAnim.SHADOW) || pg.has(CssAnim.BORDER) || pg.has(CssAnim.BACKGROUND))) findSurfaces()
            host = surfaceView?.let { ShadowHost.of(it) }
            // Diagnose (einmal je Start): Kartenfläche gefunden? Schatten-Spalte vorhanden?
            if (icon == null) android.util.Log.i("HaPanelAnim", "card start props=${pg.props} surfaces=${surfaces.size} " +
                "bg=${view.background?.javaClass?.simpleName} host=${host != null} done=$done")
            lastFrame = -1000L
            animator = TimeAnimator().also { it.setTimeListener(this); it.start() }
        }

        private fun stop(reset: Boolean) {
            animator?.let { it.setTimeListener(null); it.cancel() }
            animator = null
            if (reset) { java.util.Arrays.fill(out.has, false); apply() }
        }

        override fun onTimeUpdate(a: TimeAnimator, total: Long, dt: Long) {
            elapsed += dt
            if (elapsed - lastFrame < minMs) return
            // nicht sichtbar (andere Seite, ausgeblendet, außerhalb des Bildes): keine Arbeit
            if (!view.isShown || !view.getGlobalVisibleRect(vis)) return
            lastFrame = elapsed
            if (icon != null && pg.has(CssAnim.COLOR)) CssAnim.premul(icon.baseColor, base[CssAnim.COLOR], 0)
            val running = CssAnim.frame(pg, elapsed.toFloat(), base, out)
            apply()
            if (!running) { done = true; stop(false) }
        }

        private fun captureBase() {
            base[CssAnim.OPACITY][0] = view.alpha
            base[CssAnim.TRANSFORM].let { t -> t[0] = view.scaleX; t[1] = view.scaleY; t[2] = view.rotation; t[3] = view.translationX / density; t[4] = view.translationY / density }
            if (icon != null) CssAnim.premul(icon.baseColor, base[CssAnim.COLOR], 0)
        }

        /** Erste View (Breitensuche, wenige Ebenen) mit CardSurface als Hintergrund (auch in StateListDrawable). */
        private fun findSurfaces() {
            val queue = ArrayDeque<Pair<View, Int>>(); queue.addLast(view to 0)
            while (queue.isNotEmpty()) {
                val (v, depth) = queue.removeFirst()
                val l = surfacesOf(v.background)
                if (l.isNotEmpty()) {
                    surfaceView = v; surfaces = l
                    l.first().let { s ->
                        s.shadows.firstOrNull { !it.inset }?.let { sh ->
                            base[CssAnim.SHADOW].let { b -> b[0] = sh.x; b[1] = sh.y; b[2] = sh.blur; b[3] = sh.spread; CssAnim.premul(sh.color, b, 4) }
                        }
                        CssAnim.premul(if (s.strokePx > 0) s.stroke else 0, base[CssAnim.BORDER], 0)
                        CssAnim.premul(s.fill, base[CssAnim.BACKGROUND], 0)
                    }
                    for (s in l) s.anim = surfAnim
                    return
                }
                if (v is ViewGroup && depth < 3) for (i in 0 until v.childCount) queue.addLast(v.getChildAt(i) to depth + 1)
            }
        }

        private fun surfacesOf(d: Drawable?): List<CardSurface> = when (d) {
            is CardSurface -> listOf(d)
            is DrawableContainer -> CardSurface.children[d]
                ?: (d.constantState as? DrawableContainer.DrawableContainerState)?.children?.filterIsInstance<CardSurface>()?.takeIf { it.isNotEmpty() }
                ?: listOfNotNull(d.current as? CardSurface)
            else -> emptyList()
        }

        /** Werte aus [out] (oder Grundwerte) auf die View setzen. */
        private fun apply() {
            val v = view
            if (pg.has(CssAnim.OPACITY)) v.alpha = (if (out.has[CssAnim.OPACITY]) out.v[CssAnim.OPACITY] else base[CssAnim.OPACITY])[0].coerceIn(0f, 1f)
            if (pg.has(CssAnim.TRANSFORM)) {
                val t = if (out.has[CssAnim.TRANSFORM]) out.v[CssAnim.TRANSFORM] else base[CssAnim.TRANSFORM]
                v.scaleX = t[0]; v.scaleY = t[1]; v.rotation = t[2]; v.translationX = t[3] * density; v.translationY = t[4] * density
            }
            if (icon != null) {
                if (pg.has(CssAnim.COLOR)) {
                    if (out.has[CssAnim.COLOR]) {
                        val c = CssAnim.argb(out.v[CssAnim.COLOR], 0) and 0xFCFCFCFC.toInt()
                        val csl = colors.get(c) ?: ColorStateList.valueOf(c).also { if (colors.size() >= 256) colors.clear(); colors.put(c, it) }
                        icon.setTextColor(csl)
                    } else if (icon.currentTextColor != icon.baseColor) icon.setTextColor(icon.baseColor)
                }
                if (pg.has(CssAnim.SHADOW)) {
                    val s = if (out.has[CssAnim.SHADOW]) out.v[CssAnim.SHADOW] else base[CssAnim.SHADOW]
                    val c = CssAnim.argb(s, 4)
                    if (s[2] > 0.05f && c ushr 24 != 0) icon.setShadowLayer(s[2] * density, s[0] * density, s[1] * density, c) else icon.setShadowLayer(0f, 0f, 0f, 0)
                }
                return
            }
            if (surfaces.isEmpty()) return
            val sa = surfAnim
            sa.shadow = pg.has(CssAnim.SHADOW) && out.has[CssAnim.SHADOW]
            if (sa.shadow) System.arraycopy(out.v[CssAnim.SHADOW], 0, sa.sh, 0, 8)
            sa.border = pg.has(CssAnim.BORDER) && out.has[CssAnim.BORDER]
            if (sa.border) sa.borderColor = CssAnim.argb(out.v[CssAnim.BORDER], 0)
            sa.bg = pg.has(CssAnim.BACKGROUND) && out.has[CssAnim.BACKGROUND]
            if (sa.bg) sa.bgColor = CssAnim.argb(out.v[CssAnim.BACKGROUND], 0)
            surfaceView?.invalidate()
            if (pg.has(CssAnim.SHADOW)) host?.invalidate()
        }
    }

    private class DrawableCtl(val view: View, private var d: Animatable) : Ctl, View.OnAttachStateChangeListener {
        private var attached = false
        fun set(n: Animatable) { if (n !== d) { if (d.isRunning) d.stop(); d = n }; update() }
        fun init() {
            view.addOnAttachStateChangeListener(this)
            attached = view.isAttachedToWindow
            update()
        }
        override fun onViewAttachedToWindow(v: View) { attached = true; update() }
        override fun onViewDetachedFromWindow(v: View) { attached = false; update() }
        override fun update() {
            val run = attached && allowed(view.context) && (view as? android.widget.ImageView)?.drawable === d
            if (run && !d.isRunning) d.start() else if (!run && d.isRunning) d.stop()
        }
    }
}
