package io.github.chochb.hapanel

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import org.json.JSONObject

/**
 * ab 3.3.4b4: card_mod an den Einträgen der m3-nav-card (`.item`, `.item:first-child`, `.item:last-child`,
 * `.item:nth-child(n)`) mit `background-image: linear-gradient(…)` samt `background-size`, `-position`, `-repeat` –
 * z. B. ein Trennstrich vor dem letzten Eintrag. Das Bild liegt wie im Browser über der Eintragsfläche, unter dem Inhalt.
 */
object M3NavItemStyle {
    /** Eine Bildebene: Farben des Verlaufs (CSS-Text), Richtung (true = waagrecht), Größe/Lage als CSS-Text. */
    data class Layer(val colors: List<String>, val horizontal: Boolean, val size: String?, val position: String?, val repeat: String?)

    private val RULE = Regex("""\.item(:first-child|:last-child|:nth-child\(\s*(\d+)\s*\))?\s*\{([^{}]*)\}""")

    /** Deklarationen je Eintrag (0-basiert) aus dem Stiltext; spätere/speziellere Regeln überschreiben frühere. */
    fun declsFor(css: String, index: Int, count: Int): Map<String, String> {
        val base = HashMap<String, String>(); val special = HashMap<String, String>()
        for (m in RULE.findAll(css.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), ""))) {
            val pseudo = m.groupValues[1]
            val hit = when {
                pseudo.isEmpty() -> true
                pseudo == ":first-child" -> index == 0
                pseudo == ":last-child" -> index == count - 1
                else -> m.groupValues[2].toIntOrNull() == index + 1
            }
            if (!hit) continue
            val into = if (pseudo.isEmpty()) base else special
            for (d in m.groupValues[3].split(';')) {
                val i = d.indexOf(':'); if (i <= 0) continue
                into[d.substring(0, i).trim().lowercase()] = d.substring(i + 1).replace("!important", "").trim()
            }
        }
        return base + special
    }

    /** `linear-gradient(...)` → Ebene; andere Bilder (url, radial …) liest die App nicht. */
    fun layer(decls: Map<String, String>): Layer? {
        val img = decls["background-image"] ?: decls["background"]?.takeIf { it.contains("linear-gradient(") } ?: return null
        val start = img.indexOf("linear-gradient(").takeIf { it >= 0 } ?: return null
        var lvl = 0; var end = -1
        for (i in start + 15 until img.length) { when (img[i]) { '(' -> lvl++; ')' -> { lvl--; if (lvl == 0) { end = i; break } } } }
        if (end < 0) return null
        val parts = Theme.splitTop(img.substring(start + 16, end), ',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val dir = parts[0].lowercase()
        val isDir = dir.startsWith("to ") || dir.endsWith("deg") || dir.endsWith("turn")
        val horizontal = isDir && (dir == "to right" || dir == "to left" || dir == "90deg" || dir == "270deg")
        // Farbhalt ohne Positionsangabe („rgba(…) 50%“ → Farbe)
        val colors = (if (isDir) parts.drop(1) else parts).map { stop -> Theme.splitTop(stop, ' ').firstOrNull { it.isNotBlank() }?.trim() ?: stop }
        if (colors.isEmpty()) return null
        val ordered = if (dir == "to left" || dir == "to top" || dir == "270deg" || dir == "0deg") colors.reversed() else colors
        return Layer(ordered, horizontal, decls["background-size"], decls["background-position"], decls["background-repeat"])
    }

    /** Länge in px des Eintrags: Zahl/px (CSS-px = dp), Prozent von [ref]; `auto`/fehlt → [ref]. */
    fun length(v: String?, ref: Float, density: Float): Float {
        val t = v?.trim()?.lowercase() ?: return ref
        if (t.isEmpty() || t == "auto" || t == "cover" || t == "contain") return ref
        if (t.endsWith("%")) return t.dropLast(1).toFloatOrNull()?.let { it / 100f * ref } ?: ref
        return t.removeSuffix("px").toFloatOrNull()?.let { it * density } ?: ref
    }

    /** Lage (links/oben) einer Kachel der Größe [w]×[h] in [W]×[H] nach `background-position`. */
    fun offset(pos: String?, W: Float, H: Float, w: Float, h: Float, density: Float): Pair<Float, Float> {
        val p = pos?.trim()?.lowercase()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() } ?: emptyList()
        var x: String? = null; var y: String? = null
        for (t in p) when (t) {
            "left", "right" -> x = t
            "top", "bottom" -> y = t
            "center" -> if (x == null) x = t else if (y == null) y = t
            else -> if (x == null) x = t else if (y == null) y = t
        }
        fun axis(t: String?, free: Float): Float = when (t) {
            null, "left", "top" -> 0f
            "center" -> free / 2f
            "right", "bottom" -> free
            else -> if (t.endsWith("%")) (t.dropLast(1).toFloatOrNull() ?: 0f) / 100f * free else (t.removeSuffix("px").toFloatOrNull() ?: 0f) * density
        }
        // ein Wert: die andere Achse mittig; ohne Angabe oben links (0% 0%)
        return axis(x, W - w) to axis(y ?: if (p.isEmpty()) null else "center", H - h)
    }

    /** Bildebene als Zeichnung; [color] löst CSS-Farben auf (var(--x, Ersatz) über das Theme). */
    class ImageDrawable(private val layer: Layer, private val density: Float, color: (String) -> Int?) : Drawable() {
        private val cols = layer.colors.mapNotNull { color(it) }.ifEmpty { listOf(0) }.toIntArray()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun draw(canvas: Canvas) {
            val b = bounds; val W = b.width().toFloat(); val H = b.height().toFloat()
            if (W <= 0f || H <= 0f) return
            val sz = layer.size?.trim()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() } ?: emptyList()
            val w = length(sz.getOrNull(0), W, density).coerceAtLeast(1f)
            // ein Wert = Breite, Höhe auto (bei Verläufen die ganze Höhe)
            val h = (if (sz.size >= 2) length(sz[1], H, density) else H).coerceAtLeast(1f)
            val (ox, oy) = offset(layer.position, W, H, w, h, density)
            val rep = layer.repeat?.trim()?.lowercase() ?: "repeat"
            val repX = rep == "repeat" || rep == "repeat-x" || rep == "repeat no-repeat" || rep == "round" || rep == "space"
            val repY = rep == "repeat" || rep == "repeat-y" || rep == "no-repeat repeat" || rep == "round" || rep == "space"
            fun starts(o: Float, step: Float, len: Float, rep: Boolean): List<Float> {
                if (!rep) return listOf(o)
                var s = o; var guard = 0
                while (s > 0f && guard++ < 400) s -= step
                val out = ArrayList<Float>(); while (s < len && out.size < 400) { out += s; s += step }
                return out
            }
            canvas.save(); canvas.clipRect(b)
            for (x in starts(ox, w, W, repX)) for (y in starts(oy, h, H, repY)) {
                val l = b.left + x; val t = b.top + y
                paint.shader = if (cols.size > 1) {
                    if (layer.horizontal) LinearGradient(l, 0f, l + w, 0f, cols, null, Shader.TileMode.CLAMP)
                    else LinearGradient(0f, t, 0f, t + h, cols, null, Shader.TileMode.CLAMP)
                } else null
                if (cols.size == 1) paint.color = cols[0]
                canvas.drawRect(l, t, l + w, t + h, paint)
            }
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /** Stil der Karte auf den Eintrag [index] von [count] anwenden (nur ohne Jinja im card_mod). */
    fun apply(card: JSONObject, v: View, index: Int, count: Int) {
        val st = CardMod.static(card) ?: return
        val l = layer(declsFor(st.css, index, count)) ?: return
        val img = ImageDrawable(l, v.resources.displayMetrics.density) { st.color(it) }
        v.background = LayerDrawable(arrayOf(v.background ?: ColorDrawable(0), img))
    }
}
