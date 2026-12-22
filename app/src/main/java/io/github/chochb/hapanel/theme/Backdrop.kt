package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import java.util.WeakHashMap
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Seitenhintergrund und „Glas“ wie im HA-Frontend, allgemein aus Theme-Variablen:
 *  - `lovelace-background` (bzw. Ansicht/Dashboard `background`): Farbe, `linear-gradient(...)`, `url(...)`
 *    mit cover/contain; darunter `primary-background-color`. Bild „fixed“: bezogen auf die Wurzel der Seite.
 *  - `ha-card-backdrop-filter`: blur(), saturate(), contrast(), brightness() – Android 8.1 kennt kein
 *    backdrop-filter; nachgebildet, indem Karten mit durchscheinendem Hintergrund den passenden Ausschnitt
 *    eines vorab weichgezeichneten Hintergrundbilds unter ihre Fläche zeichnen. Was hinter der Karte sonst
 *    liegt (andere Karten), wird nicht weichgezeichnet.
 */
object Backdrop {
    class Grad(val angle: Float, val colors: IntArray, val pos: FloatArray?)
    class Spec(val color: Int?, val grad: Grad?, val url: String?, val contain: Boolean, val opacity: Float = 1f) {
        /** Grundfarbe darunter (primary-background-color), beim Erzeugen gelesen – damit gilt auch das Theme einer Ansicht. */
        val base: Int = C.BG
    }
    class Filter(val blur: Float, val saturate: Float, val contrast: Float, val brightness: Float) {
        val key get() = "$blur|$saturate|$contrast|$brightness"
    }

    private val main = Handler(Looper.getMainLooper())
    private val roots = WeakHashMap<View, Boolean>()
    private val glassViews = WeakHashMap<View, Boolean>()
    @Volatile private var loadedUrl: String? = null
    @Volatile private var loading: String? = null
    @Volatile private var bitmap: Bitmap? = null
    @Volatile private var blurred: Bitmap? = null
    @Volatile private var blurKey: String? = null
    private var installed = false
    /** Geladene Bilder je Adresse (Theme-Wechsel ohne Neuladen), höchstens 2. */
    private val images = object : LinkedHashMap<String, Bitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Bitmap>?) = size > 2
    }
    @Volatile private var failedAt = 0L

    /** Nach dem Laden eines Bildes (Hauptthread): Seite neu aufbauen. */
    var onLoaded: (() -> Unit)? = null

    /**
     * Glasflächen neu zeichnen. Nötig, wenn sich die Lage einer Seite ohne Scrollen ändert (Einblenden beim
     * Wischen per translationX): Android zeichnet dabei nicht neu, das Glas zeigte sonst den Ausschnitt der
     * Startlage (bis zu 25 % Bildschirmbreite versetzt).
     */
    fun invalidateGlass() { for (v in glassViews.keys.toList()) v.invalidate() }

    /** Einmal je Fenster: beim Scrollen die Glasflächen neu zeichnen (Ausschnitt wandert). */
    fun install(decor: View) {
        if (installed) return
        installed = true
        // ab 3.4b3: nur Glasflächen, die jetzt (teilweise) auf dem Schirm liegen – vorher alle (lange Seiten, vorgeladene
        // Ansichten); jede wurde je Scrollbild neu aufgezeichnet (XL: ~180 ms je Bild). Eine Fläche, die erst später
        // hereinscrollt, liegt in jenem Bild auf dem Schirm und wird dann neu gezeichnet.
        val vis = android.graphics.Rect()
        decor.viewTreeObserver.addOnScrollChangedListener {
            android.os.Trace.beginSection("hp:glassScroll")
            try {
                val it = glassViews.keys.iterator()
                while (it.hasNext()) {
                    val v = it.next() ?: continue
                    if (!v.isAttachedToWindow) { it.remove(); continue }
                    if (v.isShown && v.getGlobalVisibleRect(vis)) v.invalidate()
                }
            } finally { android.os.Trace.endSection() }
        }
    }

    // ---------------------------------------------------------------- Auswertung

    /** Hintergrund der Seite: Ansicht-/Dashboard-`background` vor `lovelace-background`. */
    fun spec(viewBg: Any?): Spec {
        when (viewBg) {
            is String -> if (viewBg.isNotBlank()) return parse(Theme.expand(viewBg, 0))
            is org.json.JSONObject -> viewBg.optString("image").ifEmpty { null }?.let { img ->
                return Spec(null, null, Images.abs(img), viewBg.optString("size") == "contain",
                    (viewBg.optDouble("opacity", 100.0) / 100.0).toFloat().coerceIn(0f, 1f))
            }
        }
        val raw = Theme.raw("lovelace-background") ?: return parse("")
        val sp = parse(Theme.expand(raw, 0))
        // ab 2.29 (HP-109): ungültiges url(…) (z. B. url(''…'')) verwirft auch der Browser – gleiche Wirkung, kein Befund
        val ex = Theme.expand(raw, 0)
        if (sp.color == null && sp.grad == null && sp.url == null && ex.isNotBlank() && !ex.contains("url(")) Theme.noteUnparsed("lovelace-background", raw)
        return sp
    }

    fun parse(v: String): Spec {
        val s = v.trim()
        if (s.isEmpty()) return Spec(null, null, null, false)
        val url = Regex("url\\(\\s*['\"]?([^'\")]+)['\"]?\\s*\\)").find(s)?.groupValues?.get(1)?.let { Images.abs(it) }
        val grad = Regex("linear-gradient\\((.*)\\)").find(s)?.groupValues?.get(1)?.let { gradient(it) }
        val contain = Regex("\\bcontain\\b").containsMatchIn(s)
        val color = if (url == null && grad == null) Theme.parse(s) else
            Theme.splitTop(s, ' ').firstNotNullOfOrNull { t -> if (t.contains("(") && !t.startsWith("rgb") && !t.startsWith("hsl") && !t.startsWith("color-mix")) null else Theme.parse(t) }
        return Spec(color, grad, url, contain)
    }

    private fun gradient(inner: String): Grad? {
        val parts = Theme.splitTop(inner, ',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        var angle = 180f
        var stops = parts
        val first = parts[0]
        when {
            first.endsWith("deg") -> { angle = first.removeSuffix("deg").toFloatOrNull() ?: 180f; stops = parts.drop(1) }
            first.endsWith("turn") -> { angle = (first.removeSuffix("turn").toFloatOrNull() ?: 0.5f) * 360f; stops = parts.drop(1) }
            first.startsWith("to ") -> {
                angle = when (first.removePrefix("to ").trim()) {
                    "top" -> 0f; "right" -> 90f; "bottom" -> 180f; "left" -> 270f
                    "top right", "right top" -> 45f; "bottom right", "right bottom" -> 135f
                    "bottom left", "left bottom" -> 225f; "top left", "left top" -> 315f
                    else -> 180f
                }
                stops = parts.drop(1)
            }
        }
        val colors = ArrayList<Int>(); val pos = ArrayList<Float?>()
        for (st in stops) {
            val toks = Theme.splitTop(st, ' ').filter { it.isNotEmpty() }
            val c = Theme.parse(toks.firstOrNull() ?: continue) ?: continue
            colors += c
            pos += toks.getOrNull(1)?.takeIf { it.endsWith("%") }?.removeSuffix("%")?.toFloatOrNull()?.div(100f)
        }
        if (colors.size < 2) return null
        val p = if (pos.all { it != null }) pos.map { it!! }.toFloatArray() else null
        return Grad(angle, colors.toIntArray(), p)
    }

    fun filter(name: String = "ha-card-backdrop-filter"): Filter? {
        val v = Theme.raw(name)?.let { Theme.expand(it, 0) } ?: return null
        return filterOf(v)?.takeIf { it.blur > 0f }
    }

    /** CSS-Filterliste (blur, saturate, contrast, brightness) auswerten; null bei none/leer/ohne Wirkung. */
    fun filterOf(expr: String): Filter? {
        val v = Theme.expand(expr, 0).trim()
        if (v.isEmpty() || v == "none" || v == "unset" || v == "initial") return null
        fun fn(name: String): String? = Regex("$name\\(([^)]*)\\)").find(v)?.groupValues?.get(1)?.trim()
        fun num(s: String?, def: Float): Float = s?.let { if (it.endsWith("%")) it.dropLast(1).toFloatOrNull()?.div(100f) else it.removeSuffix("px").toFloatOrNull() } ?: def
        val blur = Theme.len(fn("blur") ?: "0") ?: 0f
        val f = Filter(blur, num(fn("saturate"), 1f), num(fn("contrast"), 1f), num(fn("brightness"), 1f))
        return if (f.blur <= 0f && f.saturate == 1f && f.contrast == 1f && f.brightness == 1f) null else f
    }

    // ---------------------------------------------------------------- Bild laden, weichzeichnen

    /** Vor dem Aufbau aufrufen: lädt bei Bedarf das Bild bzw. rechnet die Unschärfe neu. */
    fun prepare(ctx: Context, spec: Spec) {
        val url = spec.url
        if (url == null) { bitmap = null; blurred = null; loadedUrl = null; loading = null; return }
        // relative Adresse (/local/…) erst nach dem Verbinden laden (vorher keine HA-Adresse; nächster Aufbau holt es nach)
        if (!url.startsWith("http") && Images.baseUrl.isEmpty()) return
        val dm = ctx.resources.displayMetrics
        if (url != loadedUrl) {
            synchronized(images) { images[url] }?.let { cached ->
                bitmap = cached; loadedUrl = url; blurred = null; blurKey = null
                makeBlur(dm.density)
                return
            }
            if (loading == url) return
            if (System.currentTimeMillis() - failedAt < 30_000 && loading == null && bitmap == null && loadedUrl == "!$url") return
            loading = url
            Images.fetch(url) { bytes ->
                val bmp = try { bytes?.let { decodeCover(it, dm.widthPixels, dm.heightPixels) } } catch (e: Throwable) { null }
                if (bmp == null) {
                    AppLog.add("Hintergrundbild nicht ladbar: $url")
                    failedAt = System.currentTimeMillis(); loadedUrl = "!$url"
                } else {
                    AppLog.add("Hintergrundbild geladen: ${bmp.width}×${bmp.height}")
                    synchronized(images) { images[url] = bmp }
                    if (loading == url) { bitmap = bmp; loadedUrl = url; blurred = null; blurKey = null; makeBlur(dm.density) }
                }
                loading = null
                main.post { onLoaded?.invoke() }
            }
            return
        }
        if (filter()?.key != blurKey) makeBlur(ctx.resources.displayMetrics.density)
    }

    /**
     * Bild für eine Fläche w×h „cover“ vorbereiten: mittigen Ausschnitt im Seitenverhältnis der Fläche
     * dekodieren (BitmapRegionDecoder, verkleinert per inSampleSize) und auf w×h skalieren.
     * Vorher wurde das ganze Bild geladen (3000×2000 = 24 MB) – das machte das Display träge.
     */
    private fun decodeCover(b: ByteArray, w: Int, h: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        val bw = o.outWidth; val bh = o.outHeight
        if (bw <= 0 || bh <= 0) return null
        val target = w.toFloat() / h
        val region = if (bw.toFloat() / bh > target) {
            val cw = (bh * target).toInt(); android.graphics.Rect((bw - cw) / 2, 0, (bw + cw) / 2, bh)
        } else {
            val ch = (bw / target).toInt(); android.graphics.Rect(0, (bh - ch) / 2, bw, (bh + ch) / 2)
        }
        var s = 1
        while (region.width() / (s * 2) >= w && region.height() / (s * 2) >= h) s *= 2
        @Suppress("DEPRECATION")
        val part = android.graphics.BitmapRegionDecoder.newInstance(b, 0, b.size, false)
            .decodeRegion(region, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        if (part.width == w && part.height == h) return part
        val out = Bitmap.createScaledBitmap(part, w, h, true)
        if (out !== part) part.recycle()
        return out
    }

    private fun makeBlur(density: Float) {
        val src = bitmap
        val f = filter()
        if (src == null || f == null) { blurred = null; blurKey = f?.key; return }
        blurred = blur(src, f, density)
        blurKey = f.key
    }

    /** Hintergrundbild mit CSS-Filter (saturate/contrast/brightness, blur) in Viertelauflösung. */
    private fun blur(src: Bitmap, f: Filter, density: Float, k: Int = 4, screenW: Int = src.width): Bitmap {
        val small = if (k == 1) src else Bitmap.createScaledBitmap(src, max(1, src.width / k), max(1, src.height / k), true)
        // Farbe (saturate/contrast/brightness) wie CSS-Filter
        val out = Bitmap.createBitmap(small.width, small.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(small, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = colorFilter(f) })
        // Radius in Bildpunkten des verkleinerten Bildes (Ausgangsbild etwa in Bildschirmgröße)
        val scale = screenW.toFloat() / out.width.toFloat()
        if (f.blur > 0f) boxBlur(out, (f.blur * density / scale).toInt().coerceIn(1, 40), 3)
        return out
    }

    // ---------------------------------------------------------------- Dialoge

    private var dialogBlurred: Bitmap? = null
    private var dialogKey: String? = null
    private var dialogSrc: Bitmap? = null

    /** Filter der Dialogfläche: ha-bottom-sheet-surface-backdrop-filter → ha-dialog-surface-backdrop-filter. */
    private fun dialogFilter(): Filter? = filter("ha-bottom-sheet-surface-backdrop-filter") ?: filter("ha-dialog-surface-backdrop-filter")

    /**
     * Fläche eines Dialogs (eigenes Fenster) wie die Dialoge im Frosted-Glass-Theme: unter einer durchscheinenden
     * Füllung das weichgezeichnete Hintergrundbild, ausgerichtet an der Bildschirmlage (der Seitenhintergrund ist „fixed“).
     * radii wie GradientDrawable (8 Werte, px).
     */
    fun dialogSurface(fill: Int, radii: FloatArray, filter: Filter? = null, useDialogFilter: Boolean = true): Drawable = object : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val path = Path()
        override fun draw(c: Canvas) {
            path.reset(); path.addRoundRect(RectF(bounds), radii, Path.Direction.CW)
            val src = bitmap
            val f = if (useDialogFilter) dialogFilter() else filter
            val v = viewOf(this)
            val sb = if ((fill ushr 24) < 255 && f != null && v != null) snapBlurred(f, v.resources.displayMetrics.density) else null
            if (sb != null && v != null) {
                // Momentaufnahme des Fensters dahinter: auch Karten werden weichgezeichnet (wie backdrop-filter)
                val loc = IntArray(2); v.getLocationOnScreen(loc)
                c.save(); c.clipPath(path)
                c.translate(bounds.left - loc[0].toFloat(), bounds.top - loc[1].toFloat())
                paint.color = Color.BLACK; paint.alpha = 255
                c.drawBitmap(sb, null, RectF(0f, 0f, snapW.toFloat(), snapH.toFloat()), paint)
                scrimColor?.let { c.drawColor(it) }
                c.restore()
            } else if ((fill ushr 24) < 255 && src != null && f != null && v != null) {
                if (dialogKey != f.key || dialogSrc !== src || dialogBlurred == null) { dialogBlurred = blur(src, f, v.resources.displayMetrics.density); dialogKey = f.key; dialogSrc = src }
                val bl = dialogBlurred!!
                val loc = IntArray(2); v.getLocationOnScreen(loc)
                val dm = v.resources.displayMetrics
                val w = dm.widthPixels.toFloat(); val h = dm.heightPixels.toFloat()
                val s = max(w / bl.width, h / bl.height)
                val bw = bl.width * s; val bh = bl.height * s
                c.save(); c.clipPath(path)
                c.translate(bounds.left - loc[0].toFloat(), bounds.top - loc[1].toFloat())
                // Paint trägt nach dem ersten Zeichnen die Füllfarbe (mit Alpha) – Bild immer deckend zeichnen
                paint.color = Color.BLACK; paint.alpha = 255
                c.drawBitmap(bl, null, RectF((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2), paint)
                c.restore()
            }
            paint.color = fill
            c.drawPath(path, paint)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    // ---------------------------------------------------------------- Hinter Dialogen: Momentaufnahme

    @Volatile private var snap: Bitmap? = null
    private var snapW = 0
    private var snapH = 0
    private var snapUsers = 0
    private val snapBlur = HashMap<String, Bitmap>()

    /** Fenster der Activity in Viertelauflösung (Software-Zeichnung) – das, was hinter einem Dialog liegt. */
    private fun takeSnap(root: View): Bitmap? = try {
        if (root.width <= 0 || root.height <= 0) null else {
            val b = Bitmap.createBitmap(max(1, root.width / 4), max(1, root.height / 4), Bitmap.Config.ARGB_8888)
            val c = Canvas(b); c.scale(b.width.toFloat() / root.width, b.height.toFloat() / root.height); root.draw(c); b
        }
    } catch (e: Throwable) { AppLog.add("Momentaufnahme fehlgeschlagen: ${e.message}"); null }

    private fun snapBlurred(f: Filter, density: Float): Bitmap? {
        val s = snap ?: return null
        return synchronized(snapBlur) { snapBlur.getOrPut(f.key) { blur(s, f, density, 1, snapW) } }
    }

    /**
     * Abdunklung hinter einem Dialog wie CSS: backdrop-filter über dem, was dahinter liegt (Momentaufnahme beim
     * Öffnen), darüber die Farbe. Liegt als Overlay auf dem Fenster der Activity. Rückgabe: Aufräumen beim Schließen.
     * Ohne Farbe und Filter bleibt die Seite unverändert (wie HA: scrim transparent / none).
     */
    /**
     * Farbe der aktiven Abdunklung: Pop-up-Flächen mit backdrop-filter sehen in HA die Seite samt Abdunklung
     * (.bubble-backdrop liegt darunter), die Momentaufnahme hier enthält sie nicht – dialogSurface legt sie darüber.
     */
    @Volatile var scrimColor: Int? = null

    fun scrim(act: android.app.Activity, color: Int?, filterExpr: String?): () -> Unit {
        val root = act.window.decorView
        scrimColor = color?.takeIf { Color.alpha(it) > 0 }
        if (snapUsers++ == 0) { snap = takeSnap(root); snapW = root.width; snapH = root.height; synchronized(snapBlur) { snapBlur.clear() } }
        val f = filterExpr?.let { filterOf(it) }
        val density = act.resources.displayMetrics.density
        val d = object : Drawable() {
            private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            override fun draw(c: Canvas) {
                if (f != null) snapBlurred(f, density)?.let { c.drawBitmap(it, null, RectF(bounds), paint) }
                if (color != null && Color.alpha(color) > 0) c.drawColor(color)
            }
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(cf: ColorFilter?) {}
            @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
        }
        d.setBounds(0, 0, root.width, root.height)
        root.overlay.add(d)
        var done = false
        return {
            if (!done) {
                done = true
                root.overlay.remove(d)
                scrimColor = null
                if (--snapUsers == 0) { snap = null; synchronized(snapBlur) { snapBlur.clear() } }
            }
        }
    }

    private fun colorFilter(f: Filter): ColorFilter {
        val m = ColorMatrix().apply { setSaturation(f.saturate) }
        val c = f.contrast; val b = f.brightness
        val t = (1f - c) * 127.5f
        m.postConcat(ColorMatrix(floatArrayOf(c * b, 0f, 0f, 0f, t, 0f, c * b, 0f, 0f, t, 0f, 0f, c * b, 0f, t, 0f, 0f, 0f, 1f, 0f)))
        return ColorMatrixColorFilter(m)
    }

    /** Kastenunschärfe, mehrfach angewendet ≈ Gauß. */
    private fun boxBlur(bmp: Bitmap, r: Int, passes: Int) {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        val tmp = IntArray(w * h)
        repeat(passes) {
            pass(px, tmp, w, h, r, true)
            pass(tmp, px, w, h, r, false)
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val n = if (horizontal) w else h
        val lines = if (horizontal) h else w
        val div = 2 * r + 1
        for (l in 0 until lines) {
            var sa = 0; var sr = 0; var sg = 0; var sb = 0
            fun at(i: Int): Int { val c = i.coerceIn(0, n - 1); return src[if (horizontal) l * w + c else c * w + l] }
            for (i in -r..r) { val c = at(i); sa += c ushr 24; sr += (c shr 16) and 255; sg += (c shr 8) and 255; sb += c and 255 }
            for (i in 0 until n) {
                dst[if (horizontal) l * w + i else i * w + l] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val a = at(i + r + 1); val d = at(i - r)
                sa += (a ushr 24) - (d ushr 24); sr += ((a shr 16) and 255) - ((d shr 16) and 255)
                sg += ((a shr 8) and 255) - ((d shr 8) and 255); sb += (a and 255) - (d and 255)
            }
        }
    }

    // ---------------------------------------------------------------- Zeichnen

    /** Lage einer View in ihrer Seitenwurzel (oder null ohne Wurzel, z. B. in Dialogen). */
    private fun offset(v: View): Pair<View, FloatArray>? {
        var x = 0f; var y = 0f
        var cur: View = v
        while (true) {
            if (roots.containsKey(cur)) return cur to floatArrayOf(x, y)
            x += cur.left + cur.translationX
            y += cur.top + cur.translationY
            val p = cur.parent as? View ?: return null
            x -= p.scrollX; y -= p.scrollY
            cur = p
        }
    }

    fun viewOf(d: Drawable): View? {
        var cb: Any? = d.callback
        while (cb is Drawable) cb = cb.callback
        return cb as? View
    }

    /** Hintergrund (Farbe/Verlauf/Bild) in der Fläche w×h der Wurzel zeichnen. */
    private fun drawSpec(c: Canvas, spec: Spec, w: Float, h: Float, bmp: Bitmap?, paint: Paint) {
        c.drawColor(spec.base)
        spec.color?.let { c.drawColor(it) }
        spec.grad?.let { g ->
            val a = Math.toRadians(g.angle.toDouble())
            val dx = sin(a).toFloat(); val dy = -cos(a).toFloat()
            val len = (Math.abs(w * dx) + Math.abs(h * dy)) / 2f
            paint.shader = LinearGradient(w / 2 - dx * len, h / 2 - dy * len, w / 2 + dx * len, h / 2 + dy * len, g.colors, g.pos, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, paint)
            paint.shader = null
        }
        if (bmp != null) {
            val s = if (spec.contain) minOf(w / bmp.width, h / bmp.height) else max(w / bmp.width, h / bmp.height)
            val bw = bmp.width * s; val bh = bmp.height * s
            paint.alpha = (spec.opacity * 255).toInt()
            c.drawBitmap(bmp, null, RectF((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2), paint)
            paint.alpha = 255
        }
    }

    /** Seitenhintergrund für die Wurzel (und für Flächen darin, z. B. Fußzeile): „fixed“ wie im Browser. */
    fun page(root: View?, spec: Spec): Drawable {
        if (root != null) roots[root] = true
        return object : Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            override fun draw(c: Canvas) {
                val v = viewOf(this)
                val o = v?.let { offset(it) }
                val bmp = if (spec.url != null && spec.url == loadedUrl) bitmap else null
                c.save()
                c.clipRect(bounds)
                if (o != null) {
                    c.translate(-o.second[0], -o.second[1])
                    drawSpec(c, spec, o.first.width.toFloat(), o.first.height.toFloat(), bmp, paint)
                } else drawSpec(c, spec, bounds.width().toFloat(), bounds.height().toFloat(), bmp, paint)
                c.restore()
            }
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(cf: ColorFilter?) {}
            @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.OPAQUE
        }
    }

    /** true, wenn eine Karte mit dieser Füllung Glas braucht (durchscheinend + backdrop-filter + Bild). */
    fun glass(fill: Int): Boolean = (fill ushr 24) < 255 && blurred != null

    /** Weichgezeichneten Hintergrund unter eine Fläche (shape) der View zeichnen. */
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var glassShaderSrc: Bitmap? = null
    private var glassShader: android.graphics.BitmapShader? = null
    private val glassMatrix = android.graphics.Matrix()

    @Suppress("UNUSED_PARAMETER")
    fun drawGlass(c: Canvas, v: View, shape: Path, b: android.graphics.Rect, paint: Paint) {
        val bl = blurred ?: return
        val o = offset(v) ?: return
        glassViews[v] = true
        val w = o.first.width.toFloat(); val h = o.first.height.toFloat()
        val s = max(w / bl.width, h / bl.height)
        val bw = bl.width * s; val bh = bl.height * s
        // Bild als Shader der Form statt clipPath + Vollbild-Bitmap: kein Stencil-Clip, nur die Kartenfläche wird gefüllt
        // (beim Wischen wird jede Glasfläche je Bild neu gezeichnet)
        if (glassShaderSrc !== bl || glassShader == null) {
            glassShader = android.graphics.BitmapShader(bl, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP); glassShaderSrc = bl
        }
        glassMatrix.setScale(s, s)
        glassMatrix.postTranslate(b.left - o.second[0] + (w - bw) / 2, b.top - o.second[1] + (h - bh) / 2)
        glassShader!!.setLocalMatrix(glassMatrix)
        glassPaint.shader = glassShader
        c.drawPath(shape, glassPaint)
    }
}
