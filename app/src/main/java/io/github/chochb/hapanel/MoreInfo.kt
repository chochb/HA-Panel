package io.github.chochb.hapanel

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/** Einfacher Detail-Dialog je Domain (Ersatz fuer HAs more-info). */
object MoreInfo {
    fun show(p: Panel, id: String) {
        val ctx = p.act
        val own = ArrayList<() -> Unit>()
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(0xFF1C1F24.toInt(), ctx.dpf(16f))
            setPadding(ctx.dpi(20), ctx.dpi(20), ctx.dpi(20), ctx.dpi(20))
        }
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val icon = IconView(ctx, 44, true)
        val name = TextView(ctx).apply { textSize = 18f; setTextColor(C.TEXT) }
        head.addView(icon, icon.lp())
        head.addView(name, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(12) })
        val state = TextView(ctx).apply { textSize = 15f; setTextColor(C.DIM) }
        col.addView(head)
        col.addView(state, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ctx.dpi(8) })
        val feats = when (Ha.domain(id)) {
            "light" -> listOf("toggle", "light-brightness")
            "cover" -> listOf("cover-open-close", "cover-position")
            "climate" -> listOf("target-temperature", "climate-hvac-modes")
            "media_player" -> listOf("media-player-playback", "media-player-volume-slider")
            "switch", "input_boolean", "fan", "automation", "siren", "humidifier", "valve",
            "script", "scene", "button", "input_button", "lock" -> listOf("toggle")
            else -> emptyList()
        }
        if (Ha.domain(id) == "weather") {
            state.visibility = android.view.View.GONE
            col.addView(WeatherMoreInfo.build(p, id, own), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(16) })
        }
        for (t in feats) {
            Features.create(JSONObject().put("type", t), id, p, own)?.let {
                col.addView(it, LinearLayout.LayoutParams(MATCH, ctx.dpi(52)).apply { topMargin = ctx.dpi(14) })
            }
        }
        p.bind(id, own) {
            val st = p.state(id)
            name.text = Ha.friendly(st, id)
            icon.set(Icons.forEntity(id, st), if (Ha.isActive(st)) Ha.activeColor(Ha.domain(id), st) else C.DIM)
            state.text = Ha.stateText(id, st)
        }
        d.setContentView(col)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.window?.setLayout((ctx.resources.displayMetrics.widthPixels * 0.9).toInt(), WRAP)
        d.setCanceledOnTouchOutside(true)
        d.setOnDismissListener { own.forEach { it() } }
        d.show()
    }
}
