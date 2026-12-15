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
    return main.getOrNull(pos + dir) ?: if (pos == 0 && dir < 0 && SettingsLock.open(connected)) SETTINGS_INDEX else null
}

/** Current view is a sub page: swiping right (dir -1) goes back like its back arrow. */
internal fun MainActivity.backSwipe(dir: Int): JSONObject? {
    if (dir >= 0 || viewIndex == SETTINGS_INDEX) return null
    val v = config?.optJSONArray("views")?.optJSONObject(viewIndex) ?: return null
    return v.takeIf { it.optBoolean("subview") }
}

internal fun MainActivity.swipe(dir: Int) {
    backSwipe(dir)?.let { goBack(it); return }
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
        // bisherigen Nachbarn zurück an seinen Platz (bleibt vorgelegt)
        dragNb?.let { it.animate().cancel(); it.setLayerType(View.LAYER_TYPE_NONE, null); it.translationX = dragDir * w }
        dragNb = null; dragDir = dir
        dragNb = neighbourView(frame, page, dir)?.also { if (it.layerType != View.LAYER_TYPE_HARDWARE) it.setLayerType(View.LAYER_TYPE_HARDWARE, null) }
        SwipeNotch.target(frame, this, swipeTarget(dir))
    }
    page.animate().cancel()
    // Seiten als Hardware-Ebene verschieben: ganzer Bildschirm neu zeichnen kostet auf dem X2 ~45 ms GPU,
    // eine Ebene verschieben nicht. Glas bleibt dabei an der Karte (Ausschnitt erst nach dem Wischen korrigiert).
    if (page.layerType != View.LAYER_TYPE_HARDWARE) page.setLayerType(View.LAYER_TYPE_HARDWARE, null)
    // ohne Nachbarn (Rand oder noch nicht vorgebaut) nur angedeutet
    val x = when {
        dragNb == null && backSwipe(dir) != null -> dx.coerceIn(0f, w)   // sub page follows the finger to the right (back)
        dragNb == null -> dx * 0.25f
        else -> dx.coerceIn(-w, w)
    }
    page.translationX = x
    dragNb?.translationX = x + dir * w
    SwipeNotch.progress(if (dragNb == null) 0f else abs(dx) / (w * 0.18f))
}

/** Vorgebaute Nachbarseite in Richtung dir, im Rahmen außerhalb des Bildes (±Breite) abgelegt; null ohne Nachbarn. */
private fun MainActivity.neighbourView(frame: FrameLayout, page: View, dir: Int): View? {
    val nb = swipeTarget(dir)?.let { pages[it]?.page } ?: return null
    if (nb === page) return null
    if (nb.parent !== frame) {
        (nb.parent as? android.view.ViewGroup)?.removeView(nb)
        nb.setPadding(0, page.paddingTop, 0, 0); nb.alpha = 1f
        nb.translationX = dir * (frame.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels).toFloat()
        frame.addView(nb, frame.indexOfChild(page) + 1)
    }
    return nb
}

/**
 * Ab 1.99 (HP-068, Ruckeln): Nachbarseiten in Ruhe schon in den Rahmen legen (außerhalb des Bildes), damit beim
 * ersten Ziehen nichts mehr ausgelegt werden muss (am X2 gemessen ~60 ms Layout + 125 ms GPU im ersten Bild).
 */
internal fun MainActivity.stageNeighbours(frame: SwipeFrame, page: View) {
    if (page.parent !== frame || !frame.swipeEnabled || dragDir != 0) return
    for (dir in intArrayOf(-1, 1)) neighbourView(frame, page, dir)
}

/** Nachbarn der angezeigten Seite vorlegen (nach dem Vorbauen). */
internal fun MainActivity.stageNow() {
    val frame = window.decorView.findViewById<android.view.ViewGroup>(android.R.id.content)?.getChildAt(0) as? SwipeFrame ?: return
    val page = pages[viewIndex]?.page ?: return
    stageNeighbours(frame, page)
}

/** Finger bewegt sich waagerecht (noch vor dem Erkennen): Ebenen jetzt bauen, nicht im ersten Bild des Wischens. */
internal fun MainActivity.dragPrime(frame: FrameLayout, page: View, dir: Int) {
    if (dragDir != 0) return
    for (v in listOfNotNull(page, neighbourView(frame, page, dir))) {
        // ohne buildLayer(): das zeichnet im UI-Thread (am X2 133 ms Eingabe-Stau); so baut der RenderThread die Ebene
        if (v.layerType != View.LAYER_TYPE_HARDWARE) v.setLayerType(View.LAYER_TYPE_HARDWARE, null)
    }
}

/** Berührung ohne Wischen beendet: vorbereitete Ebenen wieder lösen. */
internal fun MainActivity.dragUnprime(frame: FrameLayout, page: View) {
    if (dragDir != 0) return
    for (i in 0 until frame.childCount) frame.getChildAt(i).let { if (it.layerType == View.LAYER_TYPE_HARDWARE && (it === page || pages.values.any { b -> b.page === it })) it.setLayerType(View.LAYER_TYPE_NONE, null) }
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
    val back = if (nb == null && dx != 0f) backSwipe(dir) else null
    val goBackNow = back != null && dragDir == dir && (abs(dx) > w * 0.18f || (abs(vx) > fling && vx > 0))
    dragNb = null; dragDir = 0
    if (goBackNow && back != null) {
        SwipeNotch.hide()
        val dur = (200f * (w - abs(dx)) / w).toLong().coerceIn(80L, 200L)
        page.animate().translationX(w).alpha(0.4f).setDuration(dur).setUpdateListener(null).withEndAction {
            dragLayersOff(page); goBack(back)
        }.start()
        return
    }
    if (go && nb != null && target != null) {
        val dur = (240f * (w - abs(dx)) / w).toLong().coerceIn(90L, 240L)
        SwipeNotch.commit(dur)
        page.animate().translationX(-dir * w).setDuration(dur).setUpdateListener(null).start()
        nb.animate().translationX(0f).setDuration(dur).setUpdateListener(null).withEndAction {
            dragLayersOff(page, nb)
            lastSwipeDir = 0; viewIndex = target; navPending = true; render()
        }.start()
    } else {
        SwipeNotch.hide()
        // ab 3.3.2b6 (#56): Einstellungen nur nach PIN – Wischen von der ersten Ansicht fragt danach
        if (dir < 0 && target == null && back == null && abs(dx) > w * 0.18f && viewIndex == firstMain() && SettingsLock.pinNeeded(connected)) openSettingsPage("Wischen")
        page.animate().translationX(0f).setDuration(180).setUpdateListener(null).withEndAction { dragLayersOff(page) }.start()
        // Nachbar bleibt vorgelegt (außerhalb des Bildes)
        nb?.animate()?.translationX(dir * w)?.setDuration(180)?.setUpdateListener(null)?.withEndAction { dragLayersOff(nb) }?.start()
    }
}

/** Symbol und Titel einer Ansicht (wie die Reiter der Kopfzeile). */
internal fun MainActivity.viewInfo(index: Int): Pair<String, String> {
    if (index == SETTINGS_INDEX) return "mdi:cog" to I18n.s(R.string.settings_settings)
    val v = config?.optJSONArray("views")?.optJSONObject(index) ?: JSONObject()
    val title = v.optString("title").ifEmpty { v.optString("path") }.ifEmpty { "Ansicht ${index + 1}" }
    return v.optString("icon").ifEmpty { "mdi:view-dashboard" } to title
}

/**
 * Ab 1.99 (HP-068): „Notch“ oben in der Mitte beim Wischen – Symbol und Titel der Zielseite. Wird mit dem Weg
 * sichtbar und ist ganz da, sobald Loslassen umblättert (18 % der Breite); Symbol dann in der Primärfarbe.
 */
internal object SwipeNotch {
    private var box: LinearLayout? = null
    private var icon: IconView? = null
    private var title: TextView? = null
    private var armed = false
    private var iconName = ""

    private fun ensure(frame: FrameLayout, a: MainActivity): LinearLayout {
        box?.let { if (it.parent === frame) return it }
        val r = a.dpf(16f)
        val ic = IconView(a, 20, false)
        val tv = TextView(a).apply { haFont("m", 14f, "medium"); setTextColor(C.TEXT); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val b = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dpi(16), a.dpi(6), a.dpi(18), a.dpi(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
                setColor((over(C.TILE, C.TEXT, 0.08f) and 0x00FFFFFF) or (0xF0 shl 24))
            }
            elevation = a.dpf(6f); alpha = 0f; visibility = View.GONE
            addView(ic, LinearLayout.LayoutParams(a.dpi(20), a.dpi(20)))
            addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = a.dpi(8) })
        }
        frame.addView(b, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        box = b; icon = ic; title = tv
        return b
    }

    fun target(frame: FrameLayout, a: MainActivity, index: Int?) {
        if (index == null) { hide(); return }
        val b = ensure(frame, a)
        val (ic, t) = a.viewInfo(index)
        armed = false
        iconName = ic; icon?.set(ic, C.TEXT, false); title?.text = t
        b.animate().cancel(); b.visibility = View.VISIBLE; b.alpha = 0f; b.translationY = -a.dpf(12f)
    }

    fun progress(p: Float) {
        val b = box ?: return
        if (b.visibility != View.VISIBLE) return
        val q = p.coerceIn(0f, 1f)
        b.alpha = q; b.translationY = -(1f - q) * b.height * 0.5f
        val on = p >= 1f
        if (on != armed) { armed = on; icon?.set(iconName, if (on) C.PRIMARY else C.TEXT, false) }
    }

    /** Umblättern: Notch bleibt stehen und zieht beim Neuaufbau in den neuen Rahmen um (adopt), dann ausblenden. */
    private var carry = false
    fun commit(dur: Long) {
        val b = box ?: return
        b.animate().cancel(); b.alpha = 1f; b.translationY = 0f
        carry = true
    }

    /** Nach render(): Notch der gewechselten Seite in den neuen Rahmen übernehmen und nach [HOLD_MS] ausblenden. */
    fun adopt(frame: FrameLayout) {
        val b = box ?: return
        if (!carry) return
        carry = false
        (b.parent as? android.view.ViewGroup)?.removeView(b)
        frame.addView(b, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        b.visibility = View.VISIBLE; b.alpha = 1f
        b.animate().alpha(0f).setStartDelay(HOLD_MS).setDuration(250).withEndAction { b.visibility = View.GONE }.start()
    }
    private const val HOLD_MS = 1200L

    fun hide() { carry = false; box?.animate()?.alpha(0f)?.setStartDelay(0)?.setDuration(120)?.withEndAction { box?.visibility = View.GONE }?.start() }
}
