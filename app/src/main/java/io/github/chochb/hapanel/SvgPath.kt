package io.github.chochb.hapanel

import android.graphics.Path

/** SVG-Pfad-Parser (M L H V C S Q T A Z, absolut und relativ) fuer Wetter- und Fremdsymbole. */
object SvgPath {
    private val TOKEN = Regex("[MmLlHhVvCcSsQqTtAaZz]|[-+]?(?:\\d*\\.\\d+|\\d+\\.?)(?:[eE][-+]?\\d+)?")

    fun parse(d: String): Path {
        val t = TOKEN.findAll(d).map { it.value }.toMutableList()
        val p = Path()
        var i = 0
        var cmd = 'M'
        var x = 0f; var y = 0f
        var sx = 0f; var sy = 0f
        var lcx = 0f; var lcy = 0f
        var lastCubic = false
        var lqx = 0f; var lqy = 0f
        var lastQuad = false
        fun num(): Float = t[i++].toFloat()
        fun isNum(k: Int) = k < t.size && !t[k][0].isLetter()
        while (i < t.size) {
            if (t[i][0].isLetter()) { cmd = t[i][0]; i++ }
            val rel = cmd.isLowerCase()
            if (cmd.uppercaseChar() != 'Q' && cmd.uppercaseChar() != 'T') lastQuad = false
            when (cmd.uppercaseChar()) {
                'M' -> {
                    val nx = num() + if (rel) x else 0f; val ny = num() + if (rel) y else 0f
                    p.moveTo(nx, ny); x = nx; y = ny; sx = nx; sy = ny
                    cmd = if (rel) 'l' else 'L'   // weitere Paare sind Linien
                    lastCubic = false
                }
                'L' -> { val nx = num() + if (rel) x else 0f; val ny = num() + if (rel) y else 0f; p.lineTo(nx, ny); x = nx; y = ny; lastCubic = false }
                'H' -> { val nx = num() + if (rel) x else 0f; p.lineTo(nx, y); x = nx; lastCubic = false }
                'V' -> { val ny = num() + if (rel) y else 0f; p.lineTo(x, ny); y = ny; lastCubic = false }
                'C' -> {
                    val ox = if (rel) x else 0f; val oy = if (rel) y else 0f
                    val x1 = num() + ox; val y1 = num() + oy; val x2 = num() + ox; val y2 = num() + oy
                    val nx = num() + ox; val ny = num() + oy
                    p.cubicTo(x1, y1, x2, y2, nx, ny); lcx = x2; lcy = y2; x = nx; y = ny; lastCubic = true
                }
                'S' -> {
                    val ox = if (rel) x else 0f; val oy = if (rel) y else 0f
                    val x1 = if (lastCubic) 2 * x - lcx else x; val y1 = if (lastCubic) 2 * y - lcy else y
                    val x2 = num() + ox; val y2 = num() + oy; val nx = num() + ox; val ny = num() + oy
                    p.cubicTo(x1, y1, x2, y2, nx, ny); lcx = x2; lcy = y2; x = nx; y = ny; lastCubic = true
                }
                'Q' -> {
                    val ox = if (rel) x else 0f; val oy = if (rel) y else 0f
                    val x1 = num() + ox; val y1 = num() + oy; val nx = num() + ox; val ny = num() + oy
                    p.quadTo(x1, y1, nx, ny); lqx = x1; lqy = y1; x = nx; y = ny; lastCubic = false; lastQuad = true
                    continue
                }
                'T' -> {
                    val ox = if (rel) x else 0f; val oy = if (rel) y else 0f
                    val x1 = if (lastQuad) 2 * x - lqx else x; val y1 = if (lastQuad) 2 * y - lqy else y
                    val nx = num() + ox; val ny = num() + oy
                    p.quadTo(x1, y1, nx, ny); lqx = x1; lqy = y1; x = nx; y = ny; lastCubic = false; lastQuad = true
                    continue
                }
                'A' -> {
                    val rx = num(); val ry = num(); val rot = num()
                    // Flags koennen ohne Trenner stehen ("a5 5 0 011 1"): als Zahl gelesen, Ziffern einzeln aufteilen
                    val flags = ArrayList<Float>()
                    while (flags.size < 2) {
                        val tk = t[i++]
                        if (tk.length > 1 && (tk[0] == '0' || tk[0] == '1') && tk[1] != '.') {
                            flags += (tk[0] - '0').toFloat()
                            val rest = tk.substring(1)
                            if (flags.size < 2) { flags += (rest[0] - '0').toFloat(); if (rest.length > 1) { t[i - 1] = rest.substring(1); i-- } }
                            else { t[i - 1] = rest; i-- }
                        } else flags += tk.toFloat()
                    }
                    val nx = num() + if (rel) x else 0f; val ny = num() + if (rel) y else 0f
                    arc(p, x, y, rx, ry, rot, flags[0] != 0f, flags[1] != 0f, nx, ny)
                    x = nx; y = ny; lastCubic = false
                }
                'Z' -> { p.close(); x = sx; y = sy; lastCubic = false; if (isNum(i)) cmd = 'L' else continue }
                else -> i++
            }
        }
        return p
    }

    /** Elliptischer Bogen (SVG-Endpunktform) als Kubik-Bezier-Stuecke. */
    private fun arc(p: Path, x1: Float, y1: Float, rxIn: Float, ryIn: Float, rotDeg: Float, large: Boolean, sweep: Boolean, x2: Float, y2: Float) {
        var rx = kotlin.math.abs(rxIn); var ry = kotlin.math.abs(ryIn)
        if (rx == 0f || ry == 0f || (x1 == x2 && y1 == y2)) { p.lineTo(x2, y2); return }
        val phi = Math.toRadians(rotDeg.toDouble())
        val cosP = kotlin.math.cos(phi); val sinP = kotlin.math.sin(phi)
        val dx = (x1 - x2) / 2.0; val dy = (y1 - y2) / 2.0
        val x1p = cosP * dx + sinP * dy; val y1p = -sinP * dx + cosP * dy
        var rxd = rx.toDouble(); var ryd = ry.toDouble()
        val lam = (x1p * x1p) / (rxd * rxd) + (y1p * y1p) / (ryd * ryd)
        if (lam > 1) { val f = kotlin.math.sqrt(lam); rxd *= f; ryd *= f }
        val num = rxd * rxd * ryd * ryd - rxd * rxd * y1p * y1p - ryd * ryd * x1p * x1p
        val den = rxd * rxd * y1p * y1p + ryd * ryd * x1p * x1p
        var co = kotlin.math.sqrt(kotlin.math.max(0.0, num / den))
        if (large == sweep) co = -co
        val cxp = co * rxd * y1p / ryd; val cyp = -co * ryd * x1p / rxd
        val cx = cosP * cxp - sinP * cyp + (x1 + x2) / 2.0
        val cy = sinP * cxp + cosP * cyp + (y1 + y2) / 2.0
        fun ang(ux: Double, uy: Double, vx: Double, vy: Double): Double {
            val a = kotlin.math.atan2(ux * vy - uy * vx, ux * vx + uy * vy); return a
        }
        val th1 = ang(1.0, 0.0, (x1p - cxp) / rxd, (y1p - cyp) / ryd)
        var dth = ang((x1p - cxp) / rxd, (y1p - cyp) / ryd, (-x1p - cxp) / rxd, (-y1p - cyp) / ryd)
        if (!sweep && dth > 0) dth -= 2 * Math.PI else if (sweep && dth < 0) dth += 2 * Math.PI
        val segs = kotlin.math.ceil(kotlin.math.abs(dth) / (Math.PI / 2)).toInt().coerceAtLeast(1)
        val d = dth / segs
        val k = 4.0 / 3.0 * kotlin.math.tan(d / 4)
        var t1 = th1
        repeat(segs) {
            val t2 = t1 + d
            val c1 = kotlin.math.cos(t1); val s1 = kotlin.math.sin(t1); val c2 = kotlin.math.cos(t2); val s2 = kotlin.math.sin(t2)
            fun px(ex: Double, ey: Double) = (cx + rxd * ex * cosP - ryd * ey * sinP).toFloat()
            fun py(ex: Double, ey: Double) = (cy + rxd * ex * sinP + ryd * ey * cosP).toFloat()
            p.cubicTo(px(c1 - k * s1, s1 + k * c1), py(c1 - k * s1, s1 + k * c1), px(c2 + k * s2, s2 - k * c2), py(c2 + k * s2, s2 - k * c2), px(c2, s2), py(c2, s2))
            t1 = t2
        }
    }
}
