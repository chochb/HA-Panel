# HA Panel – Android-App

[![Sponsor](https://img.shields.io/badge/Sponsor-GitHub-ea4aaa?logo=githubsponsors)](https://github.com/sponsors/chochb)
[![Buy Me a Coffee](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-support-ffdd00?logo=buymeacoffee&logoColor=black)](https://buymeacoffee.com/chochb)

**Natives Home-Assistant-Dashboard für Wanddisplays und Tablets.** Für Android-Wanddisplays und -Tablets: Shelly Wall Display X1/X2/XL, Sonoff NSPanel Pro, Android-Tablets und andere Android-Wandpanels.

[English](README.md) · [Integration & Installation](https://github.com/chochb/HA-Panel-Integration/blob/main/README.de.md) ·
[Wiki](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Home.md)

Zuerst die Integration installieren (die App wird aus Home Assistant installiert):

[![Open your Home Assistant instance and open a repository inside the Home Assistant Community Store.](https://my.home-assistant.io/badges/hacs_repository.svg)](https://my.home-assistant.io/redirect/hacs_repository/?owner=chochb&repository=HA-Panel-Integration&category=integration)

![HA Panel auf einem Shelly Wall Display XL: natives Dashboard mit Kacheln, Wettervorhersage, Chips und Medien](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/screens/hero-xl.jpg)
<sub>Screenshot von einem Shelly Wall Display XL (englische Oberfläche).</sub>

HA Panel stellt dein Lovelace-Dashboard nativ mit Android-Views dar: kein WebView, kein Browser, flüssig auch auf
kleinen, langsamen Panels wie dem Shelly X2 oder dem NSPanel Pro – und deutlich schneller als die HA Companion App
oder ein Kiosk-Browser. Auf einem Wanddisplay tritt es an die Stelle der Hersteller-App (Shelly, Sonoff eWeLink), auf
einem Tablet an die Stelle eines Kiosk-Browsers; die Original-App bleibt installiert, zurückwechseln geht jederzeit.
Installiert und eingerichtet wird die App
von der Home-Assistant-Integration [HA-Panel-Integration](https://github.com/chochb/HA-Panel-Integration) – die APK
wird nicht von Hand installiert.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/performance/performance-de-dark.svg">
  <img alt="Richtwerte-Vergleich auf Low-/Mid-End-Wanddisplays: WebView-Lösungen vs. HA Panel (Seitenwechsel, Detailansichten, Charts, Bilder, dynamische Inhalte, Speicher, Ruckler)" src="https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/performance/performance-de-light.svg" width="100%">
</picture>

## Funktionen

- Lovelace nativ: Abschnitts- und Masonry-Ansichten, Kacheln mit Features, Entitäten, Schaltflächen,
  Überschriften, Badges, Bereiche, Raster, Stapel, bedingte Karten, Thermostat, Wetter, Kalender, To-do, Karte,
  Logbuch, Mediensteuerung, Kamera live (HLS über Media3) mit Vollbild, Karte mit Verlaufspfaden und Gruppen,
  Statistik- und Energie-Karten (Zeiträume, Vergleich, Sankey im HA-Layout).
- **Automatische Dashboards:** HA-Übersicht, Bereiche, Karte und Strategie-Dashboards wie simon42 und Grafit – die
  Integration führt die Strategie aus und schickt fertige Ansichten ([Kompatibilitätsliste](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Automatic-Dashboards.md)).
  Kacheln der Übersicht öffnen die Bereichsseiten und die HA-Seiten Beleuchtung, Raumklima, Sicherheit, Wartung und
  Energie; simon42- und Grafit-Karten zeichnet die App nativ mit Live-Werten.
- Unterseiten: Wischen nach rechts oder runde Zurück-Taste; verlinkte Unterseiten werden im Leerlauf vorgebaut und
  öffnen sofort (Anzahl je Display in HA einstellbar).
- **M3 Cards:** alle 65 Material-3-Karten und das Badge von [j0sp0r/m3-cards](https://github.com/j0sp0r/m3-cards)
  nativ aus demselben YAML – Licht, Klima, Wetter, Räume, Medien, Energie, Sicherheit, Saugroboter, Fernbedienung,
  3D-Drucker, Auto, Navigationsleiste und mehr ([Details und bekannte Lücken](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/M3-Cards.md)).
- Custom Cards: Mushroom (alle Karten), Bubble Card, button-card, clock-weather-card, vacuum-card,
  berlin-transport-card; außerdem hourly-weather, atomic-calendar-revive, week-planner-card, trash-card und
  advanced-camera-card/frigate-card (Live-Bild); weitere Kartentypen als JSON-[Kartenpakete](cards/README.md). Vollständige Liste mit Optionen: [Supported cards](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Cards.md) (Englisch).
- HA-Themes, Hell/Dunkel, eigene Symbolsätze.
- Wischen zwischen Ansichten mit dem Finger, Notch mit der Zielseite; Zoom in 5-%-Stufen (X2/X2i bis 170 %),
  Titelleiste ein/aus, Startseite nach dem Aufwecken.
- Einstellungsseite am Display (von der ersten Ansicht nach rechts wischen): Bildschirm, Darstellung,
  Thermostat, Mitteilungen, Gesten, System – auch ohne HA und vor der Einrichtung.
- Eigene Gesten am Display aufnehmen, mit Systemfunktionen belegen oder als Ereignis an HA schicken.
- Display-Hardware in HA: Bildschirm, Helligkeit, Licht-/Annäherungs-/Temperatur-/Feuchtesensor, Relais,
  Eingänge, Tasten, Wisch- und Gesten-Ereignisse.
- Bildschirmschoner (Uhr, Fotos, Dashboard-Seite) mit Wetterbildern – Fotos mit **Wetter hinter Glas** (Regen,
  Schnee, Hagel, Blitze, Nebel, Wind, Sonne und Sterne zwischen Foto und einer Scheibe mit Tropfen), passend zur Tageszeit – und Einstellungen für Bildwechsel und Übergang.
- Bildschirmzustände Aus < Schoner < Dashboard; Annäherung und Mitteilungen wecken nach nichts, Schoner oder
  Dashboard; HA kann den Schoner zeigen und halten.
- Thermostat mit Bluetooth-Sensor direkt am Display, der auch ohne HA regelt (Bluetooth wird selbst
  eingeschaltet und neu gestartet), Sprachassistent mit Aktivwort im Gerät, Bluetooth-Proxy.
- Mitteilungen im Companion-App-Format: Banner gestapelt wie bei iOS, Live-Aktivitäten mit Fortschritt und
  Countdown, Stumm (15 Min bis 7 Uhr), Ton, Tipp-/Halte-Aktionen.
- **Dynamic Badges (Live-Badges):** Live-Aktivität wegwischen, sie läuft als pulsierendes Badge in der
  Badge-Leiste der Ansicht weiter (alle Seiten oder nur Startseite; mittig, links oder rechts). Optional
  gleich als Badge, im Bildschirmschoner und nur, wenn jemand da ist (Anwesenheit).
- **Android-Tablets – Akkuautomatik**: hält den Akku zwischen 20 und 80 % – stoppt und startet das
  Android-eigene Laden am Gerät (braucht Kernel-Lade-Schalter, meist root) oder schaltet eine optionale
  Steckdose. [Details](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Battery-Automation.md)
- **Spracheingabe:** Die Mikrofon-Taste der Bildschirmtastatur diktiert in jedes Textfeld (Android-Spracherkennung,
  sonst Sprache-zu-Text deiner Assist-Pipeline).
- Selbstheilung: Wächter, Neustart nach Absturz ohne Dialog, Speicherpflege bei langer Laufzeit.
- Ab 2.35 Release-Build (vorher Debug-Build) – auf X2/X2i spürbar flüssiger.

## Screenshots

Aufgenommen an unseren eigenen Displays (Shelly Wall Display XL) mit einer neutralen Testansicht – mehr in der
[README der Integration](https://github.com/chochb/HA-Panel-Integration/blob/main/README.de.md#screenshots).

![Dasselbe Dashboard in den Themes visionOS, Graphite und Liquid Glass, jeweils hell und dunkel](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/screens/themes.jpg)

![Links: zwei Live-Aktivitäten mit Fortschritt und Countdown; rechts: dieselben Aktivitäten als Live-Badges](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/screens/live-activities.jpg)

![Schoner-Animation: Regen hinter Glas, Tropfen auf der Scheibe brechen das Foto](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/weather/rainy.webp)

![M3 Cards nativ gezeichnet: Ansichten Start, Energie, Status und Geräte](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/screens/m3-overview-light.jpg)

![Übersicht der unterstützten Karten in farbigen Gruppen](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/screens/cards-overview.png)

## Unterstützte Geräte

| Gerät | Stand |
|---|---|
| Shelly Wall Display **X2** (Android 8.1), **X2i** und **XL** (Android 11) | ✅ getestet, täglich im Einsatz – stabil |
| Shelly Wall Display **X1i** | ✅ Nutzer-Rückmeldung ([#16](https://github.com/chochb/HA-Panel-Integration/issues/16)) |
| Shelly Wall Display **X1** | 🟡 erste Nutzer-Rückmeldung, läuft – [bitte melden](https://github.com/chochb/HA-Panel-Integration/issues/new), wie es läuft |
| Sonoff **NSPanel Pro** 86 und 120 (Gen1, ohne Relais), 86 Gen2 (Relais experimentell) | ✅ unterstützt (von Nutzern getestet, [#15](https://github.com/chochb/HA-Panel/issues/15)) |
| Android-Tablets (ab Android 7.0), z. B. **Teclast T65** | ✅ laut Nutzern funktionsfähig – Akkustand und Lade-Sensor; Kamera als Bewegungsmelder (experimentell, opt-in) |
| Weitere Android-Wandpanels | 🟡 sollte laufen – bitte melden |

Du hast ein X1 oder X1i? Bitte HA Panel ausprobieren und ein Issue *„Device report: X1“* (bzw. *X1i*) anlegen –
was geht, was nicht, gern mit Screenshot.

Außerdem nötig: Home Assistant mit der Integration HA Panel.

## Installation

Siehe [hapanel-integration › Installation](https://github.com/chochb/HA-Panel-Integration/blob/main/README.de.md#installation).
Die Releases dieses Repositorys enthalten `hapanel.apk` und `hapanel.json`, die die Integration lädt.

## Mitmachen

Neue Karten sind willkommen – siehe [CONTRIBUTING.md](CONTRIBUTING.md) und die Wiki-Seite
[Contributing cards](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Contributing-Cards.md)
(mit Prompt für KI-Assistenten).

## Bauen

```
./gradlew testDebugUnitTest assembleDebug
```
Der Debug-Build signiert mit `~/.android/hapanel-signing.keystore` (Alias `androiddebugkey`); eigenen mit `keytool` anlegen (siehe
`.github/workflows/ci.yml`). Passwort: `HAPANEL_KEYSTORE_PASSWORD`, sonst `password=` in
`~/.android/hapanel-signing.properties`, sonst `android`. Signierte Releases: Tag `v<versionName>` pushen
(`.github/workflows/release.yml`).
JDK 21, Android SDK 36. Änderungen je Release: [CHANGELOG.md](CHANGELOG.md); je Karte: [changes.json](changes.json).

## Unterstützen

Wenn dir HA Panel hilft, kannst du die Entwicklung über [GitHub Sponsors](https://github.com/sponsors/chochb) oder [Buy Me a Coffee](https://buymeacoffee.com/chochb) unterstützen.

## Lizenz

MIT, siehe [LICENSE](LICENSE). Wetterfotos: CC0 / gemeinfrei ([Nachweise](weather/CREDITS.md)).

## Hinweis

Keine Verbindung zu Shelly / Allterco Robotics oder Home Assistant. Mitgelieferte Aktivwort-Modelle: microWakeWord (Apache-2.0), eigene Lizenz.
