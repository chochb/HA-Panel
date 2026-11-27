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
