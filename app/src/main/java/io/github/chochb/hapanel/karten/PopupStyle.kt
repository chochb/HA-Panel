package io.github.chochb.hapanel

import android.graphics.Color
import org.json.JSONObject

/**
 * ab 3.3.6b9 (HP-151): Aussehen der Pop-ups von HA Panel (Karte beim Tippen im Schoner, Karte einer Mitteilung,
 * HOMEii) – eine Fassung, angelehnt an die Bubble-Card-Pop-ups. Vorgabe je Display (Bildschirm-Einstellung `popup`),
 * je Karte abweichend im YAML: `hapanel_popup: {position: center, blur: 10}`.
 * Farbe „card“ = Farbe der Karte (color der Karte, sonst Zustandsfarbe der Entität, Licht = Lichtfarbe),
 * mit der Fläche des Themes gemischt, damit Text lesbar bleibt.
 */
data class PopupStyle(
    val position: String = "center",   // center | sheet (Blatt von unten)
    val width: Int = 0,                 // % der Bildschirmbreite, 0 = automatisch
    val height: Int = 0,                // % der Bildschirmhöhe, 0 = nach Inhalt
    val radius: Int = 28,               // Ecken in dp
    val blur: Int = 0,                  // Hintergrund-Unschärfe in px (Android 12+)
    val dim: Int = 50,                  // Abdunkeln in %
    val opacity: Int = 100,             // Deckkraft des Pop-ups in %
    val color: String = "card",         // card | theme | #rrggbb
    val closeOutside: Boolean = true,
    val autoClose: Int = 60,            // s, 0 = aus (ab 3.4.2b4 Standard 60 s, sonst blieben Pop-ups über dem Schoner offen)
) {
    /** Fläche des Pop-ups für die Karte [card] (entity, color). */
    fun fill(p: Panel, card: JSONObject?): Int {
        val base = M3.surface
        val c = when {
            color == "theme" -> null
            color.startsWith("#") -> Theme.parseHex(color)
            else -> card?.optString("entity")?.takeIf { it.contains('.') }?.let { id ->
                StateColor.tileColor(id, p.state(id), card.optString("color").ifEmpty { null }) }
                ?: card?.optString("color")?.ifEmpty { null }?.let { StateColor.named(it) ?: Theme.parse(it) }
        }
        val f = if (c == null) base else if (color.startsWith("#")) c else over(base, c, 0.24f)
        val a = (opacity.coerceIn(20, 100) * 255 / 100)
        return Color.argb(a, Color.red(f), Color.green(f), Color.blue(f))
    }

    companion object {
        val POSITIONS = listOf("center", "sheet")

        /** Werte aus [o] über [base] legen; Unbekanntes bleibt [base]. */
        fun parse(o: JSONObject?, base: PopupStyle = PopupStyle()): PopupStyle {
            if (o == null) return base
            fun int(k: String, d: Int, lo: Int, hi: Int) = if (o.has(k)) o.optInt(k, d).coerceIn(lo, hi) else d
            val col = o.optString("color").trim().let { if (it == "card" || it == "theme" || Theme.parseHex(it) != null && it.startsWith("#")) it else base.color }
            return PopupStyle(
                position = o.optString("position").takeIf { it in POSITIONS } ?: base.position,
                width = int("width", base.width, 0, 100), height = int("height", base.height, 0, 100),
                radius = int("radius", base.radius, 0, 60), blur = int("blur", base.blur, 0, 40),
                dim = int("dim", base.dim, 0, 90), opacity = int("opacity", base.opacity, 20, 100),
                color = col,
                closeOutside = if (o.has("close_outside")) o.optBoolean("close_outside", true) else base.closeOutside,
                autoClose = int("auto_close", base.autoClose, 0, 3600),
            )
        }

        /** Vorgabe des Displays, darüber hapanel_popup der Karte. */
        fun of(card: JSONObject?): PopupStyle = parse(card?.optJSONObject("hapanel_popup"), parse(Screen.popup))
    }
}
