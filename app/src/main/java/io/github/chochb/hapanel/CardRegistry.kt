package io.github.chochb.hapanel

import android.graphics.Typeface
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Ein Kartentyp der App. Neue Karte: eigene Datei mit `object XyCard : CardType` und Eintrag in [CardRegistry.ALL].
 */
interface CardType {
    /** Lovelace-Typen, die dieser Eintrag baut (z. B. "button", "shortcut"). */
    val types: Set<String>

    /** Größe ohne `grid_options` (Spalten 1–12, Zeilen 0 = nach Inhalt), wie HA getGridOptions. */
    fun defaultSize(card: JSONObject): SectionGrid.LP = SectionGrid.LP(12, 0)

    /** Native View der Karte; null = nicht darstellbar (wird gezählt). */
    fun create(card: JSONObject, p: Panel): View?
}

/** Alle Kartentypen der App an einer Stelle. */
object CardRegistry {
    val ALL: List<CardType> = listOf(
        TileCard, HeadingCard, ClockCard, WeatherForecastCard, ButtonCard, ThermostatCardType,
        StackCard, GridCard, MarkdownCard, MushroomTemplateCard, BubbleCard, PictureCard,
    )

    private val byType: Map<String, CardType> = buildMap {
        for (t in ALL) for (name in t.types) {
            check(put(name, t) == null) { "Kartentyp doppelt registriert: $name" }
        }
    }

    fun of(type: String): CardType? = byType[type]

    val types: Set<String> get() = byType.keys
}
