package io.github.chochb.hapanel

import org.json.JSONObject

/**
 * Namen aus den HA-Registern fuer Kartennamen als Objekt (HA 2025.x: name: {type: entity|device|area|text}).
 * Wird nach dem Verbinden einmal geladen; danach baut die App die Seite neu auf.
 */
object Registry {
    private val entityName = HashMap<String, String?>()   // entity_id -> Entitaetsname (null = Hauptentitaet)
    private val entityDevice = HashMap<String, String>()
    private val nextPart = HashMap<String, String>()      // entity_id -> next_name_part (np: device …), HA 2026.10+
    private val entityArea = HashMap<String, String>()
    private val deviceName = HashMap<String, String>()
    private val deviceArea = HashMap<String, String>()
    private val areaName = HashMap<String, String>()
    private val areaInfo = LinkedHashMap<String, JSONObject>()   // area_id -> Eintrag der Bereichsregistry (icon, picture, temperature_entity_id …), in Registry-Reihenfolge (M3 areaOrder)
    private val floorInfo = ArrayList<JSONObject>()           // Etagen in HA-Reihenfolge (floor_id, name, level), ab 3.3.2b3 (M3 Etagenfilter)
    private val serviceDevices = HashSet<String>()           // Geräte mit entry_type service (Dienste)
    private val hidden = HashSet<String>()                  // entity_id ausgeblendet (hb)
    private val category = HashMap<String, Int>()           // entity_id -> entity_category (ec: 0 config, 1 diagnostic)
    private val platform = HashMap<String, String>()      // entity_id -> Integration (pl)
    private val transKey = HashMap<String, String>()      // entity_id -> translation_key (tk)
    private val precision = HashMap<String, Int>()        // entity_id -> Anzeigegenauigkeit (dp)
    private val tr = HashMap<String, String>()            // Übersetzungen (component.….state.…)
    private val entityLabels = HashMap<String, List<String>>()  // entity_id -> Labels (lb), ab 3.1b1 (M3 Label-Filter)
    private val deviceLabels = HashMap<String, List<String>>()  // device_id -> Labels
    @Volatile var loaded = false; private set

    /**
     * Stand der Register als JSON (Sprache, Entitäten, Geräte, Bereiche, Zustandsübersetzungen). Wird in einer Datei
     * gespeichert: Beim Start baut die App sofort damit auf; nach dem Verbinden wird nur neu aufgebaut, wenn sich in HA
     * etwas geändert hat (vorher zwei volle Neuaufbauten je Start, auf dem X2 je ~0,7 s im Hauptthread).
     */
    private var snapshotJson: String? = null
    private const val FILE = "registry.json"

    /** Gespeicherten Stand laden (Hintergrund-Thread beim Start; der Hauptthread wartet über awaitRestore). */
    private val restored = java.util.concurrent.CountDownLatch(1)

    fun restoreAsync(ctx: android.content.Context) {
        val f = java.io.File(ctx.filesDir, FILE)
        Thread({
            try {
                if (f.exists()) {
                    val t0 = android.os.SystemClock.uptimeMillis()
                    val txt = f.readText()
                    val snap = JSONObject(txt)
                    apply(snap, withLanguage = false)  // Sprache setzt der Hauptthread (awaitRestore)
                    pendingLang = snap
                    snapshotJson = txt
                    Perf.log("registry", "restore ms=${android.os.SystemClock.uptimeMillis() - t0}")
                }
            } catch (e: Throwable) { AppLog.add("Register-Zwischenspeicher nicht lesbar: ${e.message}") }
            restored.countDown()
        }, "hapanel-registry").start()
    }

    /** Vor dem ersten Aufbau: auf den gespeicherten Stand warten (höchstens 3 s). */
    @Volatile private var pendingLang: JSONObject? = null

    fun awaitRestore() {
        restored.await(3, java.util.concurrent.TimeUnit.SECONDS)
        pendingLang?.let { pendingLang = null; applyLanguage(it) }
    }

    /**
     * Sprache aus HA ermitteln (Profil des Display-Benutzers, sonst Systemsprache), dann Register und Übersetzungen
     * laden. done(changed): changed = anderer Stand als zuletzt (dann neu aufbauen).
     */
    fun load(c: HaClient, done: (Boolean) -> Unit) {
        val snap = JSONObject()
        c.request(JSONObject().put("type", "frontend/get_user_data").put("key", "language")) { ok, msg ->
            val v = if (ok) msg.optJSONObject("result")?.optJSONObject("value") else null
            snap.put("lang", v ?: JSONObject())
            c.request(JSONObject().put("type", "get_config")) { ok2, m2 ->
                val cfg = if (ok2) m2.optJSONObject("result") else null
                snap.put("config", JSONObject().put("time_zone", cfg?.optString("time_zone").orEmpty()).put("language", cfg?.optString("language").orEmpty())
                    .put("location_name", cfg?.optString("location_name").orEmpty()).put("currency", cfg?.optString("currency").orEmpty())
                    .put("version", cfg?.optString("version").orEmpty())
                    .put("latitude", cfg?.opt("latitude") ?: JSONObject.NULL).put("longitude", cfg?.opt("longitude") ?: JSONObject.NULL)
                    .put("elevation", cfg?.opt("elevation") ?: JSONObject.NULL))
                // Sprache sofort setzen: die Übersetzungen werden in dieser Sprache geholt
                applyLanguage(snap)
                loadAll(c, snap, done)
            }
        }
    }

    private fun loadAll(c: HaClient, snap: JSONObject, done: (Boolean) -> Unit) {
        val trs = JSONObject()
        var pending = 5
        fun step() {
            if (--pending != 0) return
            snap.put("tr", trs)
            val txt = snap.toString()
            val changed = txt != snapshotJson
            if (changed) {
                apply(snap)
                snapshotJson = txt
                appCtx?.let { ctx -> Thread({ try { java.io.File(ctx.filesDir, FILE).writeText(txt) } catch (_: Throwable) {} }, "hapanel-registry-save").start() }
            }
            loaded = true
            AppLog.add("Register: ${if (changed) "geändert" else "unverändert"} (${trs.length()} Zustandsübersetzungen)")
            done(changed)
        }
        c.request(JSONObject().put("type", "config/entity_registry/list_for_display")) { ok, msg ->
            val ents = if (ok) msg.optJSONObject("result")?.optJSONArray("entities") else null
            snap.put("entities", ents ?: org.json.JSONArray())
            // Zustandsübersetzungen der beteiligten Integrationen (wie HA formatEntityState)
            val pls = java.util.TreeSet<String>()
            ents?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.optString("pl")?.takeIf { it.isNotEmpty() }?.let { pls += it } }
            pending++
            c.request(JSONObject().put("type", "frontend/get_translations").put("language", I18n.lang).put("category", "entity")
                .put("integration", org.json.JSONArray(pls.toList()))) { ok2, m2 -> if (ok2) addTr(m2, trs); step() }
            step()
        }
        c.request(JSONObject().put("type", "frontend/get_translations").put("language", I18n.lang).put("category", "entity_component")) { ok, msg ->
            if (ok) addTr(msg, trs)
            step()
        }
        c.request(JSONObject().put("type", "config/device_registry/list")) { ok, msg ->
            snap.put("devices", (if (ok) msg.optJSONArray("result") else null)?.let { slimDevices(it) } ?: org.json.JSONArray())
            step()
        }
        c.request(JSONObject().put("type", "config/area_registry/list")) { ok, msg ->
            snap.put("areas", (if (ok) msg.optJSONArray("result") else null) ?: org.json.JSONArray())
            step()
        }
        c.request(JSONObject().put("type", "config/floor_registry/list")) { ok, msg ->
            val out = org.json.JSONArray()
            (if (ok) msg.optJSONArray("result") else null)?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { fl ->
                out.put(JSONObject().put("floor_id", fl.optString("floor_id")).put("name", fl.optString("name")).put("level", fl.opt("level") ?: JSONObject.NULL)) } }
            snap.put("floors", out)
            step()
        }
    }

    @Volatile private var appCtx: android.content.Context? = null
    fun init(ctx: android.content.Context) { appCtx = ctx.applicationContext }

    /** Geräte nur mit den genutzten Feldern speichern (Liste enthält sonst viel Unveränderliches/Wechselndes). */
    private fun slimDevices(a: org.json.JSONArray): org.json.JSONArray {
        val out = org.json.JSONArray()
        for (i in 0 until a.length()) {
            val d = a.optJSONObject(i) ?: continue
            out.put(JSONObject().put("id", d.optString("id")).put("name", d.optString("name"))
                .put("name_by_user", d.optString("name_by_user")).put("area_id", d.optString("area_id"))
                .apply { if (d.optString("entry_type") == "service") put("svc", true)
                    d.optJSONArray("labels")?.takeIf { it.length() > 0 }?.let { put("labels", it) } })
        }
        return out
    }

    private fun addTr(msg: JSONObject, into: JSONObject) {
        val r = msg.optJSONObject("result")?.optJSONObject("resources") ?: return
        val it = r.keys()
        while (it.hasNext()) { val k = it.next(); if (k.contains(".state.")) into.put(k, r.optString(k)) }
    }

    private fun applyLanguage(snap: JSONObject) {
        val v = snap.optJSONObject("lang") ?: JSONObject()
        val cfg = snap.optJSONObject("config") ?: JSONObject()
        I18n.timeFormat = v.optString("time_format").ifEmpty { "language" }
        I18n.timeZoneMode = v.optString("time_zone").ifEmpty { "local" }
        I18n.serverTimeZone = cfg.optString("time_zone").ifEmpty { null }
        HaTime.applyProfile(v)
        HaTime.haVersion = cfg.optString("version")
        locationName = cfg.optString("location_name").ifEmpty { null }; currency = cfg.optString("currency").ifEmpty { null }
        latitude = cfg.optDouble("latitude", Double.NaN).takeUnless { it.isNaN() }
        longitude = cfg.optDouble("longitude", Double.NaN).takeUnless { it.isNaN() }
        elevation = cfg.optDouble("elevation", Double.NaN).takeUnless { it.isNaN() }
        I18n.setLanguage(v.optString("language").ifEmpty { cfg.optString("language") })
    }

    /** Stand übernehmen (Start: aus der Datei; nach dem Laden: nur bei Änderung). */
    @Synchronized
    private fun apply(snap: JSONObject, withLanguage: Boolean = true) {
        if (withLanguage) applyLanguage(snap)
        entityName.clear(); entityDevice.clear(); nextPart.clear(); entityArea.clear(); platform.clear(); transKey.clear()
        precision.clear(); hidden.clear(); category.clear(); deviceName.clear(); deviceArea.clear(); serviceDevices.clear()
        areaName.clear(); areaInfo.clear(); floorInfo.clear(); tr.clear(); entityLabels.clear(); deviceLabels.clear()
        snap.optJSONArray("entities")?.let { a ->
            for (i in 0 until a.length()) {
                val e = a.optJSONObject(i) ?: continue
                val id = e.optString("ei")
                entityName[id] = if (e.has("en")) e.optString("en") else null
                e.optString("di").takeIf { it.isNotEmpty() }?.let { entityDevice[id] = it }
                e.optString("np").takeIf { it.isNotEmpty() }?.let { nextPart[id] = it }
                e.optString("ai").takeIf { it.isNotEmpty() }?.let { entityArea[id] = it }
                e.optString("pl").takeIf { it.isNotEmpty() }?.let { platform[id] = it }
                e.optString("tk").takeIf { it.isNotEmpty() }?.let { transKey[id] = it }
                if (e.has("dp")) precision[id] = e.optInt("dp")
                if (e.optBoolean("hb")) hidden += id
                if (e.has("ec")) category[id] = e.optInt("ec")
                e.optJSONArray("lb")?.takeIf { it.length() > 0 }?.let { l -> entityLabels[id] = (0 until l.length()).map { l.optString(it) } }
            }
        }
        snap.optJSONArray("devices")?.let { a ->
            for (i in 0 until a.length()) {
                val d = a.optJSONObject(i) ?: continue
                val id = d.optString("id")
                val n = d.optString("name_by_user").takeIf { it.isNotEmpty() && it != "null" } ?: d.optString("name")
                if (n.isNotEmpty() && n != "null") deviceName[id] = n
                d.optString("area_id").takeIf { it.isNotEmpty() && it != "null" }?.let { deviceArea[id] = it }
                if (d.optBoolean("svc")) serviceDevices += id
                d.optJSONArray("labels")?.let { l -> deviceLabels[id] = (0 until l.length()).map { l.optString(it) } }
            }
        }
        snap.optJSONArray("areas")?.let { a ->
            for (i in 0 until a.length()) {
                val ar = a.optJSONObject(i) ?: continue
                areaName[ar.optString("area_id")] = ar.optString("name")
                areaInfo[ar.optString("area_id")] = ar
            }
        }
        snap.optJSONArray("floors")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { floorInfo += it } }
        snap.optJSONObject("tr")?.let { t -> val it = t.keys(); while (it.hasNext()) { val k = it.next(); tr[k] = t.optString(k) } }
        loaded = true
    }

    /** Labels der Entität und ihres Geräts (wie M3 Cards labelFilter, ab 3.1b1). */
    @Synchronized
    fun labelsOf(entityId: String): Set<String> {
        val out = HashSet<String>()
        entityLabels[entityId]?.let { out += it }
        entityDevice[entityId]?.let { d -> deviceLabels[d]?.let { out += it } }
        return out
    }

    /**
     * Übersetzter Zustand wie HA: zuerst die Entität selbst (Integration + translation_key),
     * dann die Domäne nach Geräteklasse bzw. allgemein. null = keine Übersetzung bekannt.
     */
    fun translateState(id: String, state: String, deviceClass: String): String? {
        val d = Ha.domain(id)
        val pl = platform[id]; val tk = transKey[id]
        if (pl != null && tk != null) tr["component.$pl.entity.$d.$tk.state.$state"]?.let { return it }
        if (deviceClass.isNotEmpty()) tr["component.$d.entity_component.$deviceClass.state.$state"]?.let { return it }
        return tr["component.$d.entity_component._.state.$state"]
    }

    /** Übersetzter Attributwert (z. B. preset_mode, hvac_action) wie HA; null = keine Übersetzung bekannt. */
    fun translateAttr(id: String, attr: String, value: String): String? {
        val d = Ha.domain(id)
        val pl = platform[id]; val tk = transKey[id]
        if (pl != null && tk != null) tr["component.$pl.entity.$d.$tk.state_attributes.$attr.state.$value"]?.let { return it }
        return tr["component.$d.entity_component._.state_attributes.$attr.state.$value"]
    }

    /** Anzeigegenauigkeit aus dem Entitätsregister (Nutzer- oder vorgeschlagene), sonst null. */
    fun precision(id: String): Int? = precision[id]
    fun platformOf(id: String): String? = platform[id]
    /** Alle Register-Entitäten dieser Bereiche (Karte show_all/geo_location_sources); ohne YAML-Entitäten wie zone.home. */
    @Synchronized fun idsIn(domains: Set<String>): List<String> = entityName.keys.filter { it.substringBefore('.') in domains }

    fun device(id: String) = entityDevice[id]?.let { deviceName[it] }
    fun deviceOf(id: String): String? = entityDevice[id]
    /** Gerät -> Entitäten (m3-availability-card). */
    @Synchronized fun deviceEntities(): Map<String, List<String>> = entityDevice.entries.groupBy({ it.value }, { it.key })
    fun deviceName(deviceId: String): String? = deviceName[deviceId]
    fun isServiceDevice(deviceId: String) = deviceId in serviceDevices
    fun deviceAreaName(deviceId: String): String? = deviceArea[deviceId]?.let { areaName[it] }
    fun area(id: String) = areaIdOf(id)?.let { areaName[it] }

    /** Bereich einer Entität: eigener, sonst der ihres Geräts (HA). */
    fun areaIdOf(id: String): String? = entityArea[id] ?: entityDevice[id]?.let { deviceArea[it] }
    fun areaName(areaId: String): String? = areaName[areaId]
    /** Alle Entitäten des Registers in diesem Bereich (eigener oder Gerätebereich), auch ohne Abo. */
    @Synchronized fun entitiesInArea(areaId: String): List<String> = entityName.keys.filter { areaIdOf(it) == areaId }
    fun areaEntry(areaId: String): JSONObject? = areaInfo[areaId]
    @Synchronized fun areaEntries(): List<JSONObject> = areaInfo.values.toList()
    @Synchronized fun areaIds(): List<String> = areaInfo.keys.toList()
    /** Etage eines Bereichs (floor_id der Bereichsregistry), null ohne Etage. */
    fun floorOf(areaId: String?): String? = areaId?.let { areaInfo[it] }?.optString("floor_id")?.takeIf { it.isNotEmpty() && it != "null" }
    /** Etagen in HA-Reihenfolge (Liste der Etagenregistry). */
    @Synchronized fun floorEntries(): List<JSONObject> = floorInfo.toList()
    /** get_config: location_name und currency (für Energiekarten). */
    @Volatile private var locationName: String? = null
    @Volatile var currency: String? = null; private set
    /** get_config: Standort von HA (ab 3.4.8b1 für custom:horizon-card); null = noch nicht geladen. */
    @Volatile var latitude: Double? = null; private set
    @Volatile var longitude: Double? = null; private set
    @Volatile var elevation: Double? = null; private set
    fun locationName(): String? = locationName
    /** location_name nachladen, falls der Registerstand noch keinen hat (älterer gespeicherter Stand). */
    fun ensureConfig(c: HaClient, done: () -> Unit) {
        if (locationName != null) { done(); return }
        c.request(JSONObject().put("type", "get_config")) { ok, m ->
            if (ok) m.optJSONObject("result")?.let { locationName = it.optString("location_name").ifEmpty { null }; currency = it.optString("currency").ifEmpty { null } }
            done()
        }
    }
    /** Name wie computeEntityName ohne Zustand: Gerät + Entitätsname (null = nur Gerät); unbekannt → null. */
    @Synchronized fun registryName(id: String): String? {
        if (!entityName.containsKey(id)) return null
        val dev = device(id); val en = entityName[id]
        return listOfNotNull(dev, en?.takeIf { dev == null || !it.startsWith(dev) }).joinToString(" ").ifEmpty { null }
    }
    /**
     * Standardname ohne name in der Karte wie HA computeEntityNameDisplay (Frontend ab 2026.10): führt das Register
     * next_name_part "device", steht der Gerätename vor dem Entitätsnamen, auch wenn friendly_name ihn nicht enthält
     * (z. B. Template-Entität einem Gerät zugeordnet). null = friendly_name bleibt.
     */
    @Synchronized fun defaultName(id: String, friendly: String?): String? =
        if (!loaded) null else composeDefault(nextPart[id], device(id), entityName[id], friendly)

    /** Reine Regel zu defaultName (testbar): nur ergänzen, wo HA anders zeigt als friendly_name. */
    internal fun composeDefault(np: String?, dev: String?, en: String?, friendly: String?): String? {
        if (np != "device") return null
        val d = dev?.trim()?.ifEmpty { null } ?: return null
        val e = en?.trim()?.ifEmpty { null } ?: return null
        if (e.startsWith(d) || friendly?.startsWith(d) == true) return null
        return "$d $e"
    }
    /** HA computeEntityNameParts (ohne Elterngerät): eigener Entitätsname ohne Gerätepräfix, Gerät, Bereich. */
    @Synchronized fun nameParts(id: String): Triple<String?, String?, String?> {
        val dev = device(id)
        val en = entityName[id]?.let { n -> if (dev != null && n.startsWith(dev) && n != dev) n.removePrefix(dev).trim() else if (n == dev) null else n }?.ifEmpty { null }
        return Triple(en, dev, area(id))
    }
    fun isHidden(id: String) = id in hidden
    /** entity_category: null = keine (Steuer-/Messentität), sonst config/diagnostic. */
    fun categoryOf(id: String): Int? = category[id]

    /** HA formatEntityName fuer einen Teil {type: ...}; null = nichts beitragen. */
    fun part(o: JSONObject, id: String, friendly: String): String? = when (o.optString("type")) {
        "text" -> o.optString("text").ifEmpty { null }
        "entity" -> if (!loaded) friendly else entityName[id]?.takeIf { it.isNotEmpty() }
            ?: if (entityName.containsKey(id)) device(id) ?: friendly else friendly
        "device" -> device(id)
        "area" -> area(id)
        else -> null
    }
}
