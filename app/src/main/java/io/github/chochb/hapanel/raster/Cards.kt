package io.github.chochb.hapanel

import android.graphics.Typeface
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** Baut native Views aus Lovelace-Kartenkonfigurationen über die [CardRegistry]. Unbekannte Karten: Platzhalter. */
object Cards {
    fun lp(card: JSONObject): SectionGrid.LP {
        val def = CardRegistry.of(card.optString("type"))?.defaultSize(card) ?: SectionGrid.LP(12, 0)
        val go = card.optJSONObject("grid_options")
        // „full“ = ganze Breite des Abschnitts (bei column_span 2: 24 Spalten); SectionGrid begrenzt auf seine Spaltenzahl
        val cols = when (val c = go?.opt("columns")) { is Number -> c.toInt(); "full" -> 1000; else -> def.cols }
        val rows0 = when (val r = go?.opt("rows")) { is Number -> r.toInt(); "auto" -> 0; else -> def.rows }
        // wie HA: Zahlenwerte auf min_rows/min_columns der Karte anheben, „auto“ (0) bleibt
        val min = CardRegistry.of(card.optString("type"))?.minSize(card)
        val rows = if (rows0 > 0 && min != null) maxOf(rows0, min.rows) else rows0
        return SectionGrid.LP(if (min != null) maxOf(cols, min.cols) else cols, rows)
    }

    /** Kartentypen, deren HA-Element die Option `theme` anwendet (applyThemesOnElement, HA-Frontend 2026.11). */
    val THEMED = setOf("alarm-panel", "button", "calendar", "entities", "entity", "gauge", "glance", "humidifier", "light",
        "logbook", "markdown", "media-control", "picture", "picture-elements", "picture-entity", "picture-glance",
        "plant-status", "statistic", "thermostat", "timer-list", "todo-list", "weather-forecast")

    /**
     * ab 3.3.4b7 (Int#56): Fehler beim Aufbau einer Karte ergeben eine Fehlerkarte an ihrer Stelle statt eines
     * App-Absturzes ([CardGuard]); der Kartentyp hängt an der View, damit spätere Fehler (Messen, Zeichnen) ihn nennen.
     */
    fun create(card: JSONObject, p: Panel): View? {
        val type = card.optString("type")
        val v = try { build(card, p) } catch (e: Exception) {
            CardGuard.record(type, "build", e)
            CardGuard.errorView(p.act, type)
        } ?: return null
        CardGuard.tag(v, type)
        return v
    }

    private fun build(card: JSONObject, p: Panel): View? {
        val type = card.optString("type")
        val t = CardRegistry.of(type)
        if (t == null) {
            // ab 2.27 (HP-034): Kartenpaket setzt den Typ aus vorhandenen Karten zusammen
            CardTemplates.resolve(card)?.takeIf { it.optString("type") != type && CardTemplates.types.contains(it.optString("type")).not() }?.let { return create(it, p) }
            // Nicht unterstützt: schlichter Platzhalter an der Stelle der Karte (Layout bleibt wie in HA);
            // gemeldet wird über die Reparaturen der Integration. Sichtbarkeit wie bei echten Karten.
            Log.i(HaClient.TAG, "Karte nicht unterstuetzt: $type")
            // ab 3.4.4 (Int#67): auf Wunsch und starker Hardware im HA-Frontend (WebView), sonst Platzhalter
            val v = WebCustomCard.create(card, p) ?: placeholder(p.act, type)
            p.visibility(v, card.optJSONArray("visibility"), card.optString("entity").ifEmpty { null })
            return v
        }
        // ab 3.0b6 (Issue #25): card_mod mit Jinja – HA rendert die Vorlage live, die Karte wird mit dem Ergebnis neu
        // gebaut (statischer Stil, eigene Abos der Karte bleiben je Aufbau); vorher eine leere Hülle an ihrer Stelle.
        // ab 3.0b9: Variablen wie card-mod (config, entity); scheitert die Vorlage, erscheint die Karte ohne Stil
        if (CardMod.hasTemplate(card)) {
            val box = android.widget.FrameLayout(p.act)
            var last: String? = null
            // ab 3.4.5b4 (#86): Neuaufbau später im Rückruf – Regeln einer umgebenden stack-in-card mitnehmen
            val bare = StackInCard.current
            fun show(c2: JSONObject) {
                val v = StackInCard.with(bare) { create(c2, p) } ?: return
                box.removeAllViews()
                box.addView(v, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
            }
            Templates.renderIds(p, CardMod.raw(card)!!, Templates.mushVars(card), null, {
                if (last == null) { last = ""; AppLog.add("card_mod: Vorlage fehlerhaft (${card.optString("type")}), Karte ohne Stil"); show(JSONObject(card.toString()).apply { remove("card_mod") }) }
            }) { css ->
                if (css == last) return@renderIds
                last = css
                show(JSONObject(card.toString()).put("card_mod", JSONObject().put("style", css)))
            }
            return box
        }
        // Option `theme` (wie HA applyThemesOnElement am Kartenelement), darin card-mod-Stile des Themes: Variablen und Fläche
        val t0 = android.os.SystemClock.uptimeMillis()
        val cm = CardMod.static(card)
        val v = Theme.withVars(if (type in THEMED) Theme.themeVars(card.optString("theme")) else emptyMap()) {
            // HP-126: eigenes card_mod (ohne Jinja) wie die Theme-Stile auf jede native Kartenfläche
            ThemeCss.build("card-mod-card", ThemeCss.cardHost(card),
                listOf("ha-card", "ha-card::before", "bubble-container", "bubble-container::before"), cm?.css) {
                CardMod.withIcon(cm?.css?.let { CardMod.iconStyleOf(it, ThemeCss.cardHost(card)) }) { CardMod.withFeatures(cm) { CardAnims.building(cm?.animation != null) { t.create(card, p) } } }?.also { v ->
                    ThemeCss.prop("ha-card", "opacity")?.let { CardMod.opacity(it) }?.let { v.alpha = it }
                }
            }
        } ?: return null
        // ab 3.2b6 (Int#40): card_mod-Animation an ha-card (mit Jinja: Karte wird bei Änderung neu gebaut → startet/endet mit)
        cm?.animation?.let { CardAnims.card(v, it) }
        // Leistungsmessung: langsame Karten (inkl. enthaltener Karten) im Log
        (android.os.SystemClock.uptimeMillis() - t0).let { if (it >= 40) Perf.log("card", "type=$type ms=$it") }
        p.visibility(v, card.optJSONArray("visibility"), card.optString("entity").ifEmpty { null })
        return v
    }

    /**
     * Platzhalter: Kartenfläche im Theme, Symbol, „Karte nicht unterstützt“ und der Kartentyp (keine Warnfarbe).
     * ab 3.4.4 (Int#67): vorher nur der Typ in kleiner Nebenfarbe – auf dem Wanddisplay wirkte das wie eine leere Fläche;
     * jetzt Titel in Textfarbe, Symbol in Akzentfarbe, Inhalt mittig auch bei hohen Rasterflächen.
     */
    private fun placeholder(ctx: android.content.Context, type: String): View =
        android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            background = cardShape(ctx)
            minimumHeight = ctx.dpi(64)
            setPadding(ctx.dpi(14), ctx.dpi(10), ctx.dpi(14), ctx.dpi(10))
            Mdi.glyph("mdi:puzzle-remove-outline")?.let { g ->
                addView(TextView(ctx).apply {
                    typeface = Mdi.typeface; text = g; textSize = 24f
                    setTextColor(Theme.color("primary-color", C.DIM))
                    setPadding(0, 0, ctx.dpi(10), 0)
                })
            }
            addView(android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                addView(TextView(ctx).apply {
                    text = I18n.s(R.string.card_unsupported); textSize = 14f; setTextColor(C.TEXT)
                    maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                addView(TextView(ctx).apply {
                    text = type.ifEmpty { "?" }; textSize = 12f; setTextColor(C.DIM)
                    maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                })
            }, android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT).apply { weight = 0f })
            contentDescription = I18n.s(R.string.card_unsupported) + ": " + type
        }

    fun addAll(g: SectionGrid, cards: JSONArray?, p: Panel, full: Boolean = false) {
        if (cards == null) return
        for (i in 0 until cards.length()) {
            val c = cards.optJSONObject(i) ?: continue
            val v = create(c, p) ?: continue
            val lp = lp(c)
            g.addView(v, if (full) SectionGrid.LP(12, lp.rows) else lp)
        }
    }
}
