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

// Diagnose-Werkzeuge der Oberfläche (Intents dump, debug, swipe_test, log), aus MainActivity ausgelagert (HP-061).

/** Diagnose: sichtbarer View-Baum ins Log (adb shell am start ... --ez dump true). */
internal fun MainActivity.dump(v: View, depth: Int) {
    if (v.visibility != View.VISIBLE) return
    val loc = IntArray(2); v.getLocationOnScreen(loc)
    val t = (v as? TextView)?.text?.toString()?.replace("\n", " / ")
    val label = if (v is IconView) "icon" else if (t != null) "'$t'" else v.javaClass.simpleName
    if (v !is android.view.ViewGroup || depth < 6)
        Log.i("HaPanelDump", "  ".repeat(depth) + "$label [${loc[0]},${loc[1]} ${v.width}x${v.height}]")
    if (v is android.view.ViewGroup) for (i in 0 until v.childCount) dump(v.getChildAt(i), depth + 1)
}

internal fun MainActivity.setDebug(on: Boolean) {
    prefs.edit().putBoolean("debug", on).apply()
    Debug.set(on)
    if (on) handler.postDelayed({ runDebugCheck() }, 500)
}

internal fun MainActivity.runDebugCheck() {
    if (!Debug.enabled || debugCheckPending) return
    debugCheckPending = true
    Prefetch.whenIdle {
        debugCheckPending = false
        val views = config?.optJSONArray("views") ?: return@whenIdle
        fun name(i: Int) = views.optJSONObject(i)?.optString("path")?.ifEmpty { null } ?: i.toString()
        val nb = neighbours()
        val keys = ArrayList<String>()
        for (i in listOf(viewIndex) + nb) {
            val p = pages[i]?.panel ?: (if (i == viewIndex) panel else null) ?: continue
            val ids = LinkedHashSet<String>(); Visibility.collectEntities(views.optJSONObject(i), ids)
            for (id in ids) keys += Prefetch.keys(p, id)
        }
        val (ex, exUsers) = client?.extraStats ?: (0 to 0)
        Log.i("HaPanelLog", "Abos: Rückrufe ${panels().sumOf { it.binderCount }} in ${panels().size} Panels, Zusatz-Entitäten $ex ($exUsers Nutzer)")
        Debug.check(nb.map { name(it) }, pages.keys.map { name(it) }.toSet(), keys.distinct())
    }
}

/** Diagnose: Ziehen über 300 ms bis 45 % (next/prev) bzw. 10 % (back, springt zurück), dann loslassen. */
internal fun MainActivity.swipeTest(kind: String) {
    val frame = window.decorView.findViewById<android.view.ViewGroup>(android.R.id.content)?.getChildAt(0) as? SwipeFrame ?: return
    val page = frame.getChildAt(0) ?: return
    val sign = if (kind == "prev") 1f else -1f
    val to = sign * frame.width * (if (kind == "back") 0.10f else 0.45f)
    android.animation.ValueAnimator.ofFloat(0f, to).apply {
        duration = 300
        addUpdateListener { dragMove(frame, page, it.animatedValue as Float) }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: android.animation.Animator) { dragEnd(frame, page, to, 0f) }
        })
        start()
    }
}

internal fun MainActivity.showLog() {
    val tv = TextView(this).apply {
        text = AppLog.tail(200).ifEmpty { "(leer)" }; textSize = 11f; setTextColor(C.TEXT)
        typeface = android.graphics.Typeface.MONOSPACE; setPadding(dpi(12), dpi(12), dpi(12), dpi(12))
    }
    val d = HaDialog(this, I18n.s(R.string.log_title), heightFraction = 0.85f)
    d.content.addView(tv)
    d.footerAction(I18n.s(R.string.close), true) { d.dismiss() }
    d.show()
    (d.content.parent as? ScrollView)?.post { (d.content.parent as ScrollView).fullScroll(View.FOCUS_DOWN) }
}

/**
 * Diagnose Neuzeichnen (adb shell am start ... --ei redraw_probe 5): zählt `seconds` lang je Bild die tiefsten
 * Views, die neu gezeichnet werden müssen (isDirty) oder ein Layout angefordert haben, und schreibt die häufigsten
 * ins Log (Tag HaPanelRedraw). Findet Dauer-Neuzeichnen im Leerlauf.
 */
internal fun MainActivity.redrawProbe(seconds: Int) {
    val root = window.decorView
    val dirty = HashMap<String, Int>(); val layout = HashMap<String, Int>()
    var frames = 0
    fun name(v: View): String {
        val sb = StringBuilder(); var cur: View? = v; var n = 0
        while (cur != null && n < 5) {
            val id = if (cur.id != View.NO_ID) try { "#" + cur.resources.getResourceEntryName(cur.id) } catch (e: Exception) { "" } else ""
            val t = (cur as? TextView)?.text?.toString()?.take(16)?.let { "'$it'" } ?: ""
            sb.append(if (n == 0) "" else " < ").append(cur.javaClass.name.substringAfterLast('.')).append(id).append(t)
            cur = cur.parent as? View; n++
        }
        return sb.toString()
    }
    fun walk(v: View) {
        if (v.visibility != View.VISIBLE) return
        var childDirty = false; var childLayout = false
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) {
            val c = v.getChildAt(i)
            if (c.visibility != View.VISIBLE) continue
            walk(c)
            if (c.isDirty) childDirty = true
            if (c.isLayoutRequested) childLayout = true
        }
        if (v.isDirty && !childDirty) {
            var k = name(v)
            if (v is android.view.ViewGroup && v.childCount > 0) k += " {" + (0 until minOf(4, v.childCount)).joinToString(",") { i ->
                val c = v.getChildAt(i); c.javaClass.name.substringAfterLast('.') + (if (c.visibility != View.VISIBLE) "/v${c.visibility}" else "") + (if (c.isDirty) "*" else "") } + "}"
            dirty[k] = (dirty[k] ?: 0) + 1
        }
        if (v.isLayoutRequested && !childLayout) { val k = name(v); layout[k] = (layout[k] ?: 0) + 1 }
        if (v.animation != null) { val k = "anim " + name(v); dirty[k] = (dirty[k] ?: 0) + 1 }
    }
    val l = android.view.ViewTreeObserver.OnPreDrawListener { frames++; walk(root); true }
    root.viewTreeObserver.addOnPreDrawListener(l)
    root.invalidate()
    handler.postDelayed({
        root.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(l)
        Log.i("HaPanelRedraw", "frames=$frames in ${seconds}s")
        for ((k, n) in dirty.entries.sortedByDescending { it.value }.take(20)) Log.i("HaPanelRedraw", "dirty $n $k")
        for ((k, n) in layout.entries.sortedByDescending { it.value }.take(20)) Log.i("HaPanelRedraw", "layout $n $k")
    }, seconds * 1000L)
}

/**
 * ab 3.4.1b7: Zusammenspiel-Diagnose (adb shell am start ... --ei probe 10): zählt `seconds` lang Bilder und
 * Layout-Durchläufe des Fensters und meldet am Ende die Flächen benannter Teile (Probe), Schoner-Zustand und rohe
 * Entitäts-IDs im Bild als JSON (Tag HaPanelProbe). seconds = 0: nur Momentaufnahme.
 */
internal fun MainActivity.probe(seconds: Int) {
    val root = window.decorView
    var frames = 0; var layouts = 0
    val pre = android.view.ViewTreeObserver.OnPreDrawListener { frames++; true }
    val gl = android.view.ViewTreeObserver.OnGlobalLayoutListener { layouts++ }
    if (seconds > 0) { root.viewTreeObserver.addOnPreDrawListener(pre); root.viewTreeObserver.addOnGlobalLayoutListener(gl) }
    handler.postDelayed({
        root.viewTreeObserver.takeIf { it.isAlive }?.let { it.removeOnPreDrawListener(pre); it.removeOnGlobalLayoutListener(gl) }
        val o = Probe.snapshot(root).put("secs", seconds).put("frames", frames).put("layouts", layouts)
            .put("saver_covering", Saver.covering).put("t", System.currentTimeMillis())
        Probe.log(o)
    }, seconds * 1000L)
}

/** ab 3.4.13b3: Hauptthread-Mitschnitt per adb (--ei main_probe N), Ausgabe Tag HaPanelMain. Siehe [MainProbe]. */
internal fun MainActivity.mainProbe(seconds: Int) {
    if (!MainProbe.run(seconds, 25) { lines -> lines.forEach { Log.i(MainProbe.TAG, it) }; Log.i(MainProbe.TAG, "done") })
        Log.i(MainProbe.TAG, "läuft schon")
}
