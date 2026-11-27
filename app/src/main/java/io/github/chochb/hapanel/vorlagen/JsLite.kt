package io.github.chochb.hapanel

/**
 * Einfache JS-Vorlagen nach dem Stil-Standard (js-einfach), ohne JS-Engine:
 * `${LINKS OP RECHTS ? A : B}` mit LINKS = state | entity.state | hass.states['x'].state |
 * hass.states['x'].attributes.y | entity.attributes.y, OP = === == !== != > < >= <=, RECHTS/A/B = Zahl oder Text in Anführungszeichen.
 * Alles andere gilt als js-komplex und ergibt null.
 */
object JsLite {
    private val TPL = Regex("\\$\\{([^{}]*)\\}")
    private val TERN = Regex("^\\s*(.+?)\\s*(===|!==|==|!=|>=|<=|>|<)\\s*(.+?)\\s*\\?\\s*(.+?)\\s*:\\s*(.+?)\\s*$")
    private val HASS = Regex("^hass\\.states\\[['\"]([\\w.]+)['\"]\\]\\.(state|attributes\\.(\\w+))$")
    private val ENT = Regex("^(?:entity\\.)?(state|attributes\\.(\\w+))$")

    /** Text mit `${…}` → ausgewertet; null, wenn eine Vorlage nicht unterstützt ist. */
    fun fill(raw: String, st: EntityState?, p: StateSource): String? {
        if (!raw.contains("\${")) return raw
        var ok = true
        val out = TPL.replace(raw) { m -> eval(m.groupValues[1], st, p) ?: run { ok = false; "" } }
        return if (ok && !out.contains("\${")) out else null
    }

    fun eval(expr: String, st: EntityState?, p: StateSource): String? {
        val m = TERN.find(expr.trim()) ?: return null
        val (l, op, r, a, b) = m.destructured
        val lv = operand(l, st, p) ?: return null
        val rv = lit(r) ?: return null
        val res = cmp(lv, op, rv) ?: return null
        return lit(if (res) a else b)
    }

    private fun operand(t: String, st: EntityState?, p: StateSource): String? {
        HASS.find(t.trim())?.let { m ->
            val s = p.state(m.groupValues[1]) ?: return ""
            return if (m.groupValues[2] == "state") s.state else s.attrs.opt(m.groupValues[3])?.toString() ?: ""
        }
        ENT.find(t.trim())?.let { m ->
            val s = st ?: return ""
            return if (m.groupValues[1] == "state") s.state else s.attrs.opt(m.groupValues[2])?.toString() ?: ""
        }
        return null
    }

    private fun lit(t: String): String? {
        val v = t.trim()
        if (v.length >= 2 && (v[0] == '\'' || v[0] == '"' || v[0] == '`') && v.last() == v[0]) return v.substring(1, v.length - 1)
        return v.toDoubleOrNull()?.let { v } ?: if (v == "true" || v == "false") v else null
    }

    private fun cmp(l: String, op: String, r: String): Boolean? {
        val ln = l.toDoubleOrNull(); val rn = r.toDoubleOrNull()
        return when (op) {
            "===", "==" -> if (ln != null && rn != null) ln == rn else l == r
            "!==", "!=" -> if (ln != null && rn != null) ln != rn else l != r
            else -> { if (ln == null || rn == null) return null
                when (op) { ">" -> ln > rn; "<" -> ln < rn; ">=" -> ln >= rn; else -> ln <= rn } }
        }
    }
}
