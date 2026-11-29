package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject

/**
 * Bilder vorladen (ab 2.13, HP-096): Cover der Mediaplayer und Bilder der Bild-Entitäten (image.*) sowie feste
 * Bildadressen der Bildkarten (picture, picture-entity, picture-elements, picture-glance …) kommen in den
 * Bildspeicher, bevor sie angezeigt werden:
 * - beim Vorladen einer Ansicht (aktuelle und Nachbarn, wie die Daten der Detail-Dialoge),
 * - bei jedem neuen entity_picture einer vorgemerkten Entität (Titelwechsel, neues Bild), auch wenn deren Seite
 *   gerade nicht gezeigt wird.
 * Größen: Cover so groß wie im Detail-Dialog (320 dp) bzw. die halbe Bildschirmbreite der Medienkarte, Bilder
 * höchstens eine Abschnittsbreite (500 dp) – größere Anzeigen laden wie bisher nach.
 */
object ImagePreload {
    private val DOMAINS = setOf("media_player", "image")
    /** Vorgemerkte Entitäten → zuletzt vorgeladene Adresse */
    private val watched = HashMap<String, String?>()
    private const val MAX_WATCHED = 64

    private fun sizeFor(p: Panel, id: String): Int {
        val dm = p.act.resources.displayMetrics
        return if (Ha.domain(id) == "media_player") maxOf(dm.widthPixels / 2, p.act.dpi(320).coerceAtMost(dm.widthPixels - p.act.dpi(48)))
        else p.act.dpi(500).coerceAtMost(dm.widthPixels)
    }

    /** Adresse wie die Karten: Mediaplayer bevorzugt entity_picture_local; nicht bei aus/nicht verfügbar. */
    fun pictureOf(p: Panel, id: String): String? {
        val st = p.state(id) ?: return null
        if (st.state == "unavailable" || (Ha.domain(id) == "media_player" && st.state == "off")) return null
        val a = st.attrs
        return Ha.str(a, "entity_picture_local").ifEmpty { Ha.str(a, "entity_picture") }.ifEmpty { null }
    }

    /** Ansicht vorladen: Entitäten vormerken und ihre Bilder sowie feste Bildadressen laden. */
    fun view(p: Panel, view: JSONObject, ids: Collection<String>) {
        for (id in ids) {
            if (Ha.domain(id) !in DOMAINS) continue
            if (!watched.containsKey(id) && watched.size >= MAX_WATCHED) continue
            val url = pictureOf(p, id)
            watched[id] = url
            Images.prefetch(url, sizeFor(p, id))
        }
        val urls = LinkedHashSet<String>()
        collectImages(view, urls)
        val size = p.act.dpi(500).coerceAtMost(p.act.resources.displayMetrics.widthPixels)
        for (u in urls) Images.prefetch(u, size)
    }

    /** Zustandswechsel: neues Bild einer vorgemerkten Entität sofort vorladen (Hauptthread). */
    fun changed(p: Panel, ids: Set<String>) {
        if (watched.isEmpty()) return
        for (id in ids) {
            if (!watched.containsKey(id)) continue
            val url = pictureOf(p, id)
            if (url == watched[id]) continue
            watched[id] = url
            Images.prefetch(url, sizeFor(p, id))
        }
    }

    /** Neues Dashboard: Vormerkungen verwerfen. */
    fun reset() = watched.clear()

    /** Feste Bildadressen („image“, „state_image“-Werte) aus der Konfiguration, ohne Jinja und Kamera-Platzhalter. */
    internal fun collectImages(o: Any?, out: MutableSet<String>, depth: Int = 0) {
        if (depth > 12) return
        when (o) {
            is JSONObject -> {
                val it = o.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    val v = o.opt(k)
                    if (k == "image" && v is String) { if (isUrl(v)) out += v }
                    else if (k == "state_image" && v is JSONObject) v.keys().forEach { s -> v.optString(s).takeIf { isUrl(it) }?.let { out += it } }
                    else collectImages(v, out, depth + 1)
                }
            }
            is JSONArray -> for (i in 0 until o.length()) collectImages(o.opt(i), out, depth + 1)
        }
    }

    private val TOKEN = Regex("([?&])token=[^&]*&?")

    /** Speicherschlüssel einer Bildadresse (siehe Images.key): Token weg, wenn „cache=“ den Inhalt festlegt. */
    fun cacheKey(full: String): String =
        if (full.contains("cache=") && full.contains("token=")) full.replace(TOKEN, "$1").trimEnd('&', '?') else full

    private fun isUrl(v: String): Boolean = (v.startsWith("/") || v.startsWith("http")) && !v.contains("{{") && !v.contains("[[[")
}
