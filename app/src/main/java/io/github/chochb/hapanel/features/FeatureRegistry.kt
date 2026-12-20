package io.github.chochb.hapanel

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Umgebung einer Kachelfunktion: Konfiguration, Entität, Panel und die gemeinsamen Bausteine
 * (Zustand, Farbe, Dienstaufruf, Modusauswahl, Schieberegler, Tastengruppe).
 */
class FeatureCtx(val f: JSONObject, val id: String, val p: Panel, val own: MutableList<() -> Unit>?, val cfgColor: String?) {
    val ctx = p.act
    val d = Ha.domain(id)

    /** Bezeichnung eines Listenwerts aus den HA-Übersetzungen (Zustand bzw. Attribut). */
    fun labelFor(listAttr: String, v: String): String? = when (listAttr) {
        "hvac_modes", "operation_list", "options" -> Registry.translateState(id, v, "")
        else -> Registry.translateAttr(id, LIST_ATTR[listAttr] ?: listAttr.removeSuffix("s"), v)
    }

    private val LIST_ATTR = mapOf("available_modes" to "mode", "fan_speed_list" to "fan_speed", "effect_list" to "effect",
        "source_list" to "source", "sound_mode_list" to "sound_mode")

    fun st() = p.state(id)
    fun a() = st()?.attrs ?: JSONObject()
    fun col() = StateColor.tileColor(id, st(), cfgColor)
    fun cfgList(k: String) = f.optJSONArray(k)?.toList()
    fun call(svc: String, data: JSONObject = JSONObject()) = p.callEntity(svc, id, data)

    /** Modusauswahl: Segmente (style icons) oder Liste (dropdown). */
    fun modes(title: String, listAttr: String, curOf: () -> String?, cfgKey: String, defIcons: Boolean,
              icons: Map<String, String>, texts: Map<String, String>, fallbackIcon: String,
              colorOf: (String) -> Int = { col() }, order: List<String>? = null, optIcon: String? = null, set: (String) -> Unit): View {
        val iconsStyle = f.optString("style").let { if (it.isEmpty()) defIcons else it == "icons" }
        val seg = HaSegmented(ctx); val menu = HaSelectMenu(ctx, title)
        val v: View = if (iconsStyle) seg else menu
        p.bind(id, own) {
            val avail = a().optJSONArray(listAttr).toList()
            // ohne eigene Liste: Reihenfolge der Domäne (z. B. HVAC_MODES), sonst wie vom Gerät
            val sorted = order?.let { o -> avail.sortedBy { o.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } } } ?: avail
            val list = (cfgList(cfgKey) ?: sorted).filter { avail.isEmpty() || it in avail }
            val opts = list.map { Triple(it, icons[it] ?: optIcon ?: fallbackIcon, labelFor(listAttr, it) ?: (if (I18n.de) texts[it] else null) ?: Features.cap(it)) }
            if (iconsStyle) seg.set(opts, curOf(), colorOf, set) else menu.set(opts, curOf(), fallbackIcon, set)
        }
        return v
    }

    fun slider(attrFrac: () -> Float, commit: (Float) -> Unit) = HaSlider(ctx, commit).also { s ->
        p.bind(id, own) { s.color = col(); s.set(attrFrac()) }
    }

    fun buttons(list: List<Pair<String, () -> Unit>>) = HaUi.group(ctx, list.map { (icon, fn) -> HaUi.button(ctx, icon) { fn() } })
}

/** Eine Kachelfunktion (tile feature). Neue Funktion: `object XyFeature : FeatureType` und Eintrag in [FeatureRegistry.ALL]. */
interface FeatureType {
    /** Lovelace-Typen dieser Funktion (z. B. "cover-open-close"). */
    val types: Set<String>

    /** Zusätzliche Konfigurationsschlüssel je Typ als JSON-Liste (außer `type`), für die Prüfung der Integration. */
    val specs: Map<String, String> get() = types.associateWith { "[]" }

    /** View der Funktion; null = nicht darstellbar. */
    fun create(c: FeatureCtx): View?
}

/** Alle Kachelfunktionen der App an einer Stelle. */
object FeatureRegistry {
    val ALL: List<FeatureType> = listOf(
        ToggleFeature,
        LightBrightnessFeature,
        LightColorTempFeature,
        LightEffectFeature,
        LightColorFavoritesFeature,
        CoverOpenCloseFeature,
        CoverTiltFeature,
        CoverPositionFeature,
        CoverTiltPositionFeature,
        CoverPositionFavoriteFeature,
        ValveOpenCloseFeature,
        ValvePositionFeature,
        FanSpeedFeature,
        FanPresetModesFeature,
        FanDirectionFeature,
        FanOscillateFeature,
        ClimateHvacModesFeature,
        ClimateFanModesFeature,
        ClimatePresetModesFeature,
        ClimateSwingModesFeature,
        ClimateSwingHorizontalModesFeature,
        TargetTemperatureFeature,
        TargetHumidityFeature,
        HumidifierModesFeature,
        HumidifierToggleFeature,
        WaterHeaterOperationModesFeature,
        MediaPlayerPlaybackFeature,
        MediaPlayerVolumeButtonsFeature,
        MediaPlayerVolumeSliderFeature,
        MediaPlayerSourceFeature,
        MediaPlayerSoundModeFeature,
        LockCommandsFeature,
        LockOpenDoorFeature,
        VacuumCommandsFeature,
        VacuumFanSpeedFeature,
        LawnMowerCommandsFeature,
        CounterActionsFeature,
        TimerActionsFeature,
        UpdateActionsFeature,
        ButtonFeature,
        SelectOptionsFeature,
        NumericInputFeature,
        AlarmModesFeature,
        TrendGraphFeature,
        BarGaugeFeature,
        DateSetFeature,
        LightColorFeature,
        ForecastFeature,
        TimerPresetsFeature,
        AreaControlsFeature,
        TimeSetFeature,
        TimerProgressFeature,
        SpookActionButtonsFeature,
    )

    private val byType: Map<String, FeatureType> = buildMap {
        for (t in ALL) for (name in t.types) {
            check(put(name, t) == null) { "Kachelfunktion doppelt registriert: $name" }
        }
    }

    fun of(type: String): FeatureType? = byType[type]

    val types: Set<String> get() = byType.keys
}
