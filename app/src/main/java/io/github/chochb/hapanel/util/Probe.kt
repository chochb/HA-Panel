package io.github.chochb.hapanel

import android.graphics.Rect
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.WeakHashMap

/**
 * ab 3.4.1b7: Zusammenspiel-Diagnose (adb shell am start ... --ei probe 10). Benannte Teile (Schoner, Musik, Badges, Timer)
 * melden ihre Bildschirmfläche; dazu Bilder und Layout-Durchläufe im Fenster sowie sichtbare Texte, die wie rohe
 * Entitäts-IDs aussehen. Ausgabe als JSON (Tag HaPanelProbe, in Teilen „part i/n“), ausgewertet von hpdev interplay.
 */
object Probe {
    private val roles = WeakHashMap<View, String>()
    private val rects = LinkedHashMap<String, () -> Rect?>()
    private val RAW_ID = Regex("^(sensor|binary_sensor|light|switch|cover|climate|media_player|lock|fan|input_[a-z]+|weather|person|camera|vacuum|button|number|select|event|update|alarm_control_panel|scene|script|automation)\\.[a-z0-9_]+$")

    fun mark(v: View, role: String): View { roles[v] = role; return v }
    fun rect(role: String, f: () -> Rect?) { rects[role] = f }

    private fun texts(v: View, out: StringBuilder) {
        if (out.length > 80) return
        if (v.visibility != View.VISIBLE) return
        if (v is TextView && !v.text.isNullOrBlank()) { if (out.isNotEmpty()) out.append(" | "); out.append(v.text.toString().replace('\n', ' ')) }
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
    }

    private fun box(r: Rect) = JSONArray().put(r.left).put(r.top).put(r.width()).put(r.height())

    /** Momentaufnahme aller benannten, angehängten Teile. */
    fun snapshot(root: View): JSONObject {
        val parts = JSONArray()
        for ((v, role) in roles.entries.toList()) {
            if (!v.isAttachedToWindow) continue
            val loc = IntArray(2); v.getLocationOnScreen(loc)
            val vis = Rect(); val seen = v.isShown && v.getGlobalVisibleRect(vis)
            val o = JSONObject().put("role", role).put("shown", v.isShown).put("alpha", v.alpha.toDouble())
                .put("box", JSONArray().put(loc[0]).put(loc[1]).put(v.width).put(v.height))
            if (seen) o.put("vis", box(vis))
            val sb = StringBuilder(); texts(v, sb); if (sb.isNotEmpty()) o.put("text", sb.take(120).toString())
            if (v is ImageView) o.put("img", v.drawable != null)
            parts.put(o)
        }
        for ((role, f) in rects) {
            val r = runCatching { f() }.getOrNull() ?: continue
            parts.put(JSONObject().put("role", role).put("shown", true).put("box", box(r)).put("vis", box(r)))
        }
        val raw = JSONArray()
        fun scan(v: View) {
            if (v.visibility != View.VISIBLE || raw.length() >= 20) return
            if (v is TextView) v.text?.toString()?.trim()?.let { if (RAW_ID.matches(it)) raw.put(it) }
            if (v is ViewGroup) for (i in 0 until v.childCount) scan(v.getChildAt(i))
        }
        scan(root)
        return JSONObject().put("parts", parts).put("raw_ids", raw).put("w", root.width).put("h", root.height)
    }

    /** Teile in Log-Zeilen (logcat kürzt lange Zeilen). */
    fun log(o: JSONObject) {
        val s = o.toString(); val n = (s.length + 3499) / 3500
        for (i in 0 until n) Log.i("HaPanelProbe", "part ${i + 1}/$n " + s.substring(i * 3500, minOf(s.length, (i + 1) * 3500)))
    }
}
