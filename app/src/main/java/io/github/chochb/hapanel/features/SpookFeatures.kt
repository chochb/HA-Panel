package io.github.chochb.hapanel

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * ab 3.3.7b3 (HA-Panel#73): Spook „Action buttons“ (frenck/spook, frontend/dashboard/src/elements/action-buttons-feature.ts).
 * Reihe gleich breiter Tasten (Symbol und/oder label), jede mit eigener tap_action; confirmation der Taste gewinnt
 * über die der Aktion. Eine Taste mit entity leuchtet in deren Zustandsfarbe, solange sie aktiv ist (action-buttons/state.ts).
 * Funktioniert in jeder Karte mit Funktionen (Kachel, Bereich, Thermostat …); ohne entity gilt die der Karte.
 */
object SpookActionButtonsFeature : FeatureType {
    const val TYPE = "custom:spook-action-buttons-feature"
    override val types = setOf(TYPE)
    override val specs = mapOf(TYPE to """["buttons"]""")

    /** Spook actionOf(): Aktion der Taste, confirmation der Taste (wenn gesetzt und nicht false) eingesetzt. */
    fun actionOf(b: JSONObject): JSONObject {
        val tap = b.optJSONObject("tap_action") ?: JSONObject().put("action", "none")
        val conf = b.opt("confirmation")
        if (conf == null || conf == false || conf == JSONObject.NULL || conf == "") return tap
        return JSONObject(tap.toString()).put("confirmation", conf)
    }

    /** Spook isShown(): ohne label und icon gibt es nichts zu zeigen. */
    fun isShown(b: JSONObject): Boolean = b.optString("label").isNotBlank() || b.optString("icon").isNotBlank()

    /** Spook isActive(): wie stateActive, zusätzlich timer_list (aktiv, solange nicht 0). */
    fun isActive(id: String, st: EntityState?): Boolean {
        if (Ha.domain(id) != "timer_list") return StateColor.isActive(id, st)
        val s = st?.state ?: return false
        return s !in setOf("unavailable", "unknown", "off", "0")
    }

    /** Spook activeColour(): nur gefärbte Domänen und nur aktiv; sonst null (Taste grau). */
    fun activeColor(id: String, st: EntityState?): Int? {
        val d = Ha.domain(id)
        if ((d !in StateColor.COLORED && d != "timer_list") || !isActive(id, st)) return null
        if (d == "timer_list") return Theme.colorOrNull("state-timer_list-active-color") ?: Theme.colorOrNull("state-active-color") ?: StateColor.AMBER
        return StateColor.stateColor(id, st) ?: Theme.colorOrNull("state-active-color") ?: StateColor.AMBER
    }

    override fun create(c: FeatureCtx): View? {
        val arr = c.f.optJSONArray("buttons") ?: return null
        val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter(::isShown)
        if (list.isEmpty()) return null
        val cardEntity = c.id.ifEmpty { null }
        return HaUi.group(c.ctx, list.map { b -> button(c, b, cardEntity) })
    }

    private fun button(c: FeatureCtx, b: JSONObject, cardEntity: String?): View {
        val ctx = c.ctx
        val label = b.optString("label").trim().ifEmpty { null }
        val icon = b.optString("icon").trim().ifEmpty { null }
        val ent = b.optString("entity").trim().ifEmpty { null }
        // ab 3.4.4b4 (#83): Fläche und Farbe der Tasten aus card_mod/UIX (`.buttons button { background; color }`)
        val look = HaUi.buttonLook()
        val iv = icon?.let { HaUi.iconText(ctx, it, 20f, look.fg) }
        val tv = label?.let { HaUi.label(ctx, it, 14f, look.fg) }
        val v = SpookButton(ctx, iv, tv)
        v.contentDescription = label
        v.background = HaUi.pressable(ctx, look.bg, look.bgA)
        v.isClickable = true
        // Kartenaktion darunter nicht auslösen: der Klick bleibt an der Taste (stopPropagation)
        v.setOnClickListener { c.p.run(actionOf(b), ent ?: cardEntity, "none") }
        // Nur eine Entität, die die Taste selbst nennt, lässt sie leuchten (Spook)
        if (ent != null) {
            val paint = {
                val col = activeColor(ent, c.p.state(ent))
                v.background = if (col != null) HaUi.pressable(ctx, col, 0.2f) else HaUi.pressable(ctx, look.bg, look.bgA)
                if (iv != null && icon != null) iv.set(icon, col ?: look.fg, false)
            }
            AreaCard.ensure(c.p, ent) { v.post { paint() } }
            c.p.bind(ent, c.own) { paint() }
        }
        return v
    }

    /** Symbol + Text mittig, 4 dp Abstand, 8 dp Rand; unter 72 dp Breite weicht der Text dem Symbol (@container max-width 72px). */
    private class SpookButton(ctx: Context, val icon: TextView?, val text: TextView?) : LinearLayout(ctx) {
        init {
            orientation = HORIZONTAL; gravity = Gravity.CENTER
            setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0)
            icon?.let { addView(it, LayoutParams(ctx.dpi(20), ctx.dpi(20))) }
            text?.let { addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (icon != null) marginStart = ctx.dpi(4) }) }
        }

        override fun onMeasure(w: Int, h: Int) {
            if (icon != null && text != null) {
                val hide = MeasureSpec.getSize(w) <= context.dpi(72)
                val vis = if (hide) GONE else VISIBLE
                if (text.visibility != vis) text.visibility = vis
            }
            super.onMeasure(w, h)
        }
    }
}
