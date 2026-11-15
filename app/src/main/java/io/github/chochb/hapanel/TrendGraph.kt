package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Kachelfunktion trend-graph nach HA (hui-trend-graph-card-feature + hui-graph-base):
 * Verlauf der letzten hours_to_show Stunden (Standard 24), Mittelwerte je Abschnitt,
 * Linie 2 dp mit 80 %, Flaeche darunter mit 10 % Deckkraft, untere Ecken 8 dp.
 */
@SuppressLint("ViewConstructor")
class TrendGraph(private val p: Panel, private val id: String, cfg: JSONObject, private val colorOf: () -> Int) : View(p.act) {
    private val hours = cfg.optDouble("hours_to_show", 24.0)
    private val detail = cfg.optBoolean("detail", true)
    private val points = ArrayList<Pair<Long, Double>>()   // Zeit ms, Wert
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val clip = Path()
    private val refresh = Runnable { load() }

    init {
        p.subscription { _ -> load(); -1 }
        p.bind(id) {
            val v = p.state(id)?.state?.toDoubleOrNull()
            if (v != null) { points.add(System.currentTimeMillis() to v); invalidate() }
        }
    }

    private fun load() {
        val c = p.client ?: return
        val start = Date(System.currentTimeMillis() - (hours * 3600_000).toLong())
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        c.request(JSONObject().put("type", "history/history_during_period").put("start_time", iso.format(start))
            .put("entity_ids", org.json.JSONArray().put(id)).put("minimal_response", true)
            .put("no_attributes", true).put("significant_changes_only", false)) { ok, msg ->
            if (!ok) return@request
            val arr = msg.optJSONObject("result")?.optJSONArray(id) ?: return@request
            val list = ArrayList<Pair<Long, Double>>()
            var last = 0.0
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val t = o.optDouble("lu", o.optDouble("lc", last)); last = t
                o.optString("s").toDoubleOrNull()?.let { list.add((t * 1000).toLong() to it) }
            }
            post { points.clear(); points.addAll(list); invalidate() }
        }
        removeCallbacks(refresh); postDelayed(refresh, 5 * 60_000L)
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(refresh) }

    override fun onDraw(c: Canvas) {
        if (points.size < 1 || width == 0) return
        val now = System.currentTimeMillis()
        val minX = now - (hours * 3600_000).toLong()
        val wDp = width / resources.displayMetrics.density
        val buckets = if (detail) maxOf(10.0, wDp / 5.0, hours).toInt() else maxOf(10.0, hours).toInt()
        val span = (now - minX).toDouble() / buckets
        // Wert je Abschnitt: Mittel der Messwerte, sonst letzter bekannter Wert
        val vals = DoubleArray(buckets) { Double.NaN }
        val sum = DoubleArray(buckets); val cnt = IntArray(buckets)
        var carry = points.filter { it.first < minX }.lastOrNull()?.second
        for ((t, v) in points) {
            if (t < minX) continue
            val b = ((t - minX) / span).toInt().coerceIn(0, buckets - 1)
            sum[b] += v; cnt[b]++
        }
        for (b in 0 until buckets) {
            if (cnt[b] > 0) { vals[b] = sum[b] / cnt[b]; carry = vals[b] } else carry?.let { vals[b] = it }
        }
        val defined = vals.filter { !it.isNaN() }
        if (defined.isEmpty()) return
        var lo = defined.min(); var hi = defined.max()
        if (hi - lo < 1e-9) { lo -= 1; hi += 1 }
        val pad = (hi - lo) * 0.1; lo -= pad; hi += pad
        val h = height.toFloat(); val w = width.toFloat()
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        for (b in 0 until buckets) {
            if (vals[b].isNaN()) continue
            xs.add(w * (b + 0.5f) / buckets); ys.add((h - (vals[b] - lo) / (hi - lo) * h).toFloat())
        }
        if (xs.size == 1) { xs.add(0, 0f); ys.add(0, ys[0]) }
        xs[0] = 0f; xs[xs.size - 1] = w
        // Glatte Kurve ueber Mittelpunkte (wie HA getPath)
        val path = Path(); path.moveTo(xs[0], ys[0])
        for (i in 1 until xs.size) {
            val mx = (xs[i - 1] + xs[i]) / 2f; val my = (ys[i - 1] + ys[i]) / 2f
            path.quadTo(xs[i - 1], ys[i - 1], mx, my)
        }
        path.lineTo(xs.last(), ys.last())
        val col = colorOf()
        val r = resources.displayMetrics.density * 8f
        clip.reset(); clip.addRoundRect(RectF(0f, 0f, w, h), floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r), Path.Direction.CW)
        c.save(); c.clipPath(clip)
        val area = Path(path); area.lineTo(w, h); area.lineTo(0f, h); area.close()
        fill.color = HaUi.alpha(col, 0.1f); c.drawPath(area, fill)
        line.color = HaUi.alpha(col, 0.8f); line.strokeWidth = resources.displayMetrics.density * 2f
        c.drawPath(path, line)
        c.restore()
    }
}
