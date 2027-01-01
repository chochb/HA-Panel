package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Rechenkern von custom:xiaomi-vacuum-map-card (PiotrMachowski/lovelace-xiaomi-vacuum-map-card v2.x, MIT, ab 3.4.8b4, HA-Panel#99),
 * ohne Android, damit er sich prüfen lässt: Plattform-Vorlagen (assets/xvmc-platforms.json, aus den platform_templates des Originals),
 * Kartenmodi wie MapMode, Kalibrierung wie CoordinatesConverter (3 Punkte affin, 4 Punkte perspektivisch),
 * Platzhalter `[[…]]` wie getFilledTemplate/getReplacedValue, Raumauswahl wie _getSelection (ROOM), Bedingungen wie isConditionMet.
 */
internal object Xvmc {
    const val DEFAULT_PLATFORM = "Xiaomi Miio"
    private const val JSONIFY = "|[[jsonify]]"
    const val JSONIFY_JINJA = "|[[jsonify_jinja]]"
    private val PREDEFINED = setOf("MANUAL_POINT", "PREDEFINED_RECTANGLE", "ROOM", "PREDEFINED_POINT")

    /** Nachgebaute Auswahlarten: Stufe 1 Räume, ab 3.4.10b3 (#99, Stufe 2) Zonen und Punkte (frei und vordefiniert). Pfad fehlt noch. */
    val SUPPORTED = setOf("ROOM", "MANUAL_RECTANGLE", "MANUAL_POINT", "PREDEFINED_RECTANGLE", "PREDEFINED_POINT")

    fun platformName(p: String?): String = if (p.isNullOrEmpty() || p == "default") DEFAULT_PLATFORM else p

    fun platform(all: JSONObject, name: String?): JSONObject =
        all.optJSONObject(platformName(name)) ?: all.optJSONObject(DEFAULT_PLATFORM) ?: JSONObject()

    private fun str(o: JSONObject, k: String): String? = if (o.has(k) && !o.isNull(k)) o.opt(k)?.toString()?.ifEmpty { null } else null
    private fun int(o: JSONObject, k: String): Int? = if (o.has(k) && !o.isNull(k)) o.optInt(k, 0).takeIf { it != 0 } else null
    private fun dbl(o: JSONObject, k: String): Double? = if (o.has(k) && !o.isNull(k)) o.optDouble(k).takeIf { !it.isNaN() } else null
    private fun bool(o: JSONObject, k: String): Boolean? = if (o.has(k) && !o.isNull(k)) o.optBoolean(k) else null

    class Mode(
        val name: String, val icon: String, val selection: String, val idType: String?, val maxSelections: Int,
        val repeatsType: String, val maxRepeats: Int, val schema: JSONObject?, val predefined: JSONArray,
        val variables: JSONObject, val runImmediately: Boolean,
        val rounding: Boolean = true, val metersDivider: Double = 1000.0,
    ) {
        val supported get() = selection in SUPPORTED
    }

    /** Modi eines Presets wie _getModes: ohne map_modes (oder Setup-Plattform) die default_templates der Plattform. */
    fun modes(preset: JSONObject, all: JSONObject, tr: (String) -> String): List<Mode> {
        val pf = platformName(str(preset, "vacuum_platform"))
        val tpl = platform(all, pf).optJSONObject("map_modes") ?: JSONObject()
        val list = preset.optJSONArray("map_modes")
        val cfgs = if (list == null || pf.startsWith("Setup")) {
            val d = tpl.optJSONArray("default_templates") ?: JSONArray()
            (0 until d.length()).map { JSONObject().put("template", d.optString(it)) }
        } else (0 until list.length()).map { list.optJSONObject(it) ?: JSONObject() }
        val templates = tpl.optJSONObject("templates") ?: JSONObject()
        return cfgs.map { mode(it, str(it, "template")?.let { t -> templates.optJSONObject(t) }, tr) }
    }

    fun mode(c: JSONObject, t: JSONObject?, tr: (String) -> String): Mode {
        val tt = t ?: JSONObject()
        val sel = str(c, "selection_type") ?: str(tt, "selection_type") ?: "PREDEFINED_POINT"
        val run = (bool(c, "run_immediately") ?: bool(tt, "run_immediately") ?: false) && sel in PREDEFINED
        return Mode(
            name = str(c, "name") ?: str(tt, "name")?.let(tr) ?: tr("map_mode.invalid"),
            icon = str(c, "icon") ?: str(tt, "icon") ?: "mdi:help",
            selection = sel,
            idType = str(c, "id_type") ?: str(tt, "id_type"),
            maxSelections = int(c, "max_selections") ?: int(tt, "max_selections") ?: 999,
            repeatsType = str(c, "repeats_type") ?: str(tt, "repeats_type") ?: "NONE",
            maxRepeats = int(c, "max_repeats") ?: int(tt, "max_repeats") ?: 1,
            schema = c.optJSONObject("service_call_schema") ?: tt.optJSONObject("service_call_schema"),
            predefined = c.optJSONArray("predefined_selections") ?: JSONArray(),
            variables = c.optJSONObject("variables") ?: JSONObject(),
            runImmediately = run,
            rounding = bool(c, "coordinates_rounding") ?: bool(tt, "coordinates_rounding") ?: true,
            metersDivider = dbl(c, "coordinates_to_meters_divider") ?: dbl(tt, "coordinates_to_meters_divider") ?: 1000.0,
        )
    }

    // --- Kalibrierung ------------------------------------------------------------------------------------------------

    /** Kalibrierpunkte wie _getCalibration; null = keine (Warnung „Ungültige Kalibrierung“). */
    fun calibrationPoints(preset: JSONObject, all: JSONObject, st: (String) -> EntityState?): JSONArray? {
        val cs = preset.optJSONObject("calibration_source") ?: JSONObject()
        if (cs.optBoolean("identity")) return JSONArray("""[{"map":{"x":0,"y":0},"vacuum":{"x":0,"y":0}},{"map":{"x":1,"y":0},"vacuum":{"x":1,"y":0}},{"map":{"x":0,"y":1},"vacuum":{"x":0,"y":1}}]""")
        cs.optJSONArray("calibration_points")?.let { if (it.length() == 3 || it.length() == 4) return it }
        val ent = str(cs, "entity")
        val attr = str(cs, "attribute")
        if (ent != null && attr == null) return try { JSONArray(st(ent)?.state ?: return null) } catch (e: Exception) { null }
        if (ent != null) return asArray(st(ent)?.attrs?.opt(attr!!))
        if (cs.optBoolean("camera")) return asArray(st(str(preset.optJSONObject("map_source") ?: JSONObject(), "camera") ?: return null)?.attrs?.opt("calibration_points"))
        str(cs, "platform")?.let { return platform(all, it).optJSONArray("calibration_points") }
        return all.optJSONObject(platformName(str(preset, "vacuum_platform")))?.optJSONArray("calibration_points")
    }

    private fun asArray(v: Any?): JSONArray? = when (v) {
        is JSONArray -> v
        is String -> try { JSONArray(v) } catch (e: Exception) { null }
        else -> null
    }

    /** Umrechnung Karte ↔ Sauger; 3 Punkte affin (fromTriangles), 4 Punkte perspektivisch (change-perspective). */
    class Converter(private val toMap: DoubleArray, private val toVac: DoubleArray) {
        fun vacuumToMap(x: Double, y: Double) = apply(toMap, x, y)
        fun mapToVacuum(x: Double, y: Double) = apply(toVac, x, y)
        private fun apply(m: DoubleArray, x: Double, y: Double): DoubleArray {
            val w = m[6] * x + m[7] * y + m[8]
            return doubleArrayOf((m[0] * x + m[1] * y + m[2]) / w, (m[3] * x + m[4] * y + m[5]) / w)
        }

        companion object {
            fun of(points: JSONArray?): Converter? {
                if (points == null || (points.length() != 3 && points.length() != 4)) return null
                val map = ArrayList<DoubleArray>(); val vac = ArrayList<DoubleArray>()
                for (i in 0 until points.length()) {
                    val p = points.optJSONObject(i) ?: return null
                    val m = p.optJSONObject("map") ?: return null
                    val v = p.optJSONObject("vacuum") ?: return null
                    map += doubleArrayOf(m.optDouble("x"), m.optDouble("y")); vac += doubleArrayOf(v.optDouble("x"), v.optDouble("y"))
                }
                if ((map + vac).any { it[0].isNaN() || it[1].isNaN() }) return null
                val a = if (map.size == 3) affine(vac, map) else homography(vac, map)
                val b = if (map.size == 3) affine(map, vac) else homography(map, vac)
                return if (a != null && b != null) Converter(a, b) else null
            }

            /** Affine Abbildung src → dst aus drei Punktpaaren (3×3, letzte Zeile 0 0 1). */
            fun affine(s: List<DoubleArray>, d: List<DoubleArray>): DoubleArray? {
                val r = solve(Array(6) { i ->
                    val p = s[i / 2]
                    if (i % 2 == 0) doubleArrayOf(p[0], p[1], 1.0, 0.0, 0.0, 0.0, d[i / 2][0]) else doubleArrayOf(0.0, 0.0, 0.0, p[0], p[1], 1.0, d[i / 2][1])
                }) ?: return null
                return doubleArrayOf(r[0], r[1], r[2], r[3], r[4], r[5], 0.0, 0.0, 1.0)
            }

            /** Perspektivische Abbildung src → dst aus vier Punktpaaren (h33 = 1). */
            fun homography(s: List<DoubleArray>, d: List<DoubleArray>): DoubleArray? {
                val r = solve(Array(8) { i ->
                    val (x, y) = s[i / 2][0] to s[i / 2][1]
                    val (u, v) = d[i / 2][0] to d[i / 2][1]
                    if (i % 2 == 0) doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u) else doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
                }) ?: return null
                return doubleArrayOf(r[0], r[1], r[2], r[3], r[4], r[5], r[6], r[7], 1.0)
            }

            /** Gauß mit Spaltenpivot; Zeilen = Koeffizienten + rechte Seite. */
            private fun solve(m: Array<DoubleArray>): DoubleArray? {
                val n = m.size
                for (c in 0 until n) {
                    val piv = (c until n).maxByOrNull { kotlin.math.abs(m[it][c]) } ?: return null
                    if (kotlin.math.abs(m[piv][c]) < 1e-12) return null
                    val t = m[c]; m[c] = m[piv]; m[piv] = t
                    for (r in 0 until n) if (r != c) {
                        val f = m[r][c] / m[c][c]
                        if (f != 0.0) for (k in c..n) m[r][k] -= f * m[c][k]
                    }
                }
                return DoubleArray(n) { m[it][n] / m[it][it] }
            }
        }
    }

    // --- Platzhalter und Dienstaufruf -------------------------------------------------------------------------------

    /** Wert wie JS `${v}` (ganze Zahlen ohne „.0“, Listen/Objekte als JSON). */
    fun jsString(v: Any?): String = when (v) {
        null, JSONObject.NULL -> "null"
        is Double -> if (v == Math.floor(v) && !v.isInfinite() && kotlin.math.abs(v) < 1e15) v.toLong().toString() else v.toString()
        is Float -> jsString(v.toDouble())
        else -> v.toString()
    }

    /** getReplacedValue: ganzer Platzhalter behält den Typ, sonst Textersatz; Endung |[[jsonify]] parst als JSON. */
    fun replaced(value: String, vars: Map<String, Any?>): Any? {
        if (value.startsWith("[[") && value.endsWith("]]")) {
            val k = value.substring(2, value.length - 2)
            if (vars.containsKey(k)) return vars[k]
        }
        var out = value
        for ((k, v) in vars) out = out.replace("[[$k]]", jsString(v))
        if (out.endsWith(JSONIFY)) return try { JSONTokener(out.removeSuffix(JSONIFY)).nextValue() } catch (e: Exception) { out }
        return out
    }

    /** getFilledTemplate: Platzhalter in allen Texten eines Objekts/einer Liste ersetzen (Kopie). */
    fun fill(v: Any?, vars: Map<String, Any?>): Any? = when (v) {
        is JSONObject -> JSONObject().also { o -> v.keys().forEach { k -> o.put(k, fill(v.opt(k), vars) ?: JSONObject.NULL) } }
        is JSONArray -> JSONArray().also { a -> for (i in 0 until v.length()) a.put(fill(v.opt(i), vars) ?: JSONObject.NULL) }
        is String -> replaced(v, vars)
        else -> v
    }

    fun toMap(o: JSONObject?): Map<String, Any?> = o?.keys()?.asSequence()?.associateWith { o.opt(it) } ?: emptyMap()

    /** Raum-ID wie adjustRoomId: bei id_type number als Zahl, sonst unverändert. */
    fun roomId(id: Any?, mode: Mode): Any? {
        if (mode.idType != "number") return id
        val d = id?.toString()?.trim()?.toDoubleOrNull() ?: return id
        return if (d == Math.floor(d)) d.toLong() else d
    }

    /** Auswahl für ROOM wie _getSelection: IDs (+ Wiederholungen bei INTERNAL), bei REPEAT n-mal hintereinander. */
    fun roomSelection(ids: List<Any?>, mode: Mode, repeats: Int): JSONArray {
        val base = ids.map { roomId(it, mode) } + if (mode.repeatsType == "INTERNAL" && ids.isNotEmpty()) listOf(repeats) else emptyList()
        val out = if (mode.repeatsType == "REPEAT") (1..repeats).flatMap { base } else base
        return JSONArray().also { a -> out.forEach { a.put(it ?: JSONObject.NULL) } }
    }

    class Call(val domain: String, val service: String, val data: JSONObject?, val target: JSONObject?, val asTemplate: Boolean)

    /** ServiceCallSchema.apply mit Standardvariablen (entity_id, selection, selection_size, selection_unwrapped, repeats, point_x/y). */
    fun serviceCall(mode: Mode, entityId: String, selection: JSONArray, repeats: Int, variables: Map<String, Any?>): Call? {
        val schema = mode.schema ?: return null
        val svc = schema.optString("service").split('.', limit = 2).takeIf { it.size == 2 } ?: return null
        val isPoint = selection.length() == 2 && selection.opt(0) is Number
        val defaults = mapOf(
            "entity_id" to entityId, "selection" to selection, "selection_size" to selection.length(),
            "selection_unwrapped" to selection.toString().replace("[", "").replace("]", "").replace("\"", ""),
            "repeats" to repeats, "point_x" to (if (isPoint) selection.opt(0) else ""), "point_y" to (if (isPoint) selection.opt(1) else ""),
        )
        // Standardvariablen haben Vorrang (getFilledTemplate: frühere Speicher überschreiben spätere)
        val vars = variables + defaults
        return Call(svc[0], svc[1], schema.optJSONObject("service_data")?.let { fill(it, vars) as JSONObject },
            schema.optJSONObject("target")?.let { fill(it, vars) as JSONObject }, schema.optBoolean("evaluate_data_as_template"))
    }

    /** Nach dem Rendern als Vorlage: Texte mit |[[jsonify_jinja]] als JSON übernehmen. */
    fun jsonifyJinja(v: Any?): Any? = when (v) {
        is JSONObject -> JSONObject().also { o -> v.keys().forEach { k -> o.put(k, jsonifyJinja(v.opt(k)) ?: JSONObject.NULL) } }
        is JSONArray -> JSONArray().also { a -> for (i in 0 until v.length()) a.put(jsonifyJinja(v.opt(i)) ?: JSONObject.NULL) }
        is String -> if (v.endsWith(JSONIFY_JINJA)) try { JSONTokener(v.removeSuffix(JSONIFY_JINJA)).nextValue() } catch (e: Exception) { v } else v
        else -> v
    }

    // --- Presets und Bedingungen -------------------------------------------------------------------------------------

    /** isConditionMet: internal_variable oder Entität (Zustand/Attribut), value (==) bzw. value_not (!=). */
    fun conditionMet(c: JSONObject, internal: Map<String, Any?>, st: (String) -> EntityState?): Boolean {
        val iv = str(c, "internal_variable")
        val cur: Any? = when {
            iv != null && internal.containsKey(iv) -> internal[iv]
            str(c, "entity") != null -> st(str(c, "entity")!!)?.let { s -> str(c, "attribute")?.let { s.attrs.opt(it) } ?: s.state }
            else -> ""
        }
        val curS = cur?.let { jsString(it) } ?: ""
        str(c, "value")?.let { return curS == it }
        str(c, "value_not")?.let { return curS != it }
        return false
    }

    fun conditionsMet(o: JSONObject, internal: Map<String, Any?>, st: (String) -> EntityState?): Boolean {
        val cs = o.optJSONArray("conditions") ?: return true
        return (0 until cs.length()).all { conditionMet(cs.optJSONObject(it) ?: JSONObject(), internal, st) }
    }

    /** Alle Presets: Karte selbst + additional_presets. */
    fun presets(cfg: JSONObject): List<JSONObject> {
        val add = cfg.optJSONArray("additional_presets") ?: JSONArray()
        return listOf(cfg) + (0 until add.length()).mapNotNull { add.optJSONObject(it) }
    }

    /** Interne Variablen wie _getInternalVariables: Plattform, dann internal_variables des Presets. */
    fun internalVariables(preset: JSONObject, all: JSONObject): Map<String, Any?> =
        toMap(all.optJSONObject(platformName(str(preset, "vacuum_platform")))?.optJSONObject("internal_variables")) + toMap(preset.optJSONObject("internal_variables"))

    /** Entitäten, deren Änderung die Karte neu zeichnen muss (alle Presets). */
    fun watched(cfg: JSONObject): Set<String> {
        val out = LinkedHashSet<String>()
        for (p in presets(cfg)) {
            str(p, "entity")?.let { out += it }
            p.optJSONObject("map_source")?.let { m -> str(m, "camera")?.let { out += it } }
            p.optJSONObject("calibration_source")?.let { c -> str(c, "entity")?.let { out += it } }
            p.optJSONArray("conditions")?.let { cs -> for (i in 0 until cs.length()) cs.optJSONObject(i)?.let { c -> str(c, "entity")?.let { out += it } } }
        }
        return out
    }

    /**
     * ab 3.4.9b2 (#99): Schlüssel fürs Neuladen des Kamerabilds – Bild-URL plus alle Attribute (wie last_updated bei xvmc).
     * Etagenwechsel ändern bei Dreame nur Bild und Attribute (Räume, Kalibrierung), last_changed bleibt gleich.
     */
    fun imageKey(url: String, attrs: JSONObject): String = url + "|" + attrs.toString().hashCode()

    // --- Stufe 2 (ab 3.4.10b3, #99): Zonen und Punkte ------------------------------------------------------------------

    /** Context.roundMap: mit coordinates_rounding (Standard) ganzzahlig runden. */
    fun round(p: DoubleArray, mode: Mode): DoubleArray = if (mode.rounding) doubleArrayOf(Math.round(p[0]).toDouble(), Math.round(p[1]).toDouble()) else p

    /** Zahl wie in JS-Arrays: ganze Werte als Long (JSON ohne „.0“). */
    private fun num(v: Double): Any = if (v == Math.floor(v) && !v.isInfinite() && kotlin.math.abs(v) < 1e15) v.toLong() else v

    /** ManualRectangle.toVacuum: [min x, min y, max x, max y] (+ Wiederholungen bei INTERNAL). */
    fun zone(r: DoubleArray, repeats: Int?): JSONArray = JSONArray().apply {
        put(num(minOf(r[0], r[2]))); put(num(minOf(r[1], r[3]))); put(num(maxOf(r[0], r[2]))); put(num(maxOf(r[1], r[3])))
        repeats?.let { put(it) }
    }

    /** ManualPoint/PredefinedPoint.toVacuum: [x, y] (+ Wiederholungen bei INTERNAL). */
    fun point(p: DoubleArray, repeats: Int?): JSONArray = JSONArray().apply { put(num(p[0])); put(num(p[1])); repeats?.let { put(it) } }

    private fun internalRepeats(mode: Mode, repeats: Int): Int? = if (mode.repeatsType == "INTERNAL") repeats else null

    /** _getSelection für REPEAT: Auswahl n-mal hintereinander. */
    private fun repeated(items: List<Any?>, mode: Mode, repeats: Int): JSONArray {
        val out = if (mode.repeatsType == "REPEAT") (1..repeats).flatMap { items } else items
        return JSONArray().also { a -> out.forEach { a.put(it ?: JSONObject.NULL) } }
    }

    /** MANUAL_RECTANGLE bzw. PREDEFINED_RECTANGLE: Liste der Zonen. */
    fun zoneSelection(zones: List<DoubleArray>, mode: Mode, repeats: Int): JSONArray =
        repeated(zones.map { zone(it, internalRepeats(mode, repeats)) }, mode, repeats)

    /** MANUAL_POINT bzw. PREDEFINED_POINT: der Punkt selbst ([x, y]), leer ohne Punkt. */
    fun pointSelection(p: DoubleArray?, mode: Mode, repeats: Int): JSONArray {
        if (p == null) return JSONArray()
        val pt = point(p, internalRepeats(mode, repeats))
        return repeated((0 until pt.length()).map { pt.opt(it) }, mode, repeats)
    }

    /** ManualRectangle._getDimensions: „1.2m x 3.4m“; leer bei coordinates_to_meters_divider −1. */
    fun dimensions(r: DoubleArray, mode: Mode, meter: String): String {
        if (mode.metersDivider == -1.0) return ""
        fun f(v: Double) = String.format(java.util.Locale.US, "%.1f", kotlin.math.abs(v) / mode.metersDivider)
        return "${f(r[2] - r[0])}$meter x ${f(r[3] - r[1])}$meter"
    }

    /** Vordefinierte Zone/Punkt: zones bzw. position, Symbol, Beschriftung, Variablen. */
    class Predefined(val zones: List<DoubleArray>, val position: DoubleArray?, val icon: JSONObject?, val label: JSONObject?, val variables: JSONObject, val id: Any?)

    private fun nums(a: JSONArray?, n: Int): DoubleArray? {
        if (a == null || a.length() < n) return null
        val d = DoubleArray(n) { a.optDouble(it) }
        return if (d.any { it.isNaN() }) null else d
    }

    /** Wert „entity“ bzw. „entity.attributes.attr“ (JSON-Text oder Liste), wie getFromEntities. */
    private fun entityValue(ref: String, st: (String) -> EntityState?): JSONArray? {
        val parts = ref.split(".attributes.")
        val s = st(parts[0]) ?: return null
        return asArray(if (parts.size == 2) s.attrs.opt(parts[1]) else s.state)
    }

    /** PREDEFINED_RECTANGLE: zones als Liste, oder Text mit Entität → je Zone ein Eintrag mit Besen in der Mitte. */
    fun predefinedZones(mode: Mode, st: (String) -> EntityState?): List<Predefined> {
        val out = ArrayList<Predefined>()
        val fromEntities = ArrayList<Predefined>()
        for (i in 0 until mode.predefined.length()) {
            val c = mode.predefined.optJSONObject(i) ?: continue
            val z = c.opt("zones")
            if (z is String) {
                val arr = entityValue(z, st) ?: continue
                for (k in 0 until arr.length()) nums(arr.optJSONArray(k), 4)?.let { r ->
                    fromEntities += Predefined(listOf(r), null, JSONObject().put("x", (r[0] + r[2]) / 2).put("y", (r[1] + r[3]) / 2).put("name", "mdi:broom"), null, JSONObject(), null)
                }
            } else if (z is JSONArray) {
                val zs = (0 until z.length()).mapNotNull { nums(z.optJSONArray(it), 4) }
                if (zs.isNotEmpty()) out += Predefined(zs, null, c.optJSONObject("icon"), c.optJSONObject("label"), c.optJSONObject("variables") ?: JSONObject(), c.opt("id"))
            }
        }
        return fromEntities + out
    }

    /** PREDEFINED_POINT: position als [x, y], oder Text mit Entität → je Punkt ein Eintrag; Symbol ohne Angabe mdi:map-marker. */
    fun predefinedPoints(mode: Mode, st: (String) -> EntityState?): List<Predefined> {
        val out = ArrayList<Predefined>()
        val fromEntities = ArrayList<Predefined>()
        fun marker(p: DoubleArray) = JSONObject().put("x", p[0]).put("y", p[1]).put("name", "mdi:map-marker")
        for (i in 0 until mode.predefined.length()) {
            val c = mode.predefined.optJSONObject(i) ?: continue
            val pos = c.opt("position")
            if (pos is String) {
                val arr = entityValue(pos, st) ?: continue
                for (k in 0 until arr.length()) nums(arr.optJSONArray(k), 2)?.let { p -> fromEntities += Predefined(emptyList(), p, marker(p), null, JSONObject(), null) }
            } else nums(pos as? JSONArray, 2)?.let { p ->
                out += Predefined(emptyList(), p, c.optJSONObject("icon") ?: marker(p), c.optJSONObject("label"), c.optJSONObject("variables") ?: JSONObject(), c.opt("id"))
            }
        }
        return fromEntities + out
    }
}
