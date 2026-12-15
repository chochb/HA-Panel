package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject

/**
 * Zustandsregeln der M3-Karten (shared/state-rules.ts): {value|regex|above|below} plus icon/color/label, erste passende
 * gewinnt, Regel ohne Bedingung fängt den Rest. Für icon_states der Rollladenkarte (m3-cards 2.18, #156).
 */
object M3StateRules {
    fun numeric(raw: String): Double? {
        val t = raw.trim()
        if (!Regex("^-?[\\d.,]+$").matches(t)) return null
        return t.replace(",", ".").let { s -> Regex("^-?\\d*\\.?\\d+").find(s)?.value?.toDoubleOrNull() }
    }

    fun matches(rule: JSONObject, raw: String, num: Double?): Boolean {
        if (rule.has("value") && !rule.isNull("value")) return raw.equals(rule.opt("value").toString(), ignoreCase = true)
        if (rule.has("regex") && !rule.isNull("regex")) return try { Regex(rule.optString("regex")).containsMatchIn(raw) } catch (_: Exception) { false }
        if (rule.has("above") && !rule.isNull("above")) return num != null && num > rule.optDouble("above")
        if (rule.has("below") && !rule.isNull("below")) return num != null && num < rule.optDouble("below")
        return true
    }

    fun find(rules: JSONArray?, raw: String): JSONObject? {
        if (rules == null) return null
        val n = numeric(raw)
        for (i in 0 until rules.length()) { val r = rules.optJSONObject(i) ?: continue; if (matches(r, raw, n)) return r }
        return null
    }
}
