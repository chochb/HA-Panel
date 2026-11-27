package io.github.chochb.hapanel

import android.graphics.Color
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Debug „Vorladen“: prüft, ob Nachbarseiten vorgebaut und die Detail-Daten der Entitäten im Speicher sind,
 * und zählt Treffer beim Wischen und Öffnen. Schaltbar per `adb … --ez debug true|false` (Entwicklungsumgebung:
 * Werkzeug display_intent); Zustand bleibt gespeichert. Ergebnis: Leiste unten links, hapanel.log und App-Protokoll.
 * Seit 1.08 ohne Schalter und Meldung an die Integration.
 */
object Debug {
    @Volatile var enabled = false
    private var pageHit = 0; private var pageMiss = 0
    private var detailHit = 0; private var detailMiss = 0
    private var last: JSONObject? = null
    var bar: TextView? = null
    var onResult: ((JSONObject) -> Unit)? = null

    fun set(on: Boolean) {
        if (enabled == on) return
        enabled = on
        pageHit = 0; pageMiss = 0; detailHit = 0; detailMiss = 0; last = null
        AppLog.add("Debug Vorladen: ${if (on) "an" else "aus"}")
        show()
    }

    /** Seitenwechsel: war die Seite vorgebaut? */
    fun page(name: String, prebuilt: Boolean) {
        if (!enabled) return
        if (prebuilt) pageHit++ else pageMiss++
        AppLog.add("Debug: Seite $name ${if (prebuilt) "vorgebaut" else "neu gebaut"}")
        show()
    }

    /** Detail-Daten beim Öffnen: aus dem Speicher (Alter) oder nachgeladen (Dauer). */
    fun detail(key: String, hit: Boolean, ms: Long) {
        if (!enabled) return
        if (hit) detailHit++ else detailMiss++
        AppLog.add("Debug: $key ${if (hit) "aus Speicher (${ms / 1000} s alt)" else "nachgeladen ($ms ms)"}")
        show()
    }

    /** Prüfung: Nachbarn vorgebaut? Detail-Daten aller Entitäten der Seiten frisch im Speicher? */
    fun check(expectedPages: List<String>, builtPages: Set<String>, keys: List<String>) {
        if (!enabled) return
        val pagesOk = expectedPages.count { it in builtPages }
        val missing = keys.filter { Prefetch.age(it) == null }
        val ok = pagesOk == expectedPages.size && missing.isEmpty()
        val r = JSONObject().put("ok", ok)
            .put("pages", "$pagesOk/${expectedPages.size}").put("details", "${keys.size - missing.size}/${keys.size}")
            .put("page_hits", pageHit).put("page_misses", pageMiss).put("detail_hits", detailHit).put("detail_misses", detailMiss)
            .put("missing", JSONArray(missing.take(20))).put("at", System.currentTimeMillis() / 1000)
        last = r
        AppLog.add("Debug Prüfung: ${if (ok) "OK" else "FEHLT"} – Seiten ${r.optString("pages")}, Detail-Daten ${r.optString("details")}" +
            if (missing.isNotEmpty()) " (fehlt: ${missing.take(5).joinToString()}${if (missing.size > 5) " …" else ""})" else "")
        show()
        onResult?.invoke(r)
    }

    private fun show() {
        val b = bar ?: return
        b.post {
            if (!enabled) { b.visibility = android.view.View.GONE; return@post }
            val r = last
            b.text = "Vorladen · Wischen ${pageHit}/${pageHit + pageMiss} · Details ${detailHit}/${detailHit + detailMiss}" +
                (r?.let { "\nPrüfung ${if (it.optBoolean("ok")) "OK" else "FEHLT"}: Seiten ${it.optString("pages")}, Daten ${it.optString("details")}" } ?: "\nPrüfung läuft …")
            b.setBackgroundColor(if (r != null && !r.optBoolean("ok")) 0xCCB71C1C.toInt() else 0xCC303540.toInt())
            b.visibility = android.view.View.VISIBLE
        }
    }

    /** Leiste unten links (theme-unabhängig wie die Statusmeldung). */
    fun attach(root: FrameLayout) {
        val ctx = root.context
        val t = TextView(ctx).apply {
            textSize = 10f; setTextColor(Color.WHITE); setPadding(ctx.dpi(8), ctx.dpi(4), ctx.dpi(8), ctx.dpi(4))
            visibility = android.view.View.GONE
        }
        root.addView(t, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START).apply { bottomMargin = ctx.dpi(4); marginStart = ctx.dpi(4) })
        bar = t
        show()
    }
}
