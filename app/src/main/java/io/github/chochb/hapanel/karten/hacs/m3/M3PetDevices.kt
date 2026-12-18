package io.github.chochb.hapanel

import org.json.JSONObject

/**
 * Geräte der m3-pet-card (m3-cards 2.19, shared/pet-devices.ts), ohne Android (testbar): Futterautomat, Katzenklo,
 * Trinkbrunnen. Die Entitäten des gewählten Geräts (devices[].device, dazu entities, ohne exclude und ausgeblendete)
 * werden nach Art sortiert: Kamera, Status, aktive Störungen, Füllstände in %, Tageszahlen, Tasten.
 */
object M3PetDevices {
    class St(val state: String, val attrs: JSONObject)

    /** entity_category: "config" / "diagnostic" / null. */
    class Entry(val deviceId: String?, val category: String?, val hidden: Boolean)

    class Action(val entity: String, val kind: String, val options: List<String> = emptyList())

    class Plan(val kind: String, val entities: List<String>, var camera: String? = null, var status: String? = null,
               val problems: MutableList<String> = ArrayList(), val levels: MutableList<String> = ArrayList(),
               var stats: List<String> = emptyList(), val actions: MutableList<Action> = ArrayList(), var battery: String? = null)

    val KINDS = setOf("feeder", "litter_box", "fountain", "other")
    val DEVICE_ICON = mapOf("feeder" to "mdi:bowl-mix-outline", "litter_box" to "mdi:toilet", "fountain" to "mdi:fountain", "other" to "mdi:devices")

    private val NO_ERROR = setOf("", "none", "no_error", "noerror", "ok", "normal", "0", "false", "off", "unknown", "unavailable")
    private val PROBLEM_WORDS = Regex("(error|fault|full|lack|empty|jam|block|stuck|low|missing|abnormal|warn)", RegexOption.IGNORE_CASE)
    private val FEED_WORDS = Regex("(feed|dispense|snack|portion|futter)", RegexOption.IGNORE_CASE)
    private val CLEAN_WORDS = Regex("(clean|cycle|scoop|empty_drawer)", RegexOption.IGNORE_CASE)
    private val SKIP_BUTTON = Regex("(cancel|reset|restart|reboot|identify|calibrat|ota|update|pair)", RegexOption.IGNORE_CASE)

    private fun str(o: JSONObject, k: String): String? = (o.opt(k) as? String)?.takeIf { it.isNotEmpty() }
    private fun objectId(id: String) = id.substring(id.indexOf('.') + 1)
    private fun strs(o: JSONObject, k: String): List<String>? = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String } }

    /** Die Art aus den Entitäten, wenn die Konfiguration sie nicht nennt. */
    fun guessKind(ids: List<String>): String {
        fun has(re: Regex) = ids.any { re.containsMatchIn(objectId(it)) }
        if (ids.any { it.startsWith("vacuum.") } || has(Regex("(litter|waste|purobot|toilet|scoop|pura_?max)", RegexOption.IGNORE_CASE))) return "litter_box"
        if (has(Regex("(feed|dispens|food|bowl)", RegexOption.IGNORE_CASE))) return "feeder"
        if (has(Regex("(fountain|water|pump|filter)", RegexOption.IGNORE_CASE))) return "fountain"
        return "other"
    }

    /** Die Entitäten des Geräts: registrierte, dazu entities, ohne exclude und ausgeblendete; nur solche mit Zustand. */
    fun deviceEntities(cfg: JSONObject, states: (String) -> St?, registry: Map<String, Entry>?): List<String> {
        val out = LinkedHashSet<String>()
        val device = str(cfg, "device")
        if (device != null && registry != null) for ((id, e) in registry) if (e.deviceId == device && !e.hidden && states(id) != null) out += id
        strs(cfg, "entities")?.forEach { if (states(it) != null) out += it }
        strs(cfg, "exclude")?.forEach { out -= it }
        return out.sorted()
    }

    /** Alle Entitäten, die das Gerät betreffen könnten (zum Abonnieren, ohne Zustandsprüfung). */
    fun candidateIds(cfg: JSONObject, registry: Map<String, Entry>?): List<String> {
        val out = LinkedHashSet<String>()
        val device = str(cfg, "device")
        if (device != null && registry != null) for ((id, e) in registry) if (e.deviceId == device && !e.hidden) out += id
        strs(cfg, "entities")?.let { out += it }
        strs(cfg, "exclude")?.forEach { out -= it }
        return out.toList()
    }

    private fun numeric(s: String?) = s != null && s.trim().isNotEmpty() && s.trim().toDoubleOrNull()?.isFinite() == true

    fun plan(cfg: JSONObject, states: (String) -> St?, registry: Map<String, Entry>?): Plan {
        val entities = deviceEntities(cfg, states, registry)
        val plan = Plan(str(cfg, "kind")?.takeIf { it in KINDS } ?: guessKind(entities), entities)
        val ranked = ArrayList<Pair<String, Int>>()
        for (id in entities) {
            val st = states(id) ?: continue
            val domain = id.substringBefore('.')
            val oid = objectId(id)
            val category = registry?.get(id)?.category
            val dc = st.attrs.opt("device_class") as? String
            val unit = st.attrs.opt("unit_of_measurement") as? String
            if (domain == "camera" || domain == "image") {
                if (plan.camera == null || (domain == "camera" && plan.camera!!.startsWith("image."))) plan.camera = id
                continue
            }
            if (domain == "vacuum") { if (plan.status == null) plan.status = id; plan.actions += Action(id, "clean"); continue }
            if (domain == "binary_sensor") {
                if ((dc == "problem" || PROBLEM_WORDS.containsMatchIn(oid)) && st.state == "on") plan.problems += id
                continue
            }
            if (domain == "select" && FEED_WORDS.containsMatchIn(oid)) {
                val options = st.attrs.optJSONArray("options")?.let { a -> (0 until a.length()).mapNotNull { (a.opt(it) as? String)?.takeIf { o -> o.trim().isNotEmpty() } } } ?: emptyList()
                if (options.isNotEmpty()) plan.actions += Action(id, "feed_select", options)
                continue
            }
            if (domain == "button" || domain == "script") {
                if (SKIP_BUTTON.containsMatchIn(oid) || category == "config" || category == "diagnostic") continue
                plan.actions += Action(id, if (FEED_WORDS.containsMatchIn(oid)) "feed_button" else if (CLEAN_WORDS.containsMatchIn(oid)) "clean" else "button")
                continue
            }
            if (domain != "sensor") continue
            if (dc == "battery") { if (plan.battery == null) plan.battery = id; continue }
            if (Regex("(_error|_fault)$").containsMatchIn(oid) || Regex("error_?code|fault_?code").containsMatchIn(oid)) {
                if (st.state.trim().lowercase() !in NO_ERROR) plan.problems += id
                continue
            }
            if (category == "config") continue
            if (plan.status == null && Regex("(^|_)(status|state|work_?state)$").containsMatchIn(oid) &&
                !Regex("(battery|wifi|desiccant|filter|power)").containsMatchIn(oid) && !numeric(st.state)) { plan.status = id; continue }
            if (unit == "%" && dc != "humidity" && dc != "signal_strength" && !Regex("(rssi|signal|wifi)").containsMatchIn(oid)) { plan.levels += id; continue }
            if (!numeric(st.state) || dc == "signal_strength" || Regex("(rssi|signal|wifi|days_remaining)").containsMatchIn(oid)) continue
            val rank = when {
                Regex("(times|used|visits|uses|count)").containsMatchIn(oid) -> 0
                Regex("^.*_dispensed$").containsMatchIn(oid) && !Regex("(planned|manually)").containsMatchIn(oid) -> 1
                Regex("(weight|duration)").containsMatchIn(oid) -> 2
                Regex("(planned|manual)").containsMatchIn(oid) -> 9
                else -> 5
            }
            ranked += id to rank
        }
        plan.stats = strs(cfg, "stats") ?: ranked.sortedWith(compareBy<Pair<String, Int>> { it.second }.thenBy { it.first }).take(2).map { it.first }
        val order = mapOf("feed_select" to 0, "feed_button" to 1, "clean" to 2, "button" to 3)
        val sorted = plan.actions.sortedBy { order[it.kind] ?: 3 }
        plan.actions.clear(); plan.actions += sorted
        return plan
    }

    /** Die Aufgabe, die die Hauptaktion abhakt: feeding beim Futterautomaten, litter beim Katzenklo. */
    fun defaultTickTask(kind: String): String? = when (kind) { "feeder" -> "feeding"; "litter_box" -> "litter"; else -> null }

    /** tick_task: false = keine, Text = diese, sonst nach Art. */
    fun tickTask(cfg: JSONObject, kind: String): String? = when (val v = cfg.opt("tick_task")) { false -> null; is String -> v; else -> defaultTickTask(kind) }

    /** Name ohne den Gerätenamen davor: „Food level“ statt „FRESH ELEMENT SOLO1 Food level“. */
    fun shortName(friendly: String?, deviceName: String?, fallback: String): String {
        val name = (friendly ?: "").trim()
        if (name.isEmpty()) return fallback
        if (deviceName != null && deviceName.isNotEmpty() && name.lowercase().startsWith(deviceName.lowercase()) && name.length > deviceName.length)
            return name.substring(deviceName.length).trim()
        return name
    }
}
