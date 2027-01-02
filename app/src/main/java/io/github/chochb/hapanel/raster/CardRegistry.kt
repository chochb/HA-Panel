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

    /**
     * Spezifikation je Lovelace-Typ als JSON (Aufbau wie `cards.<typ>` in capabilities.json):
     * `keys` (verstandene Optionen), optional `values` (erlaubte Werte), `superfluous` (ohne Wirkung).
     * Die App meldet sie der Integration; die Prüfung richtet sich danach.
     */
    val specs: Map<String, String> get() = emptyMap()

    /** Größe ohne `grid_options` (Spalten 1–12, Zeilen 0 = nach Inhalt), wie HA getGridOptions. */
    fun defaultSize(card: JSONObject): SectionGrid.LP = SectionGrid.LP(12, 0)

    /**
     * Untergrenze aus getGridOptions (`min_columns`, `min_rows`; 0 = keine). HA begrenzt auch eine in
     * `grid_options` gesetzte Größe darauf (computeCardGridSize).
     */
    fun minSize(card: JSONObject): SectionGrid.LP = SectionGrid.LP(0, 0)

    /** Native View der Karte; null = nicht darstellbar (wird gezählt). */
    fun create(card: JSONObject, p: Panel): View?
}

/** Alle Kartentypen der App an einer Stelle. */
object CardRegistry {
    val ALL: List<CardType> = listOf(
        TileCard, HeadingCard, ClockCard, WeatherForecastCard, ButtonCard, ThermostatCardType,
        StackCard, StackInCard, GridCard, MarkdownCard, MushroomTemplateCard, MushroomEmptyCard, MushroomChipsCard,
        MushroomEntityCard, MushroomPersonCard, MushroomLightCard, MushroomFanCard, MushroomCoverCard, MushroomClimateCard, MushroomMediaPlayerCard,
        MushroomLockCard, MushroomAlarmCard, MushroomSelectCard, MushroomNumberCard, MushroomHumidifierCard, MushroomVacuumCard, MushroomUpdateCard,
        MushroomTitleCard, MushroomLegacyTemplateCard, BubbleCard, PictureCard,
        EntitiesCard, ConditionalCard, UixForgeCard, StreamlineCard, TodoListCard, TimerListCardType, BerlinTransportCard, HourlyWeatherCard, WeatherForecastHacsCard, AtomicCalendarCard, WeekPlannerCard, TrashCard, PowerFlowCardPlus, HomeiiFlowCard, SearchCard, AdvancedCameraCard, VacuumCard, MiniGraphCard, TimerBarCard, XiaomiVacuumMapCard, CompassCard, HorizonCard, ClockWeatherCard, ButtonCustomCard, StatisticsGraphCard, HistoryGraphCard, StatisticCard, AreaCard,
        EntityCardType, SensorCardType, GlanceCardType, GaugeCardType, LightCardType, PictureEntityCardType, DistributionCardType, ShortcutCardType, MapCardType, EnergyGaugeCardType, HomeSummaryCardType, EnergyUsageGraphCardType, DiscoveredDevicesCardType, EmptyStateCardType, EnergyDistributionCardType, EnergyDevicesGraphCardType, EnergySolarGraphCardType, EnergySourcesTableCardType, EnergyGridBalanceCardType, EnergyDateSelectionCardType, EnergyCarbonGaugeCardType, EnergyFlowGraphCardType, PowerSourcesGraphCardType, EnergyCompareCardType, EnergyDevicesDetailGraphCardType, EnergySankeyCardType, PowerSankeyCardType, WaterSankeyCardType,
        PictureGlanceCardType, AlarmPanelCardType, EntityFilterCardType, MediaControlCardType, ToggleGroupCardType,
        UpdatesCardType, RepairsCardType, DateCardType, AlertCardType, PlantStatusCardType, LogbookCardType, CalendarCardType,
        HumidifierCardType, PictureElementsCardType,
        // ab 2.35: eigene Karten automatischer Dashboards (Daten von der Integration)
        Simon42SummaryCard, Simon42LightsGroupCard, Simon42CoversGroupCard, Simon42ClimateGroupCard,
        // ab 2.35b3: Grafit nativ (Regionen und Tastenaktionen von der Integration, live per dashboard_live)
        GrafitCardType, GrafitColumnsType,
        // ab 3.2b6 (#49): Alarmo (nielsfaber/alarmo-card)
        AlarmoCard,
        // ab 3.4.4 (Int#69): iframe-Karte in einer WebView (Adressen nach Screen.webIframe)
        IframeCardType,
        // ab 3.4.6rc4: Erinnerungskarte von AppleHAsync (Optik von HA; M3-Fassung in M3Cards: M3TasksCard)
        AppleHasyncRemindersCard,
    ) + M3Cards.ALL // ab 2.41: M3 Cards (j0sp0r/m3-cards)

    private val byType: Map<String, CardType> = buildMap {
        for (t in ALL) for (name in t.types) {
            check(put(name, t) == null) { "Kartentyp doppelt registriert: $name" }
        }
    }

    fun of(type: String): CardType? = byType[type]

    val types: Set<String> get() = byType.keys
}
