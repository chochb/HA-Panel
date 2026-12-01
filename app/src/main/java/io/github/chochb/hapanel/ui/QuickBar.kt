package io.github.chochb.hapanel

import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Schnellsuche am Display (ab 2.27, HP-029) für den Mushroom-Chip „quickbar“: wie die Quick Bar von HA eine Suche über
 * Entitäten (mode „entity“, Standard) bzw. Geräte (mode „device“); Antippen öffnet die Details (bei Geräten die erste
 * Entität). mode „command“ (Befehle der HA-Oberfläche) gibt es am Display nicht und fällt auf Entitäten zurück.
 */
object QuickBar {
    private const val MAX = 60

    fun show(p: Panel, mode: String) {
        val act = p.act
        val states = act.client?.states?.toMap() ?: emptyMap()
        val byDevice = mode == "device"
        val items: List<Triple<String, String, String?>> = if (byDevice) {
            states.keys.groupBy { Registry.device(it) ?: "" }.filterKeys { it.isNotEmpty() }
                .map { (dev, ids) -> Triple(ids.sorted().first(), dev, Registry.area(ids.first())) }.sortedBy { it.second.lowercase() }
        } else states.map { (id, st) -> Triple(id, Ha.friendly(st, id), Registry.area(id) ?: Registry.device(id)) }.sortedBy { it.second.lowercase() }
        val dlg = HaDialog(act, if (byDevice) (if (I18n.de) "Geräte suchen" else "Search devices") else (if (I18n.de) "Entitäten suchen" else "Search entities"), heightFraction = 0.8f)
        dlg.content.setPadding(act.space(4), act.space(2), act.space(4), 0)
        val field = HaDialog.fieldOf(act, if (I18n.de) "Suchen" else "Search")
        dlg.content.addView(field, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT))
        val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        dlg.content.addView(ScrollView(act).apply { addView(list) }, LinearLayout.LayoutParams(MATCH, 0, 1f))
        fun fill(q: String) {
            list.removeAllViews()
            val words = q.lowercase().split(" ").filter { it.isNotBlank() }
            val hits = items.filter { (id, name, sec) -> words.all { w -> id.lowercase().contains(w) || name.lowercase().contains(w) || sec?.lowercase()?.contains(w) == true } }
            for ((id, name, sec) in hits.take(MAX)) {
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = act.dpi(48)
                    background = HaUi.pressable(act, C.TEXT, 0f); isClickable = true
                    setOnClickListener { dlg.dismiss(); MoreInfo.show(p, id) }
                }
                row.addView(IconView(act, 24, false).apply { set(Icons.forEntity(id, states[id]), Theme.color("state-icon-color", C.DIM), false); gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(act.dpi(24), act.dpi(24)))
                val info = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
                info.addView(TextView(act).apply { text = name; haFont("m", 14f); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                info.addView(TextView(act).apply { text = if (byDevice) (sec ?: "") else (sec?.let { "$it · $id" } ?: id); haFont("s", 12f); setTextColor(C.DIM); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = act.space(4) })
                list.addView(row, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
            if (hits.isEmpty()) list.addView(TextView(act).apply { text = if (I18n.de) "Keine Treffer" else "No results"; haFont("m", 14f); setTextColor(C.DIM); setPadding(0, act.space(4), 0, 0) })
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { fill(s?.toString() ?: "") }
        })
        fill("")
        dlg.footerAction(I18n.s(R.string.cancel), false) { dlg.dismiss() }
        dlg.show()
    }
}
