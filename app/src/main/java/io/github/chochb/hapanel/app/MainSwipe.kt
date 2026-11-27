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

// Wischen zwischen Ansichten (Ziel, Ziehen, Loslassen), aus MainActivity ausgelagert (HP-061).

/** Nächste Hauptansicht in Richtung dir (1 = rechts daneben, -1 = links), sonst null. */
internal fun MainActivity.swipeTarget(dir: Int): Int? {
    val views = config?.optJSONArray("views") ?: return null
    // Einstellungsseite (ab 1.72) steht immer links der ersten sichtbaren Hauptansicht
    if (viewIndex == SETTINGS_INDEX) return if (dir > 0) firstMain() else null
    val main = (0 until views.length()).filter { views.optJSONObject(it)?.optBoolean("subview") != true && viewVisible(views.optJSONObject(it)) }
    val pos = main.indexOf(viewIndex)
    if (pos < 0) return null
    return main.getOrNull(pos + dir) ?: if (pos == 0 && dir < 0) SETTINGS_INDEX else null
}

internal fun MainActivity.swipe(dir: Int) {
    val next = swipeTarget(dir) ?: return
    lastSwipeDir = dir
    viewIndex = next
    navPending = true
    render()
}

internal fun MainActivity.dragMove(frame: FrameLayout, page: View, dx: Float) {
    val w = frame.width.toFloat().takeIf { it > 0 } ?: return
    val dir = if (dx < 0) 1 else -1
    if (dragDir != dir) {
        dragNb?.let { it.animate().cancel(); it.setLayerType(View.LAYER_TYPE_NONE, null); frame.removeView(it) }
        dragNb = null; dragDir = dir
        val nb = swipeTarget(dir)?.let { pages[it]?.page }
        if (nb != null) {
            (nb.parent as? android.view.ViewGroup)?.removeView(nb)
            nb.setPadding(0, page.paddingTop, 0, 0); nb.alpha = 1f
            frame.addView(nb, frame.indexOfChild(page) + 1)
            nb.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            dragNb = nb
        }
    }
    page.animate().cancel()
    // Seiten als Hardware-Ebene verschieben: ganzer Bildschirm neu zeichnen kostet auf dem X2 ~45 ms GPU,
    // eine Ebene verschieben nicht. Glas bleibt dabei an der Karte (Ausschnitt erst nach dem Wischen korrigiert).
    if (page.layerType != View.LAYER_TYPE_HARDWARE) page.setLayerType(View.LAYER_TYPE_HARDWARE, null)
    // ohne Nachbarn (Rand oder noch nicht vorgebaut) nur angedeutet
    val x = if (dragNb == null) dx * 0.25f else dx.coerceIn(-w, w)
    page.translationX = x
    dragNb?.translationX = x + dir * w
}

internal fun MainActivity.dragLayersOff(vararg vs: View?) {
    for (v in vs) v?.setLayerType(View.LAYER_TYPE_NONE, null)
    Backdrop.invalidateGlass()
}

internal fun MainActivity.dragEnd(frame: FrameLayout, page: View, dx: Float, vx: Float) {
    val w = frame.width.toFloat().takeIf { it > 0 } ?: return
    val dir = if (dx < 0) 1 else -1
    val nb = dragNb
    val target = swipeTarget(dir)
    val fling = ViewConfiguration.get(this).scaledMinimumFlingVelocity * 8f
    val go = nb != null && target != null && dragDir == dir && dx != 0f &&
        (abs(dx) > w * 0.18f || (abs(vx) > fling && (vx < 0) == (dx < 0)))
    dragNb = null; dragDir = 0
    if (go && nb != null && target != null) {
        val dur = (240f * (w - abs(dx)) / w).toLong().coerceIn(90L, 240L)
        page.animate().translationX(-dir * w).setDuration(dur).setUpdateListener(null).start()
        nb.animate().translationX(0f).setDuration(dur).setUpdateListener(null).withEndAction {
            dragLayersOff(page, nb)
            lastSwipeDir = 0; viewIndex = target; navPending = true; render()
        }.start()
    } else {
        page.animate().translationX(0f).setDuration(180).setUpdateListener(null).withEndAction { dragLayersOff(page) }.start()
        nb?.animate()?.translationX(dir * w)?.setDuration(180)?.setUpdateListener(null)?.withEndAction { dragLayersOff(nb); frame.removeView(nb) }?.start()
    }
}
