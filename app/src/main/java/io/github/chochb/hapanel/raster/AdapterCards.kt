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

/** Registry-Einträge für Karten, deren Aufbau in eigenen Objekten liegt (Weather, Thermostat, Templates, Bubble). */
object WeatherForecastCard : CardType {
    override val types = setOf("weather-forecast")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "weather-forecast" to """
            {
              "keys": ["theme", 
                "entity",
                "name",
                "show_current",
                "show_forecast",
                "forecast_type",
                "forecast_slots",
                "tap_action",
                "hold_action",
                "double_tap_action",
                "round_temperature",
                "secondary_info_attribute"
              ],
              "values": {
                "forecast_type": {
                  "allowed": [
                    "daily",
                    "hourly",
                    "twice_daily"
                  ]
                }
              }
            }
        """.trimIndent(),
    )

    override fun defaultSize(card: JSONObject): SectionGrid.LP {
        // HA getGridOptions der Wetterkarte
        var r = 1
        if (card.optBoolean("show_current", true)) r += 1
        if (card.optBoolean("show_forecast", true)) { r += 1; if (card.optString("forecast_type", "daily") == "daily") r += 1 }
        return SectionGrid.LP(12, r)
    }

    override fun create(card: JSONObject, p: Panel): View =
        WeatherCard(p, card, card.optJSONObject("grid_options")?.opt("rows") == "auto").also {
            attachActions(it, p, card, card.optString("entity"), "more-info")
        }
}

object ThermostatCardType : CardType {
    override val types = setOf("thermostat")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "thermostat" to """
            {
              "keys": ["theme", 
                "entity",
                "name",
                "features",
                "features_position",
                "show_current_as_primary"
              ],
              "superfluous": []
            }
        """.trimIndent(),
    )
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, Thermostat.defaultRows(card))
    override fun create(card: JSONObject, p: Panel): View? = Thermostat.card(card, p)
}

/** humidifier wie hui-humidifier-card: Rundregler Ziel-Feuchte (ha-state-control-humidifier-humidity), Titel, Funktionen. */
object HumidifierCardType : CardType {
    override val types = setOf("humidifier")
    override val specs = mapOf("humidifier" to """{"keys": ["entity", "name", "theme", "features", "show_current_as_primary"]}""")
    override fun create(card: JSONObject, p: Panel): View = ThermostatCard(p, card, humid = true)
}

object MarkdownCard : CardType {
    override val types = setOf("markdown")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "markdown" to """
            {
              "keys": ["theme", 
                "content",
                "text_only",
                "title",
                "show_empty",
                "tap_action",
                "hold_action",
                "double_tap_action"
              ],
              "partial": {
                "card_mod": {"en": "Custom styling (card_mod): the display takes over background, border (none, width, colour), border-radius, box-shadow, opacity and colours/variables on ha-card (Jinja on supported cards) – other CSS (fonts, spacing, layout) stays default", "de": "Eigenes Styling (card_mod): Das Display übernimmt an ha-card Hintergrund, Rahmen (none, Breite, Farbe), Eckenradius, Schatten, Deckkraft und Farben/Variablen (Jinja bei unterstützten Karten) – übriges CSS (Schrift, Abstände, Aufbau) bleibt Standard"}
              },
              "superfluous": [
                "entity_id", "entity_ids", "card_size"
              ]
            }
        """.trimIndent(),
    )
    override fun create(card: JSONObject, p: Panel): View? = Templates.markdownCard(card, p)
}

object MushroomTemplateCard : CardType {
    override val types = setOf("custom:mushroom-template-card")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "custom:mushroom-template-card" to """
            {
              "keys": [
                "entity",
                "primary",
                "secondary",
                "icon",
                "icon_color",
                "color",
                "layout",
                "vertical",
                "fill_container",
                "multiline_secondary",
                "area",
                "badge_icon",
                "badge_color",
                "badge_text",
                "picture",
                "features",
                "features_position",
                "icon_tap_action",
                "icon_hold_action",
                "icon_double_tap_action",
                "tap_action",
                "hold_action",
                "double_tap_action"
              ],
              "values": {
                "layout": {"allowed": ["default", "horizontal", "vertical"]}
              },
              "superfluous": [
                "entity_id"
              ],
              "partial": {
                "features_position": {"en": "inline: only the first feature sits next to the content", "de": "inline: nur die erste Funktion steht neben dem Inhalt"},
                "card_mod": {"en": "Custom styling (card_mod): the display takes over background, border (none, width, colour), border-radius, box-shadow, opacity and colours/variables on ha-card (Jinja on supported cards) – other CSS (fonts, spacing, layout) stays default", "de": "Eigenes Styling (card_mod): Das Display übernimmt an ha-card Hintergrund, Rahmen (none, Breite, Farbe), Eckenradius, Schatten, Deckkraft und Farben/Variablen (Jinja bei unterstützten Karten) – übriges CSS (Schrift, Abstände, Aufbau) bleibt Standard"}
              }
            }
        """.trimIndent(),
    )
    /** Breite wie Mushroom getGridOptions (template-card, v5): 6 Spalten, 12 bei Features inline; Höhe automatisch (HA: 1 Zeile + Features). */
    override fun defaultSize(card: JSONObject): SectionGrid.LP {
        val inline = card.optString("features_position") == "inline" && (card.optJSONArray("features")?.length() ?: 0) > 0
        return SectionGrid.LP(if (inline) 12 else 6, 0)
    }

    override fun create(card: JSONObject, p: Panel): View? = Templates.mushroomTemplate(card, p)
}

object BubbleCard : CardType {
    override val types = setOf("custom:bubble-card")
    override fun create(card: JSONObject, p: Panel): View? = Bubble.card(card, p)
}

object PictureCard : CardType {
    override val types = setOf("picture")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "picture" to """
            {
              "keys": ["theme", 
                "image",
                "image_entity",
                "entity",
                "alt_text",
                "tap_action",
                "hold_action",
                "double_tap_action"
              ]
            }
        """.trimIndent(),
    )
    override fun create(card: JSONObject, p: Panel): View? = Bubble.picture(card, p, Cards.lp(card).rows > 0).apply {
        // alt_text: Beschreibung für Bedienungshilfen (wie img alt)
        card.optString("alt_text").ifEmpty { null }?.let { contentDescription = it }
    }
}
