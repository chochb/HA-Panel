package io.github.chochb.hapanel

import android.content.Context
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.WeakHashMap

/**
 * Absicherung je Karte (ab 3.3.4b7, Int#56): Ein Fehler beim Aufbau, Messen, Anordnen oder Zeichnen einer Karte
 * reißt nicht mehr die ganze App mit (bisher: Absturz → 3 Neustarts → App weg, am Shelly wieder Stargate), sondern
 * die Karte wird durch eine Fehlerkarte ersetzt. Der Fehler (Kartentyp, Phase, Meldung, oberste Code-Zeilen) wird
 * gesammelt, im Diagnose-Paket mitgegeben und an die Integration gemeldet (Reparatur „Karte fehlerhaft“).
 *
 * Abgesichert sind Aufbau ([Cards.create]) und die Kinder von [SectionGrid] (darin stecken alle Karten der
 * Abschnitte, Masonry- und Panel-Raster; enthaltene Karten von Stapeln fallen mit ihrer äußeren Karte).
 */
object CardGuard {
    const val MAX = 20
    private val types = WeakHashMap<View, String>()
    private val errors = ArrayList<JSONObject>()
    /** Wird bei neuen Fehlern aufgerufen (MainActivity meldet sie an die Integration). */
    @Volatile var onError: (() -> Unit)? = null

    fun tag(v: View, type: String) { types[v] = type }
    fun typeOf(v: View): String = types[v] ?: v.javaClass.simpleName

    /** Fehler festhalten; true, wenn er neu ist (gleicher Typ + Phase + Meldung zählt nur einmal). */
    fun record(type: String, phase: String, e: Throwable): Boolean {
        Log.e("HaPanelLog", "Karte fehlerhaft: $type ($phase)", e)
        val msg = "${e.javaClass.simpleName}: ${e.message.orEmpty()}".take(300)
        val where = e.stackTrace.take(4).joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }
        synchronized(errors) {
            if (errors.any { it.optString("type") == type && it.optString("phase") == phase && it.optString("error") == msg }) return false
            errors.add(JSONObject().put("type", type).put("phase", phase).put("error", msg).put("where", where)
                .put("at", System.currentTimeMillis() / 1000))
            while (errors.size > MAX) errors.removeAt(0)
        }
        AppLog.add("Karte fehlerhaft: $type ($phase) – $msg")
        onError?.invoke()
        return true
    }

    fun list(): JSONArray = synchronized(errors) { JSONArray().also { a -> errors.forEach { a.put(it) } } }

    /** Neues Dashboard: alte Fehler vergessen (die Karten sind weg oder werden neu gebaut). */
    fun clear() { synchronized(errors) { errors.clear() }; onError?.invoke() }

    /** Fehlerkarte an der Stelle der Karte: Kartenfläche, Warnsymbol, Kartentyp. */
    fun errorView(ctx: Context, type: String): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        background = cardShape(ctx)
        minimumHeight = ctx.dpi(56)
        setPadding(ctx.dpi(12), ctx.dpi(8), ctx.dpi(12), ctx.dpi(8))
        Mdi.glyph("mdi:alert-outline")?.let { g ->
            addView(TextView(ctx).apply { typeface = Mdi.typeface; text = g; textSize = 18f; setTextColor(C.DIM); setPadding(0, 0, ctx.dpi(8), 0) })
        }
        addView(TextView(ctx).apply {
            text = I18n.s(R.string.card_error, type.ifEmpty { "?" }); textSize = 12f; setTextColor(C.DIM)
            maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        contentDescription = type
    }

    /** Kind [c] von [parent] durch eine Fehlerkarte ersetzen (nach dem laufenden Layout-Durchgang). */
    fun replace(parent: ViewGroup, c: View) {
        parent.post {
            val i = parent.indexOfChild(c)
            if (i < 0) return@post
            val lp = c.layoutParams
            val type = typeOf(c)
            parent.removeViewAt(i)
            try { parent.addView(errorView(parent.context, type).also { tag(it, type) }, i, lp) }
            catch (e: Exception) { Log.e("HaPanelLog", "Fehlerkarte", e) }
        }
    }
}
