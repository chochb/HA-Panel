package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * m3-power-summary-card (src/m3-power-summary-card.ts): Netzbilanz groß (Symbol 52/R18, Wert 32/700 + Einheit 16),
 * Autarkie-Chip (30, Blatt), zweiteiliger Anteilsbalken (12, Lücke 3) mit Legende 11, Kennzahlen-Raster (min 100, Kachel
 * 12/10 Pad, Symbol 28, Wert 17/700, Name 10). layout: compact = Kopfzeile mit Wert als Name + Symbolzeile.
 */
object M3PowerSummaryCard : CardType {
    override val types = setOf("custom:m3-power-summary-card")
    override val specs = mapOf("custom:m3-power-summary-card" to """{"keys": ["accent_color", "accent_opacity", "animation", "card_background", "card_version", "consumption_entity", "corners", "detail_mode", "detail_options", "export_color", "flow_tint_opacity", "glass_background", "grid_entity", "grid_sign", "import_color", "kw_threshold", "label_export", "label_import", "layout", "main_value", "metrics", "producer_color", "radius", "secondary_text_color", "show_self_sufficiency", "show_split_bar", "solar_entity", "tap_action", "text_color", "zero_threshold"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(if (card.optString("layout") == "compact") 6 else 12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private fun watts(card: JSONObject, v: Double): Pair<String, String> {
        val kw = card.optDouble("kw_threshold", 1000.0)
        return if (Math.abs(v) >= kw) java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = 1; maximumFractionDigits = 1 }.format(v / 1000.0) to "kW"
        else M3PowerListCard.nf(v) to "W"
    }
    private fun metric(card: JSONObject, raw: Double, unit: String?): Pair<String, String> = when (unit) {
        null, "", "W" -> watts(card, Math.max(0.0, raw)); "kW" -> watts(card, Math.max(0.0, raw * 1000)); else -> M3PowerListCard.nf(raw, 1) to unit
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val expC = M3.color(card.opt("export_color")) ?: M3.OK
        val impC = M3.color(card.opt("import_color")) ?: M3.GRID
        val prodC = M3.color(card.opt("producer_color")) ?: M3.SOLAR
        val accC = M3.color(card.opt("accent_color")) ?: M3.OK
        val zero = card.optDouble("zero_threshold", 10.0)
        val posExp = card.optString("grid_sign") == "positive_is_export"
        val grid = M3.str(card, "grid_entity")
        val cons = M3.str(card, "consumption_entity")
        val solar: List<String> = when (val s = card.opt("solar_entity")) { is String -> listOf(s).filter { it.isNotEmpty() }
            is org.json.JSONArray -> M3.list(s).filterIsInstance<String>(); else -> emptyList() }
        val metrics = M3.objs(card.optJSONArray("metrics"))
        val compact = card.optString("layout") == "compact"
        val consMain = card.optString("main_value") == "consumption"
        fun v(id: String?): Double = id?.let { p.state(it)?.state?.toDoubleOrNull() } ?: Double.NaN
        val tap = card.optJSONObject("tap_action")
        fun onTap() { if (tap != null) M3.run(p, tap, grid, card = card) else grid?.let { M3DetailSheet.open(p, card, it) } }

        // Normal: Kopfzeile
        val mainBg = GradientDrawable().apply { cornerRadius = ctx.dpf(18f) }
        val mainIcon = IconView(ctx, 26, false).apply { gravity = Gravity.CENTER }
        val mainWell = FrameLayout(ctx).apply { background = mainBg; addView(mainIcon, FrameLayout.LayoutParams(-1, -1)) }
        val mainLabel = M3.text(ctx, 12f, 400).apply { alpha = 0.6f }
        val mainNum = M3.text(ctx, 32f, 700).apply { includeFontPadding = false }
        val mainUnit = M3.text(ctx, 16f, 500).apply { alpha = 0.7f }
        val valueRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM
            addView(mainNum); addView(mainUnit, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(2); bottomMargin = ctx.dpi(3) }) }
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(mainLabel); addView(valueRow) }
        val chipBg = GradientDrawable().apply { cornerRadius = ctx.dpf(15f); setColor(M3.tint(accC, card.optDouble("accent_opacity", 18.0).toFloat())) }
        val chipFg = M3.ink(accC, M3.tint(accC, 18f), 4.5)
        val chipTxt = M3.text(ctx, 14f, 700, chipFg)
        val chip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = chipBg
            setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
            addView(IconView(ctx, 15, false).apply { set("mdi:leaf", chipFg, false) }); addView(chipTxt, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) }) }
        val mainRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(mainWell, LinearLayout.LayoutParams(ctx.dpi(52), ctx.dpi(52)))
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(14) })
            addView(chip, LinearLayout.LayoutParams(-2, ctx.dpi(30)))
            setOnClickListener { onTap() } }
        val segA = View(ctx); val segB = View(ctx)
        val segABg = GradientDrawable().apply { cornerRadius = ctx.dpf(6f) }; val segBBg = GradientDrawable().apply { cornerRadius = ctx.dpf(6f) }
        segA.background = segABg; segB.background = segBBg
        val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; addView(segA); addView(segB) }
        fun legendItem(): Pair<LinearLayout, Pair<GradientDrawable, android.widget.TextView>> {
            val sw = GradientDrawable().apply { cornerRadius = ctx.dpf(3f) }
            val t = M3.text(ctx, 11f, 400).apply { alpha = 0.7f }
            return LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(View(ctx).apply { background = sw }, LinearLayout.LayoutParams(ctx.dpi(8), ctx.dpi(8))); addView(t, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(5) }) } to (sw to t)
        }
        val (lA, lAv) = legendItem(); val (lB, lBv) = legendItem()
        val legend = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
            addView(lA, LinearLayout.LayoutParams(0, -2, 1f)); addView(lB, LinearLayout.LayoutParams(-2, -2)) }
        val grid3 = M3Flow(ctx, ctx.dpi(8), ctx.dpi(8), ctx.dpi(100), 0)
        // Kompakt
        val header = M3Header(ctx)
        if (compact) f.add(header) else {
            f.add(mainRow); f.add(bar, LinearLayout.LayoutParams(-1, ctx.dpi(12))); f.add(legend); f.add(grid3)
        }
        if (compact) header.setOnClickListener { onTap() }

        fun metricTile(m: JSONObject): View {
            val id = m.optString("entity"); val st = p.state(id)
            val raw = st?.state?.toDoubleOrNull()
            val un = raw == null
            val prod = m.optString("type") == "producer"
            val explicit = M3.color(m.opt("color"))
            val col = explicit ?: if (prod) prodC else C.TEXT
            val bg = if (explicit != null || prod) M3.tint(col, 14f) else M3.tint(C.TEXT, 7f)
            val iconBg = if (explicit != null || prod) M3.tint(col, 24f) else M3.tint(C.TEXT, 12f)
            val (n, u) = metric(card, Math.max(0.0, raw ?: 0.0), st?.attrs?.optString("unit_of_measurement")?.takeIf { it.isNotEmpty() })
            val ink = if (un) C.TEXT else M3.ink(col, bg, 4.5)
            return LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = M3.rounded(bg, 18f, ctx)
                setPadding(ctx.dpi(10), ctx.dpi(12), ctx.dpi(10), ctx.dpi(12)); if (un) alpha = 0.5f
                addView(FrameLayout(ctx).apply { background = M3.rounded(iconBg, 10f, ctx)
                    addView(IconView(ctx, 15, false).apply { gravity = Gravity.CENTER; set(M3.str(m, "icon") ?: st?.attrs?.optString("icon")?.takeIf { it.isNotEmpty() } ?: "mdi:power-plug", M3.ink(col, iconBg), false) }, FrameLayout.LayoutParams(-1, -1)) },
                    LinearLayout.LayoutParams(ctx.dpi(28), ctx.dpi(28)).apply { bottomMargin = ctx.dpi(8) })
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM
                    addView(M3.text(ctx, 17f, 700, ink).apply { text = if (un) "–" else n })
                    if (!un) addView(M3.text(ctx, 11f, 500, ink).apply { text = u }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(2); bottomMargin = ctx.dpi(2) }) })
                addView(M3.text(ctx, 10f, 400).apply { alpha = 0.55f; text = M3.str(m, "name") ?: M3.name(JSONObject(), id, st) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(2) })
                setOnClickListener { M3DetailSheet.open(p, card, id) }
            }
        }

        var lastKey = ""
        fun render() {
            val gRaw = v(grid); val gUn = gRaw.isNaN()
            val exp = if (gUn) 0.0 else Math.max(0.0, if (posExp) gRaw else -gRaw)
            val imp = if (gUn) 0.0 else Math.max(0.0, if (posExp) -gRaw else gRaw)
            val dir = if (gUn || Math.abs(gRaw) <= zero) "neutral" else if (exp > imp) "export" else "import"
            val solarW = solar.map { v(it) }.filter { !it.isNaN() }.sumOf { Math.max(0.0, it) }
            val cRaw = if (cons != null) v(cons) else imp + solarW
            val c = if (cRaw.isNaN()) 0.0 else Math.max(0.0, cRaw)
            val key = "$gRaw|$solarW|$cRaw|" + metrics.joinToString { p.state(it.optString("entity"))?.state ?: "" }
            if (key == lastKey) return; lastKey = key
            val icon = when (dir) { "export" -> "mdi:transmission-tower-export"; "import" -> "mdi:transmission-tower-import"; else -> "mdi:transmission-tower" }
            val col = when (dir) { "export" -> expC; "import" -> impC; else -> M3.OFF }
            val label = when { gUn -> M3.t(ctx, "power_summary_unavailable")
                dir == "export" -> M3.str(card, "label_export") ?: M3.t(ctx, "power_summary_export")
                dir == "import" -> M3.str(card, "label_import") ?: M3.t(ctx, "power_summary_import")
                else -> M3.t(ctx, "power_summary_neutral") }
            val (gn, gu) = watts(card, if (dir == "export") exp else if (dir == "import") imp else 0.0)
            val showSS = M3.bool(card, "show_self_sufficiency", true) && !gUn
            val ss = if (c > 0) ((c - imp) / c * 100).coerceIn(0.0, 100.0) else 0.0
            val tintPct = card.optDouble("flow_tint_opacity", 18.0).toFloat()
            if (compact) {
                val parts = ArrayList<Pair<String, String>>()
                fun w(x: Double) = watts(card, Math.max(0.0, x)).let { "${it.first} ${it.second}" }
                if (consMain) { if (!gUn) parts += icon to (if (dir == "neutral") "0 W" else "${if (dir == "export") "−" else ""}$gn $gu") }
                else if (cons != null || solar.isNotEmpty()) parts += "mdi:home-lightning-bolt-outline" to w(c)
                if (solar.isNotEmpty()) parts += "mdi:solar-power-variant-outline" to w(solarW)
                if (showSS) parts += "mdi:leaf" to "${Math.round(ss)} %"
                for (m in metrics) { val st = p.state(m.optString("entity")); val r = st?.state?.toDoubleOrNull() ?: continue
                    val (n, u) = metric(card, r, st.attrs.optString("unit_of_measurement").takeIf { it.isNotEmpty() })
                    parts += (M3.str(m, "icon") ?: st.attrs.optString("icon").takeIf { it.isNotEmpty() } ?: "mdi:power-plug") to "$n $u".trim() }
                val sb = android.text.SpannableStringBuilder()
                parts.forEachIndexed { i, (ic, t) -> if (i > 0) sb.append("   "); Mdi.glyph(ic)?.let { g -> sb.append(g, MdiSpan(ctx, 14f), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE) }; sb.append(" $t") }
                val name = if (consMain) (if (cRaw.isNaN()) "–" else w(c)) else if (gUn) "–" else "$gn $gu"
                val hc = if (consMain) C.PRIMARY else col
                header.bind(if (consMain) "mdi:home-lightning-bolt-outline" else icon, hc, tintPct, name,
                    if (parts.isEmpty()) (if (consMain) M3.t(ctx, "power_summary_short_consumption") else label) else sb)
                header.alpha = if (gUn && !consMain) 0.5f else 1f
                return
            }
            mainBg.setColor(M3.tint(col, tintPct)); mainIcon.set(icon, M3.ink(col, M3.tint(col, tintPct)), false)
            mainLabel.text = label
            mainNum.text = if (gUn) "–" else gn; mainUnit.text = if (gUn) "" else gu
            mainNum.setTextColor(M3.ink(col, M3.surface, 3.0))
            mainRow.alpha = if (gUn) 0.5f else 1f
            chip.visibility = if (showSS) View.VISIBLE else View.GONE
            chipTxt.text = "${Math.round(ss)} %"
            val showBar = M3.bool(card, "show_split_bar", true) && solar.isNotEmpty() && solarW > 0 && !gUn
            bar.visibility = if (showBar) View.VISIBLE else View.GONE; legend.visibility = bar.visibility
            if (showBar) {
                val a = Math.min(solarW, c)
                val b = if (dir == "import") Math.max(0.0, c - solarW) else Math.max(0.0, solarW - c)
                val bc = if (dir == "import") impC else expC
                val tot = a + b; val pa = if (tot > 0) (a / tot).toFloat() else 0f
                segABg.setColor(prodC); segBBg.setColor(bc)
                segA.layoutParams = LinearLayout.LayoutParams(0, -1, pa).apply { marginEnd = if (pa < 1f) ctx.dpi(3) else 0 }
                segB.layoutParams = LinearLayout.LayoutParams(0, -1, 1f - pa)
                lAv.first.setColor(prodC); lBv.first.setColor(bc)
                lAv.second.text = "${M3.t(ctx, "power_summary_self_use")} ${Math.round(a)} W"
                lBv.second.text = "${M3.t(ctx, if (dir == "import") "power_summary_grid_share" else "power_summary_surplus")} ${Math.round(b)} W"
            }
            grid3.removeAllViews()
            metrics.forEach { grid3.addView(metricTile(it)) }
            grid3.visibility = if (metrics.isEmpty()) View.GONE else View.VISIBLE
        }
        render()
        (listOfNotNull(grid, cons) + solar + metrics.map { it.optString("entity") }).filter { it.isNotEmpty() }.distinct().forEach { p.bind(it) { render() } }
        return f
    }
}
