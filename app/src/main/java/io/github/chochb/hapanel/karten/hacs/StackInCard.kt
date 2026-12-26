package io.github.chochb.hapanel

import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * custom:stack-in-card (custom-cards/stack-in-card, ab 3.4.5b4, #86): Karten in EINER Kartenfläche ohne eigene Ränder.
 *
 * Wie das Original: innen ein `vertical-stack`/`horizontal-stack` (`mode`), außen eine ha-card mit optionalem `title`
 * und `overflow: hidden`. Die Flächen der enthaltenen Karten verlieren Hintergrund (transparent), Schatten und
 * Eckenradius ([Bare], ausgewertet in [cardShape]); der Rahmen bleibt wie im Original. `keep` behält einzelne Teile,
 * `--keep-background: true` (card_mod/Theme an einer Karte) behält deren Hintergrund. `outer_padding` (Standard mit
 * `keep.margin`) gibt dem Stapel 8 px Innenabstand. Eine verschachtelte stack-in-card behält ihre eigene Fläche
 * (das Original überspringt sie) und regelt ihre Karten selbst.
 */
object StackInCard : CardType {
    override val types = setOf("custom:stack-in-card")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "custom:stack-in-card" to """
            {
              "keys": ["cards", "keep", "keep.background", "keep.border_radius", "keep.box_shadow", "keep.margin", "keep.outer_padding", "mode", "title"],
              "values": {"mode": ["vertical", "horizontal"]}
            }
        """.trimIndent(),
    )

    /** Was an den Flächen enthaltener Karten wegfällt (true = entfernen). */
    class Bare(val background: Boolean, val shadow: Boolean, val radius: Boolean)

    private val bareTl = ThreadLocal<Bare?>()

    /** Gilt gerade für die gebaute Karte (null außerhalb einer stack-in-card). */
    val current: Bare? get() = bareTl.get()

    /** [block] mit [b] bauen; auch für spätere Neuaufbauten (card_mod-Vorlagen) mit dem gemerkten Wert. */
    fun <T> with(b: Bare?, block: () -> T): T {
        val old = bareTl.get(); bareTl.set(b)
        try { return block() } finally { bareTl.set(old) }
    }

    /** Hintergrund der gerade gebauten Karte entfernen? `--keep-background: true` an der Karte behält ihn. */
    fun dropBackground(): Boolean {
        val b = current ?: return false
        if (!b.background) return false
        val keep = Theme.raw("keep-background")?.trim()?.trim('\'', '"')?.trim()
        return keep != "true"
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val cards = card.optJSONArray("cards") ?: return null
        val keep = card.optJSONObject("keep")
        fun k(name: String) = keep?.optBoolean(name, false) == true
        val margin = k("margin")
        val outerPadding = keep?.takeIf { it.has("outer_padding") }?.optBoolean("outer_padding") ?: margin
        val horizontal = card.optString("mode") == "horizontal"
        // Außenfläche ohne die Regeln einer umgebenden stack-in-card (Original überspringt verschachtelte)
        val root = with(null) {
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = cardShape(ctx)
                // ha-card { overflow: hidden }: Inhalt an der runden Fläche abschneiden
                outlineProvider = ViewOutlineProvider.BACKGROUND
                clipToOutline = true
            }
        }
        card.optString("title").takeIf { it.isNotEmpty() }?.let { root.addView(cardHeader(ctx, it), LinearLayout.LayoutParams(MATCH, WRAP)) }
        val stack = JSONObject().put("type", if (horizontal) "horizontal-stack" else "vertical-stack").put("cards", cards)
        val bare = Bare(background = !k("background"), shadow = !k("box_shadow"), radius = !k("border_radius"))
        val inner = with(bare) { Cards.create(stack, p) } ?: return if (root.childCount > 0) root else null
        if (outerPadding) ctx.dpi(8).let { inner.setPadding(it, it, it, it) }
        root.addView(inner, LinearLayout.LayoutParams(MATCH, WRAP))
        return root
    }
}
