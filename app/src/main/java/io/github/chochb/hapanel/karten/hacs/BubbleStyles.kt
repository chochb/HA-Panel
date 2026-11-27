package io.github.chochb.hapanel

import android.content.Context
import android.graphics.drawable.GradientDrawable
import org.json.JSONObject

/**
 * Bubble-`styles` nach dem Stil-Standard (assets/style-standard.json): Deklarationen je Bubble-Klasse und bekannte
 * Muster, die die App als native Option umsetzt. Zustandsklassen (`.is-…`) und `:not(…)` werden beim Zuordnen
 * übergangen. Einfache JS-Vorlagen `${…}` (Vergleich mit `?:`, siehe [JsLite]) werden in Werten je Zustand
 * ausgewertet ([value]); andere Vorlagen machen die Deklaration unwirksam.
 */
object BubbleStyles {
    private val cache = HashMap<String, Map<String, Map<String, String>>>()

    /** Klasse (ohne Punkt) → Eigenschaften, über alle Regeln zusammengeführt (`!important` vor normal). */
    private fun parse(styles: String): Map<String, Map<String, String>> = synchronized(cache) {
        cache.getOrPut(styles) {
            val out = HashMap<String, HashMap<String, Pair<String, Boolean>>>()
            // Kommentare entfernen; Klammern in ${…} schützen, damit die Regelsuche sie nicht als Block liest
            val src = Regex("\\$\\{([^{}]*)\\}").replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL).replace(styles, " ")) {
                "\u0001" + it.groupValues[1].replace(';', '\u0003') + "\u0002" }
            for (m in Regex("([^{}]+)\\{([^{}]*)\\}").findAll(src)) {
                val head = m.groupValues[1].trim()
                if (head.startsWith("@")) continue
                for (sel in Theme.splitTop(head, ',')) {
                    val s = Regex(":not\\([^)]*\\)").replace(sel, "").replace(Regex("\\.is-[\\w-]+"), "").trim()
                    val cm = Regex("^\\.([\\w-]+)$").find(s) ?: continue
                    val target = out.getOrPut(cm.groupValues[1]) { HashMap() }
                    for (d in m.groupValues[2].split(';')) {
                        val c = d.indexOf(':'); if (c <= 0) continue
                        var v = d.substring(c + 1).trim()
                        val imp = v.endsWith("!important"); if (imp) v = v.removeSuffix("!important").trim()
                        v = v.replace("\u0001", "\${").replace("\u0002", "}").replace('\u0003', ';')
                        val k = d.substring(0, c).trim().lowercase()
                        val old = target[k]
                        if (old == null || imp || !old.second) target[k] = v to imp
                    }
                }
            }
            out.mapValues { e -> e.value.mapValues { it.value.first } }
        }
    }

    /** Eigenschaften einer Bubble-Klasse, z. B. `bubble-pop-up`. */
    fun props(card: JSONObject, cls: String): Map<String, String> =
        card.optString("styles").ifEmpty { null }?.let { parse(it)[cls] } ?: emptyMap()

    fun has(card: JSONObject): Boolean = card.optString("styles").isNotBlank()

    /**
     * Wert einer Eigenschaft für die erste passende Klasse, mit ausgewerteten `${…}`-Vorlagen;
     * null, wenn nicht gesetzt oder eine Vorlage nicht dem Standard (js-einfach) entspricht.
     */
    fun value(card: JSONObject, classes: List<String>, key: String, st: EntityState?, p: Panel): String? {
        for (cls in classes) {
            val raw = props(card, cls)[key] ?: continue
            return JsLite.fill(raw, st, p)
        }
        return null
    }

    /** Farbe aus background-color bzw. background (nur einfache Farben, keine Verläufe). */
    fun colorOf(card: JSONObject, classes: List<String>, keys: List<String>, st: EntityState?, p: Panel): Int? {
        for (k in keys) value(card, classes, k, st, p)?.let { v -> Theme.parse(v)?.let { return it } }
        return null
    }

    /** Muster „Pop-up von oben“: `.bubble-pop-up { top: 0 }` (Bubble blendet sonst von unten ein). */
    fun popupTop(card: JSONObject): Boolean = props(card, "bubble-pop-up")["top"]?.let { Theme.len(it) == 0f } == true

    /** CSS `border-radius` (1–4 Werte, px) → Eckenradien für GradientDrawable (oben links, oben rechts, unten rechts, unten links). */
    fun radii(ctx: Context, value: String?): FloatArray? {
        val parts = value?.trim()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }?.takeIf { it.size in 1..4 } ?: return null
        val v = parts.map { Theme.len(it) ?: return null }
        val (tl, tr, br, bl) = when (v.size) { 1 -> listOf(v[0], v[0], v[0], v[0]); 2 -> listOf(v[0], v[1], v[0], v[1])
            3 -> listOf(v[0], v[1], v[2], v[1]); else -> v }
        return floatArrayOf(tl, tl, tr, tr, br, br, bl, bl).map { ctx.dpf(it) }.toFloatArray()
    }

    /** erster Wert von border-radius in dp. */
    fun firstLen(v: String): Float? = v.trim().split(Regex("\\s+")).firstOrNull()?.let { Theme.len(it) }

    /** opacity 0..1 (auch Prozent). */
    fun alpha(v: String): Float? = v.trim().let { if (it.endsWith("%")) it.dropLast(1).toFloatOrNull()?.div(100f) else it.toFloatOrNull() }?.coerceIn(0f, 1f)

    fun radiiBg(color: Int, radii: FloatArray): GradientDrawable = GradientDrawable().apply { setColor(color); cornerRadii = radii }
}
