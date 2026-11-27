package io.github.chochb.hapanel

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import org.json.JSONObject
import kotlin.math.max

/**
 * Fremdsymbole (ios:, phu:, fa… aus HACS-Symbolsaetzen). Die Pfade loest die Integration hapanel
 * im Browser auf (hapanel-icons.js) und liefert sie per hapanel/icons/get; IconView zeichnet sie.
 */
object CustomIcons {
    /** Ein Symbol: SVG-Pfad in viewBox-Koordinaten, skaliert je Groesse zwischengespeichert. */
    class Shape(private val vb: RectF, val d: String) {
        private var src: Path? = null
        private var scaled: Path? = null
        private var scaledFor = -1f
        private var w = 0f
        private var h = 0f
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        fun sameAs(o: Shape) = o.d == d && o.vb == vb

        /** Mittig um (cx, cy) in Glyphengroesse size zeichnen (wie ein MDI-Zeichen gleicher Textgroesse). */
        fun draw(c: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
            if (scaled == null || scaledFor != size) {
                val p = src ?: try { SvgPath.parse(d).also { src = it } } catch (e: Exception) {
                    AppLog.add("Symbolpfad nicht lesbar: ${e.message}"); return
                }
                // per Matrix skalieren (Canvas-Skalierung wird bei kleinen viewBoxen unscharf)
                val s = size * OPTICAL / max(vb.width(), vb.height())
                w = vb.width() * s; h = vb.height() * s
                scaled = Path(p).apply { transform(Matrix().apply { setTranslate(-vb.left, -vb.top); postScale(s, s) }) }
                scaledFor = size
            }
            fill.color = color
            c.save()
            c.translate(cx - w / 2f, cy - h / 2f)
            c.drawPath(scaled!!, fill)
            c.restore()
        }
    }

    private val icons = HashMap<String, Shape>()

    /** Optische Groesse wie MDI (Symbol fuellt ~20 von 24 Einheiten des Glyphenrahmens). */
    private const val OPTICAL = 0.83f

    fun has(name: String?) = name != null && icons.containsKey(name.trim())

    fun shape(name: String?): Shape? = name?.let { icons[it.trim()] }

    /** JSON {name: {viewBox, path}} uebernehmen; true, wenn sich etwas geaendert hat. */
    fun set(json: JSONObject?): Boolean {
        if (json == null) return false
        var changed = false
        for (k in json.keys()) {
            val o = json.optJSONObject(k) ?: continue
            val d = o.optString("path").ifEmpty { continue }
            val v = o.optString("viewBox", "0 0 24 24").trim().split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
            val vb = if (v.size == 4) RectF(v[0], v[1], v[0] + v[2], v[1] + v[3]) else RectF(0f, 0f, 24f, 24f)
            val n = Shape(vb, d)
            val old = icons[k]
            if (old == null || !old.sameAs(n)) { icons[k] = n; changed = true }
        }
        return changed
    }

    fun load(c: HaClient, done: (Boolean, String) -> Unit) {
        c.request(JSONObject().put("type", "hapanel/icons/get")) { ok, msg ->
            if (!ok) return@request
            val js = msg.optJSONObject("result")?.optJSONObject("icons") ?: return@request
            val changed = set(js)
            AppLog.add("Fremdsymbole: ${icons.size} geladen${if (changed) " (neu)" else ""}")
            done(changed, js.toString())
        }
    }
}
