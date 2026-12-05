package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import android.util.Xml
import org.xmlpull.v1.XmlPullParser

/**
 * Kleiner SVG-Zeichner für statische Symbole (z. B. Meteocons der clock-weather-card): svg/g/path/circle/ellipse/rect/
 * line/polyline/polygon, transform, fill/stroke (inkl. currentColor, Deckkraft, linecap/-join, dasharray, fill-rule),
 * linearGradient/radialGradient (userSpaceOnUse und objectBoundingBox, gradientTransform), clipPath, mask
 * (mask-type alpha und luminance), Gruppen-Deckkraft. Ohne Filter (feDropShadow u. ä. werden ausgelassen), ohne Text,
 * ohne Animation (SMIL/CSS). Ergebnis als Bitmap mit Zwischenspeicher.
 */
object SvgLite {
    class Node(val tag: String, val a: Map<String, String>, val kids: List<Node>)
    class Doc(val root: Node, val ids: Map<String, Node>, val vb: RectF)

    private val docs = HashMap<String, Doc?>()
    private val bitmaps = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** ab 2.06 (HP-049): bei Speichermangel leeren. */
    fun trim() = bitmaps.evictAll()

    fun asset(ctx: Context, path: String): Doc? = synchronized(docs) {
        docs.getOrPut(path) {
            try { ctx.assets.open(path).use { parse(it.bufferedReader().readText()) } } catch (e: Exception) { null }
        }
    }

    /** Symbol als Bitmap (quadratisch [sizePx], viewBox eingepasst), [current] = currentColor. */
    fun bitmap(ctx: Context, path: String, sizePx: Int, current: Int): Bitmap? {
        if (sizePx <= 0) return null
        val key = "$path|$sizePx|$current"
        bitmaps.get(key)?.let { return it }
        val d = asset(ctx, path) ?: return null
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val s = minOf(sizePx / d.vb.width(), sizePx / d.vb.height())
        c.translate((sizePx - d.vb.width() * s) / 2f, (sizePx - d.vb.height() * s) / 2f)
        c.scale(s, s); c.translate(-d.vb.left, -d.vb.top)
        try { R(d, current).group(c, d.root, Style()) } catch (e: Exception) { android.util.Log.w(HaClient.TAG, "SVG $path: ${e.message}") }
        bitmaps.put(key, bmp)
        return bmp
    }

    /** Symbol aus SVG-Quelltext (z. B. Grafit-Glyphen aus der Integration), sonst wie [bitmap]. */
    fun bitmapSrc(src: String, sizePx: Int, current: Int): Bitmap? {
        if (sizePx <= 0) return null
        val key = "src:${src.hashCode()}|${src.length}|$sizePx|$current"
        bitmaps.get(key)?.let { return it }
        val d = synchronized(docs) { docs.getOrPut("src:${src.hashCode()}|${src.length}") { try { parse(src) } catch (e: Exception) { null } } } ?: return null
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val s = minOf(sizePx / d.vb.width(), sizePx / d.vb.height())
        c.translate((sizePx - d.vb.width() * s) / 2f, (sizePx - d.vb.height() * s) / 2f)
        c.scale(s, s); c.translate(-d.vb.left, -d.vb.top)
        // the root's own presentation attributes (fill, stroke …) apply to its children
        try { R(d, current).node(c, d.root, Style()) } catch (e: Exception) { android.util.Log.w(HaClient.TAG, "SVG: ${e.message}") }
        bitmaps.put(key, bmp)
        return bmp
    }

    fun parse(src: String): Doc {
        val xp = Xml.newPullParser()
        xp.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        xp.setInput(src.reader())
        val stack = ArrayList<Pair<String, MutableMap<String, String>>>()
        val kids = ArrayList<MutableList<Node>>()
        var root: Node? = null
        val ids = HashMap<String, Node>()
        while (true) {
            when (xp.next()) {
                XmlPullParser.START_TAG -> {
                    val m = LinkedHashMap<String, String>()
                    for (i in 0 until xp.attributeCount) m[xp.getAttributeName(i)] = xp.getAttributeValue(i)
                    m.remove("style")?.split(';')?.forEach { d ->
                        val k = d.substringBefore(':').trim(); val v = d.substringAfter(':', "").trim()
                        if (k.isNotEmpty() && v.isNotEmpty()) m[k] = v
                    }
                    stack.add(xp.name to m); kids.add(ArrayList())
                }
                XmlPullParser.END_TAG -> {
                    val (tag, m) = stack.removeAt(stack.size - 1)
                    val n = Node(tag, m, kids.removeAt(kids.size - 1))
                    m["id"]?.let { ids[it] = n }
                    if (kids.isEmpty()) root = n else kids.last() += n
                }
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        val r = root ?: Node("svg", emptyMap(), emptyList())
        val vb = r.a["viewBox"]?.trim()?.split(Regex("[\\s,]+"))?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 4 }
            ?.let { RectF(it[0], it[1], it[0] + it[2], it[1] + it[3]) }
            ?: RectF(0f, 0f, num(r.a["width"], 24f), num(r.a["height"], 24f))
        return Doc(r, ids, vb)
    }

    private fun num(s: String?, def: Float = 0f): Float = s?.trim()?.removeSuffix("px")?.toFloatOrNull() ?: def

    /** Geerbte Darstellungsattribute. */
    private data class Style(
        val fill: String = "#000", val stroke: String = "none", val sw: Float = 1f,
        val fillOp: Float = 1f, val strokeOp: Float = 1f, val cap: String = "butt", val join: String = "miter",
        val miter: Float = 4f, val rule: String = "nonzero", val dash: String = "none", val color: String? = null,
    )

    private fun color(v: String, current: Int): Int? {
        val s = v.trim()
        if (s == "none" || s == "transparent") return null
        if (s == "currentColor") return current
        if (s.startsWith("#") && s.length == 4) return Color.parseColor("#" + s.substring(1).map { "$it$it" }.joinToString(""))
        Regex("rgba?\\(([^)]*)\\)").find(s)?.let { m ->
            val p = m.groupValues[1].split(',', ' ', '/').filter { it.isNotBlank() }.map { it.trim() }
            fun ch(x: String) = if (x.endsWith("%")) (x.dropLast(1).toFloat() * 2.55f).toInt() else x.toFloat().toInt()
            val al = p.getOrNull(3)?.let { if (it.endsWith("%")) it.dropLast(1).toFloat() / 100 else it.toFloat() } ?: 1f
            return Color.argb((al * 255).toInt(), ch(p[0]), ch(p[1]), ch(p[2]))
        }
        return try { Color.parseColor(s) } catch (e: Exception) { CssColors.of(s.lowercase()) }
    }

    fun transform(t: String?): Matrix? {
        if (t.isNullOrBlank()) return null
        val m = Matrix()
        for (f in Regex("(\\w+)\\s*\\(([^)]*)\\)").findAll(t)) {
            val v = f.groupValues[2].split(Regex("[\\s,]+")).filter { it.isNotEmpty() }.map { it.toFloat() }
            val x = Matrix()
            when (f.groupValues[1]) {
                "matrix" -> if (v.size == 6) x.setValues(floatArrayOf(v[0], v[2], v[4], v[1], v[3], v[5], 0f, 0f, 1f))
                "translate" -> x.setTranslate(v[0], v.getOrElse(1) { 0f })
                "scale" -> x.setScale(v[0], v.getOrElse(1) { v[0] })
                "rotate" -> if (v.size >= 3) x.setRotate(v[0], v[1], v[2]) else x.setRotate(v[0])
                "skewX" -> x.setSkew(Math.tan(Math.toRadians(v[0].toDouble())).toFloat(), 0f)
                "skewY" -> x.setSkew(0f, Math.tan(Math.toRadians(v[0].toDouble())).toFloat())
            }
            m.preConcat(x)
        }
        return m
    }

    private fun ref(v: String?): String? = v?.let { Regex("url\\(\\s*#([^)\\s]+)\\s*\\)").find(it)?.groupValues?.get(1) }

    private class R(val d: Doc, val current: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun style(n: Node, s: Style): Style {
            val a = n.a
            fun f(k: String, def: Float) = a[k]?.trim()?.toFloatOrNull() ?: def
            return s.copy(
                fill = a["fill"] ?: s.fill, stroke = a["stroke"] ?: s.stroke, sw = f("stroke-width", s.sw),
                fillOp = f("fill-opacity", s.fillOp), strokeOp = f("stroke-opacity", s.strokeOp),
                cap = a["stroke-linecap"] ?: s.cap, join = a["stroke-linejoin"] ?: s.join, miter = f("stroke-miterlimit", s.miter),
                rule = a["fill-rule"] ?: s.rule, dash = a["stroke-dasharray"] ?: s.dash, color = a["color"] ?: s.color,
            )
        }

        fun cur(s: Style) = s.color?.let { color(it, current) } ?: current

        fun group(c: Canvas, n: Node, s0: Style) {
            for (k in n.kids) node(c, k, s0)
        }

        fun node(c: Canvas, n: Node, s0: Style) {
            when (n.tag) {
                "defs", "clipPath", "mask", "linearGradient", "radialGradient", "filter", "symbol", "title", "desc", "metadata", "style" -> return
            }
            if (n.a["display"] == "none" || n.a["visibility"] == "hidden") return
            val s = style(n, s0)
            val save = c.save()
            transform(n.a["transform"])?.let { c.concat(it) }
            ref(n.a["clip-path"])?.let { id -> clip(id)?.let { c.clipPath(it) } }
            val op = n.a["opacity"]?.toFloatOrNull() ?: 1f
            val mask = ref(n.a["mask"])?.let { d.ids[it] }
            val layered = op < 1f || mask != null
            if (layered) c.saveLayerAlpha(null, (op * 255).toInt().coerceIn(0, 255))
            if (n.tag == "g" || n.tag == "svg" || n.tag == "a") group(c, n, s) else shape(c, n, s)
            if (mask != null) {
                val mp = Paint().apply {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                    if (mask.a["mask-type"] != "alpha") colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                        0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f,
                        0.2125f, 0.7154f, 0.0721f, 0f, 0f)))
                }
                c.saveLayer(null, mp)
                transform(mask.a["transform"])?.let { c.concat(it) }
                group(c, mask, Style())
                c.restore()
            }
            if (layered) c.restore()
            c.restoreToCount(save)
        }

        fun clip(id: String): Path? {
            val cp = d.ids[id] ?: return null
            val out = Path()
            for (k in cp.kids) {
                val p = geom(k) ?: continue
                transform(k.a["transform"])?.let { p.transform(it) }
                out.op(p, Path.Op.UNION)
            }
            transform(cp.a["transform"])?.let { out.transform(it) }
            return out
        }

        fun geom(n: Node): Path? {
            val a = n.a
            fun f(k: String) = num(a[k])
            return when (n.tag) {
                "path" -> SvgPath.parse(a["d"] ?: return null)
                "circle" -> Path().apply { addCircle(f("cx"), f("cy"), f("r"), Path.Direction.CW) }
                "ellipse" -> Path().apply { addOval(RectF(f("cx") - f("rx"), f("cy") - f("ry"), f("cx") + f("rx"), f("cy") + f("ry")), Path.Direction.CW) }
                "rect" -> Path().apply {
                    val x = f("x"); val y = f("y"); val w = f("width"); val h = f("height")
                    var rx = a["rx"]?.let { num(it) }; var ry = a["ry"]?.let { num(it) }
                    if (rx == null) rx = ry ?: 0f; if (ry == null) ry = rx
                    addRoundRect(RectF(x, y, x + w, y + h), minOf(rx, w / 2), minOf(ry, h / 2), Path.Direction.CW)
                }
                "line" -> Path().apply { moveTo(f("x1"), f("y1")); lineTo(f("x2"), f("y2")) }
                "polyline", "polygon" -> Path().apply {
                    val v = (a["points"] ?: "").trim().split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
                    for (i in 0 until v.size / 2) if (i == 0) moveTo(v[0], v[1]) else lineTo(v[2 * i], v[2 * i + 1])
                    if (n.tag == "polygon") close()
                }
                else -> null
            }
        }

        fun shader(id: String, bounds: RectF, alpha: Float): Shader? {
            val g = d.ids[id] ?: return null
            val stops = g.kids.filter { it.tag == "stop" }
            if (stops.isEmpty()) return null
            val cols = IntArray(stops.size) { i ->
                val st = stops[i].a
                val col = color(st["stop-color"] ?: "#000", current) ?: Color.TRANSPARENT
                val op = (st["stop-opacity"]?.toFloatOrNull() ?: 1f) * alpha
                Color.argb((Color.alpha(col) * op).toInt(), Color.red(col), Color.green(col), Color.blue(col))
            }
            val pos = FloatArray(stops.size) { i ->
                val o = stops[i].a["offset"] ?: "0"
                (if (o.endsWith("%")) o.dropLast(1).toFloat() / 100f else o.toFloat()).coerceIn(0f, 1f)
            }
            for (i in 1 until pos.size) if (pos[i] < pos[i - 1]) pos[i] = pos[i - 1]
            val user = g.a["gradientUnits"] == "userSpaceOnUse"
            fun c(k: String, def: String): Float {
                val v = g.a[k] ?: def
                return if (v.endsWith("%")) v.dropLast(1).toFloat() / 100f else v.toFloat()
            }
            val sh: Shader = if (g.tag == "radialGradient") {
                RadialGradient(c("cx", "50%"), c("cy", "50%"), c("r", "50%").coerceAtLeast(0.0001f), cols, pos, Shader.TileMode.CLAMP)
            } else LinearGradient(c("x1", "0%"), c("y1", "0%"), c("x2", "100%"), c("y2", "0%"), cols, pos, Shader.TileMode.CLAMP)
            val m = Matrix()
            if (!user) { m.setScale(bounds.width(), bounds.height()); m.postTranslate(bounds.left, bounds.top) }
            transform(g.a["gradientTransform"])?.let { m.preConcat(it) }
            sh.setLocalMatrix(m)
            return sh
        }

        fun shape(c: Canvas, n: Node, s: Style) {
            val p = geom(n) ?: return
            p.fillType = if (s.rule == "evenodd") Path.FillType.EVEN_ODD else Path.FillType.WINDING
            val b = RectF(); p.computeBounds(b, true)
            if (n.tag != "line" && n.tag != "polyline") paintWith(c, p, s.fill, s.fillOp, b, s, false)
            paintWith(c, p, s.stroke, s.strokeOp, b, s, true)
        }

        fun paintWith(c: Canvas, p: Path, v: String, op: Float, b: RectF, s: Style, stroke: Boolean) {
            if (v == "none") return
            paint.reset(); paint.isAntiAlias = true
            paint.style = if (stroke) Paint.Style.STROKE else Paint.Style.FILL
            if (stroke) {
                if (s.sw <= 0f) return
                paint.strokeWidth = s.sw; paint.strokeMiter = s.miter
                paint.strokeCap = when (s.cap) { "round" -> Paint.Cap.ROUND; "square" -> Paint.Cap.SQUARE; else -> Paint.Cap.BUTT }
                paint.strokeJoin = when (s.join) { "round" -> Paint.Join.ROUND; "bevel" -> Paint.Join.BEVEL; else -> Paint.Join.MITER }
                if (s.dash != "none") {
                    val arr = s.dash.split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }.let { if (it.size % 2 == 1) it + it else it }
                    if (arr.isNotEmpty() && arr.any { it > 0f }) paint.pathEffect = DashPathEffect(arr.toFloatArray(), 0f)
                }
            }
            val id = ref(v)
            if (id != null) {
                paint.shader = shader(id, b, op) ?: return
            } else {
                val col = if (v == "currentColor") cur(s) else color(v, cur(s)) ?: return
                paint.color = Color.argb((Color.alpha(col) * op).toInt(), Color.red(col), Color.green(col), Color.blue(col))
            }
            c.drawPath(p, paint)
        }
    }
}
