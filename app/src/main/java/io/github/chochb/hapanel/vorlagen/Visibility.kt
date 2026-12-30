package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** Sichtbarkeitsbedingungen von Karten/Badges (Dashboard-Form). Unbekannte Bedingungen gelten als erfuellt. */
object Visibility {
    fun eval(conds: JSONArray?, p: StateSource, defEntity: String?, now: Calendar = Calendar.getInstance()): Boolean {
        if (conds == null) return true
        for (i in 0 until conds.length()) {
            val c = conds.optJSONObject(i) ?: continue
            if (!one(c, p, defEntity, now)) return false
        }
        return true
    }

    private fun entityOf(c: JSONObject, def: String?): String? =
        c.optString("entity").ifEmpty { c.optString("entity_id") }.ifEmpty { def ?: "" }.ifEmpty { null }

    private fun matches(v: String, spec: Any?): Boolean = when (spec) {
        is JSONArray -> (0 until spec.length()).any { spec.optString(it) == v }
        null -> false
        else -> spec.toString() == v
    }

    private fun one(c: JSONObject, p: StateSource, def: String?, now: Calendar): Boolean = when (
        c.optString("condition").ifEmpty { if (c.has("entity") || c.has("entity_id")) "state" else "" }
    ) {
        "state" -> {
            val st = entityOf(c, def)?.let { p.state(it) }
            // wie checkStateCondition (HA): fehlende Entität gilt als „unavailable“
            val v = st?.let { if (c.has("attribute")) it.attrs.optString(c.getString("attribute")) else it.state } ?: "unavailable"
            when {
                c.has("state") -> matches(v, c.opt("state"))
                c.has("state_not") -> !matches(v, c.opt("state_not"))
                else -> true
            }
        }
        "numeric_state" -> {
            val st = entityOf(c, def)?.let { p.state(it) }
            val n = st?.let {
                if (c.has("attribute")) it.attrs.optDouble(c.getString("attribute"), Double.NaN) else it.state.toDoubleOrNull() ?: Double.NaN
            } ?: Double.NaN
            !n.isNaN() &&
                (!c.has("above") || n > c.optDouble("above")) &&
                (!c.has("below") || n < c.optDouble("below"))
        }
        "or" -> c.optJSONArray("conditions")?.let { a -> (0 until a.length()).any { a.optJSONObject(it)?.let { o -> one(o, p, def, now) } == true } } ?: true
        "and" -> eval(c.optJSONArray("conditions"), p, def, now)
        "not" -> c.optJSONArray("conditions")?.let { a -> (0 until a.length()).none { a.optJSONObject(it)?.let { o -> one(o, p, def, now) } == true } } ?: true
        "time" -> time(c, now)
        "screen" -> screen(c.optString("media_query"), p.screenWidthDp)
        // wie checkViewColumnsCondition (HA 2026.12): Spaltenzahl der Ansicht, ohne Wert erfüllt
        "view_columns" -> p.viewColumns?.let { n -> (!c.has("min") || n >= c.optInt("min")) && (!c.has("max") || n <= c.optInt("max")) } ?: true
        "user" -> p.userId?.let { uid -> c.optJSONArray("users")?.let { u -> (0 until u.length()).any { u.optString(it) == uid } } ?: true } ?: true
        else -> true
    }

    private fun secs(s: String): Int? {
        val parts = s.split(":").map { it.toIntOrNull() ?: return null }
        return parts.getOrElse(0) { 0 } * 3600 + parts.getOrElse(1) { 0 } * 60 + parts.getOrElse(2) { 0 }
    }

    private val WD = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")

    private fun time(c: JSONObject, cal: Calendar): Boolean {
        val now = cal.get(Calendar.HOUR_OF_DAY) * 3600 + cal.get(Calendar.MINUTE) * 60 + cal.get(Calendar.SECOND)
        c.optJSONArray("weekdays")?.let { w ->
            val today = WD[cal.get(Calendar.DAY_OF_WEEK) - 1]
            if ((0 until w.length()).none { w.optString(it) == today }) return false
        }
        val a = c.optString("after").takeIf { it.isNotEmpty() }?.let { secs(it) }
        val b = c.optString("before").takeIf { it.isNotEmpty() }?.let { secs(it) }
        return when {
            a != null && b != null -> if (a <= b) now in a until b else now >= a || now < b
            a != null -> now >= a
            b != null -> now < b
            else -> true
        }
    }

    private fun screen(q: String, w: Int): Boolean {
        if (q.isEmpty()) return true
        val min = Regex("min-width:\\s*(\\d+)").find(q)?.groupValues?.get(1)?.toIntOrNull()
        val max = Regex("max-width:\\s*(\\d+)").find(q)?.groupValues?.get(1)?.toIntOrNull()
        return (min == null || w >= min) && (max == null || w <= max)
    }

    /** Alle Entitaeten einer Konfiguration (rekursiv), fuer das Abo. */
    fun collectEntities(o: Any?, out: MutableSet<String>) {
        when (o) {
            is JSONObject -> {
                // Karte mit show_all/geo_location_sources: Personen, Tracker, Zonen bzw. geo_location aus dem Register
                // home-summary: Bereichsentitäten der Zusammenfassung (Filter in HomeSummaryCardType)
                if (o.optString("type") == "home-summary") out += HomeSummaryCardType.ids(o.optString("summary"))
                when (o.optString("type")) {
                    "custom:m3-room-card" -> out += M3RoomCard.watched(o)
                    // m3-plant-card (2.20): Ventile je Pflanze/Bereich, Klima der Bereiche (gruppiert)
                    "custom:m3-plant-card" -> out += M3PlantCard.watched(o)
                    "custom:clock-weather-card", "custom:m3-weather-card", "custom:weather-forecast-card" -> out += "sun.sun"
                    // compass-card: Sensoren stehen unter „sensor“ (auch in dynamic_style); horizon-card: zone.home als Standort-Ersatz
                    "custom:compass-card" -> out += CompassCard.watched(o)
                    "custom:horizon-card" -> out += HorizonCard.watched(o)
                    // xiaomi-vacuum-map-card: Sauger, Kartenkamera, Kalibrier- und Bedingungsentitäten aller Presets
                    "custom:xiaomi-vacuum-map-card" -> out += XiaomiVacuumMapCard.watched(o)
                    // power-flow-card-plus: entity als {consumption, production}, mehrere mit „|“, state_of_charge, entity_generator
                    "custom:power-flow-card-plus" -> out += PowerFlow.watched(o)
                    "custom:m3-solar-battery-card" -> {
                        for (k in listOf("soc", "reserve", "charge_limit", "battery_power", "charge_power", "discharge_power", "output_power", "solar_power", "mode"))
                            (o.opt(k) as? String)?.takeIf { it.contains('.') && !it.contains(' ') }?.let { out += it }
                        o.optJSONArray("batteries")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.optString("soc")?.takeIf { it.contains('.') }?.let { out += it } }
                    }
                    "custom:m3-openings-card", "custom:m3-alarm-card", "custom:m3-lock-card" -> {
                        for (k in listOf("outdoor_temperature", "battery")) (o.opt(k) as? String)?.takeIf { it.contains('.') && !it.contains(' ') }?.let { out += it }
                        o.optJSONArray("sensors")?.let { a -> for (i in 0 until a.length()) (a.opt(i) as? String)?.takeIf { it.contains('.') }?.let { out += it } }
                        o.optJSONArray("entities")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.optString("battery")?.takeIf { it.contains('.') }?.let { out += it } }
                    }
                    "custom:m3-tariff-card" -> {
                        for (k in listOf("active_tariff", "active_until")) (o.opt(k) as? String)?.takeIf { it.contains('.') }?.let { out += it }
                        o.optJSONArray("tariffs")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { t ->
                            for (k in listOf("energy", "price", "cost")) (t.opt(k) as? String)?.takeIf { it.contains('.') && !it.contains(' ') }?.let { out += it } } }
                    }
                }
                if (o.optString("type") == "map") {
                    if (o.optBoolean("show_all")) { out += Registry.idsIn(setOf("person", "device_tracker", "zone")); out += "zone.home" }
                    if (o.has("geo_location_sources")) out += Registry.idsIn(setOf("geo_location"))
                }
                for (k in o.keys()) {
                val v = o.opt(k)
                if ((k == "entity" || k == "entity_id" || k.endsWith("_entity") || k == "source_player") && v is String && v.contains('.') && !v.contains(' ')) {
                    // „a.b|c.d“ (power-flow-card-plus): einzeln, ungültige IDs nie ins Abo
                    for (id in v.split('|')) id.trim().takeIf { EntityIds.valid(it) }?.let { out += it }
                }
                else if ((k == "entity_id" || k == "entities" || k == "players" || k.endsWith("_entities")) && v is JSONArray) {
                    for (i in 0 until v.length()) {
                        val e = v.opt(i)
                        if (e is String && e.contains('.')) { if (EntityIds.valid(e)) out += e } else collectEntities(e, out)
                    }
                } else collectEntities(v, out)
                }
            }
            is JSONArray -> for (i in 0 until o.length()) collectEntities(o.opt(i), out)
        }
    }
}
