package io.github.chochb.hapanel

import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * Entitätssuche (custom:search-card, postlund/search-card, ab 3.2b4): Suchfeld, darunter die passenden Entitäten als
 * Zeilen wie in der Entitätenkarte; Tippen öffnet Mehr-Infos. Wie die Karte: Suchtext ist ein regulärer Ausdruck ohne
 * Groß/Klein, verglichen mit entity_id und friendly_name, `included_domains` oder `excluded_domains` filtern, gezeigt
 * werden die ersten `max_results` (Vorgabe 10) nach entity_id sortiert, dazu „Showing x of y results“.
 * Die Entitätsliste kommt per get_states (die App abonniert nur Dashboard-Entitäten), Treffer außerhalb des Abos
 * werden für die Dauer der Anzeige einzeln abonniert. Eigene `actions` (Dienstaufrufe per Muster) gibt es nicht.
 * Erzeugt u. a. von der simon42-Strategie (show_search_card, search_card_variant custom).
 */
object SearchCard : CardType {
    override val types = setOf("custom:search-card")

    override val specs = mapOf(
        "custom:search-card" to """
            {
              "keys": ["max_results", "search_text", "included_domains", "excluded_domains"],
              "partial": {
                "actions": {"en": "Custom service actions are not offered", "de": "Eigene Dienstaktionen werden nicht angeboten"}
              }
            }
        """.trimIndent(),
    )

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    /** Einträge aus get_states (entity_id, friendly_name); älter als [MAX_AGE] → neu laden. */
    private class Index(val at: Long, val items: List<Pair<String, String>>)
    private var index: Index? = null
    private const val MAX_AGE = 60_000L

    /** Treffer wie _performSearch: Regex auf entity_id oder friendly_name, Domänenfilter; ungültiger Ausdruck → keine. */
    fun search(items: List<Pair<String, String>>, text: String, included: Set<String>?, excluded: Set<String>): List<String> {
        if (text.isEmpty()) return emptyList()
        val re = try { Regex(text, RegexOption.IGNORE_CASE) } catch (_: Exception) { return emptyList() }
        return items.filter { (id, name) ->
            val d = id.substringBefore('.')
            (re.containsMatchIn(id) || re.containsMatchIn(name)) && (if (included != null) d in included else d !in excluded)
        }.map { it.first }
    }

    private fun strings(card: JSONObject, key: String): Set<String>? =
        card.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }.toSet() }

    override fun create(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val max = card.optInt("max_results", 10).let { if (it <= 0) 10 else it }
        val included = strings(card, "included_domains")
        val excluded = strings(card, "excluded_domains") ?: emptySet()
        val hint = card.optString("search_text").ifEmpty { "Type to search..." }

        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        // #searchContainer / #results: 90 % breit, mittig
        val inner = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        root.addView(inner, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addOnLayoutChangeListener { v, l, _, r, _, ol, _, or, _ ->
            if (r - l != or - ol) { val pad = ((r - l) * 0.05f).toInt(); v.post { inner.setPadding(pad, 0, pad, 0) } }
        }

        val field = HaDialog.fieldOf(ctx, hint).apply { isSingleLine = true; setPadding(ctx.dpi(44), paddingTop, ctx.dpi(44), paddingBottom) }
        val box = android.widget.FrameLayout(ctx)
        box.addView(field, android.widget.FrameLayout.LayoutParams(MATCH, WRAP))
        box.addView(IconView(ctx, 24, false).apply { set("mdi:magnify", C.DIM, false) },
            android.widget.FrameLayout.LayoutParams(WRAP, WRAP, Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = ctx.dpi(12) })
        val clear = IconView(ctx, 24, false).apply { set("mdi:close", C.DIM, false); isClickable = true; setPadding(ctx.dpi(8), ctx.dpi(8), ctx.dpi(8), ctx.dpi(8)) }
        box.addView(clear, android.widget.FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = ctx.dpi(4) })
        inner.addView(box, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(5); bottomMargin = ctx.dpi(5) })

        val count = TextView(ctx).apply {
            haFont("m", 14f); setTextColor(C.TEXT); gravity = Gravity.END; setTypeface(typeface, Typeface.ITALIC); visibility = View.GONE
        }
        inner.addView(count, LinearLayout.LayoutParams(MATCH, WRAP))
        val results = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        inner.addView(results, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(15); bottomMargin = ctx.dpi(15) })

        // Abmeldungen der Zeilen (Bindungen) und Zusatz-Abos der Treffer
        val own = ArrayList<() -> Unit>()
        val watches = ArrayList<Int>()
        fun release() {
            own.forEach { it() }; own.clear()
            watches.forEach { p.client?.unsubscribe(it) }; watches.clear()
        }

        fun show(ids: List<String>, total: Int) {
            release()
            results.removeAllViews()
            val prev = p.scope
            p.scope = own
            try {
                for (id in ids) {
                    if (p.state(id) == null) p.client?.watch(id) {}?.takeIf { it >= 0 }?.let { watches += it }
                    val row = EntitiesCard.row(JSONObject().put("entity", id), p, false) ?: continue
                    results.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { if (results.childCount > 0) topMargin = ctx.dpi(8) })
                }
            } finally { p.scope = prev }
            results.visibility = if (results.childCount > 0) View.VISIBLE else View.GONE
            count.visibility = if (ids.isNotEmpty()) View.VISIBLE else View.GONE
            count.text = "Showing ${ids.size} of $total results"
        }

        var seq = 0
        fun go(text: String) {
            val n = ++seq
            if (text.isEmpty()) { show(emptyList(), 0); return }
            fun apply(items: List<Pair<String, String>>) {
                if (n != seq) return
                val all = search(items, text, included, excluded)
                show(all.take(max).sorted(), all.size)
            }
            val idx = index
            if (idx != null && System.currentTimeMillis() - idx.at < MAX_AGE) { apply(idx.items); return }
            val c = p.client?.takeIf { it.ready } ?: run { idx?.let { apply(it.items) }; return }
            c.request(JSONObject().put("type", "get_states")) { ok, msg ->
                val arr = msg.optJSONArray("result")
                val items = if (ok && arr != null) (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { o ->
                    val id = o.optString("entity_id").ifEmpty { return@let null }
                    id to Ha.str(o.optJSONObject("attributes") ?: JSONObject(), "friendly_name")
                } } else null
                if (items != null) index = Index(System.currentTimeMillis(), items)
                root.post { apply(items ?: idx?.items ?: emptyList()) }
            }
        }

        // _debounce 100 ms wie die Karte
        val pending = Runnable { go(field.text.toString()) }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { root.removeCallbacks(pending); root.postDelayed(pending, 100) }
        })
        clear.setOnClickListener { root.removeCallbacks(pending); field.setText(""); root.removeCallbacks(pending); seq++; show(emptyList(), 0) }
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { if (field.text.isNotEmpty() && results.childCount == 0) go(field.text.toString()) }
            override fun onViewDetachedFromWindow(v: View) { root.removeCallbacks(pending); seq++; release(); results.removeAllViews() }
        })
        return root
    }
}
