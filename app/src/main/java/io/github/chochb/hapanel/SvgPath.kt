package io.github.chochb.hapanel

import android.graphics.Path

/** Minimaler SVG-Pfad-Parser (M L H V C S Q Z, absolut und relativ) fuer die HA-Wettersymbole. */
object SvgPath {
    private val TOKEN = Regex("[MmLlHhVvCcSsQqZz]|[-+]?(?:\\d*\\.\\d+|\\d+\\.?)(?:[eE][-+]?\\d+)?")

    fun parse(d: String): Path {
        val t = TOKEN.findAll(d).map { it.value }.toList()
        val p = Path()
        var i = 0
        var cmd = 'M'
        var x = 0f; var y = 0f
        var sx = 0f; var sy = 0f
        var lcx = 0f; var lcy = 0f
        var lastCubic = false
        fun num(): Float = t[i++].toFloat()
        fun isNum(k: Int) = k < t.size && !t[k][0].isLetter()
        while (i < t.size) {
            if (t[i][0].isLetter()) { cmd = t[i][0]; i++ }
            val rel = cmd.isLowerCase()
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
                    p.quadTo(x1, y1, nx, ny); x = nx; y = ny; lastCubic = false
                }
                'Z' -> { p.close(); x = sx; y = sy; lastCubic = false; if (isNum(i)) cmd = 'L' else continue }
                else -> i++
            }
        }
        return p
    }
}
