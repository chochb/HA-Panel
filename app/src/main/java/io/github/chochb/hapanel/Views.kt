package io.github.chochb.hapanel

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.widget.TextView
import java.util.Locale

object C {
    const val BG = 0xFF111316.toInt()
    const val TILE = 0xFF22252B.toInt()
    const val TILE_ON = 0xFF3A3220.toInt()
    const val ACCENT = 0xFFFFB300.toInt()
    const val TEXT = 0xFFECEFF4.toInt()
    const val DIM = 0xFF9AA0A8.toInt()
    const val HEAT = 0xFFFF7043.toInt()
    const val BTN = 0xFF2E3238.toInt()
    const val BTN_ACTIVE = 0xFF4A5A70.toInt()
}

const val MATCH = -1
const val WRAP = -2

typealias ClientRef = () -> HaClient?

fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density
fun Context.dpi(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun roundBg(color: Int, radius: Float): GradientDrawable =
    GradientDrawable().apply { setColor(color); cornerRadius = radius }

fun pressBg(ctx: Context, normal: Int, pressed: Int, radiusDp: Float = 12f): StateListDrawable {
    val r = ctx.dpf(radiusDp)
    return StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), roundBg(pressed, r))
        addState(intArrayOf(), roundBg(normal, r))
    }
}

fun makeButton(ctx: Context, label: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
    text = label
    textSize = 20f
    setTextColor(C.TEXT)
    gravity = Gravity.CENTER
    background = pressBg(ctx, C.BTN, C.BTN_ACTIVE)
    minWidth = ctx.dpi(60)
    minHeight = ctx.dpi(56)
    setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
    isClickable = true
    setOnClickListener { onClick() }
}

fun fmt1(v: Double): String = String.format(Locale.GERMANY, "%.1f", v)
