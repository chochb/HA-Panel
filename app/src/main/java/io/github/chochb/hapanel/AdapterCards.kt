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
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, Thermostat.defaultRows(card))
    override fun create(card: JSONObject, p: Panel): View? = Thermostat.card(card, p)
}

object MarkdownCard : CardType {
    override val types = setOf("markdown")
    override fun create(card: JSONObject, p: Panel): View? = Templates.markdownCard(card, p)
}

object MushroomTemplateCard : CardType {
    override val types = setOf("custom:mushroom-template-card")
    override fun create(card: JSONObject, p: Panel): View? = Templates.mushroomTemplate(card, p)
}

object BubbleCard : CardType {
    override val types = setOf("custom:bubble-card")
    override fun create(card: JSONObject, p: Panel): View? = Bubble.card(card, p)
}

object PictureCard : CardType {
    override val types = setOf("picture")
    override fun create(card: JSONObject, p: Panel): View? = Bubble.picture(card, p, Cards.lp(card).rows > 0)
}
