# HA Panel – Android-App

[![Sponsor](https://img.shields.io/badge/Sponsor-GitHub-ea4aaa?logo=githubsponsors)](https://github.com/sponsors/chochb)
[![Buy Me a Coffee](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-support-ffdd00?logo=buymeacoffee&logoColor=black)](https://buymeacoffee.com/chochb)

**Mach jedes Android-Gerät zum nativen Home-Assistant-Wandpanel – Tablet oder fertiges Panel.**

[English](README.md) · [Integration und Installation](https://github.com/chochb/HA-Panel-Integration/blob/main/README.de.md) ·
[Wiki](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Home.de.md)

![Diashow: natives Dashboard, Themes, Live-Aktivitäten, Pop-ups, Bildschirmschoner, M3 Cards, Einstellungen in Home Assistant und am Display](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/gallery-de.webp)

HA Panel zeichnet dein Lovelace-Dashboard nativ in Android-Views: kein WebView (nur für einzelne Karten, wenn du es einschaltest), kein Browser, schnell auch auf
kleinen, langsamen Panels. Die Original-App des Geräts bleibt installiert, du kannst jederzeit zurückwechseln. Die
App wird von der Home-Assistant-Integration [HA-Panel-Integration](https://github.com/chochb/HA-Panel-Integration)
installiert, eingerichtet und aktualisiert; diese APK installierst du nicht von Hand.

[![Open your Home Assistant instance and open a repository inside the Home Assistant Community Store.](https://my.home-assistant.io/badges/hacs_repository.svg)](https://my.home-assistant.io/redirect/hacs_repository/?owner=chochb&repository=HA-Panel-Integration&category=integration)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/performance/performance-de-dark.svg">
  <img alt="Richtwerte auf einfachen Android-Geräten: WebView-Lösungen gegenüber HA Panel" src="https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/performance/performance-de-light.svg" width="100%">
</picture>

## Geräte

Jedes Gerät mit Android 7.0 oder neuer, z. B. ein Tablet oder ein Wandpanel. Zusätzliche Hardware-Unterstützung für
Shelly Wall Display (X1, X1i, X2, X2i, XL) und Sonoff NSPanel Pro (Gen1 und Gen2). Stand je Gerät: [Integrations-README](https://github.com/chochb/HA-Panel-Integration/blob/main/README.de.md#läuft-auf).

## Funktionen

- Lovelace nativ: Abschnitte, Masonry, Kacheln mit Features, Badges, Bedingungen, Detaildialoge, Live-Kamera,
  Karten, Energie und Statistik; HA-Themes hell oder dunkel; Wischen zwischen Ansichten.
- Automatische Dashboards (Übersicht, Bereiche, simon42, Grafit) und Custom Cards: Mushroom, Bubble Card,
  button-card, alle 65 M3 Cards, card_mod, UIX Forge und mehr; iframe-Karten und optional nicht unterstützte Karten im Web · [alle Karten](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Cards.de.md).
- Bildschirmschoner mit Uhr, Fotos, Wetter hinter Glas und Terminen & To-dos; Bildschirmzustände als HA-Entitäten.
- Benutzer und Modi: jeder Benutzer mit eigenem Dashboard, Schoner, Kalendern und Sprache; Modi wie Schlafen oder
  Nicht stören; am Display als Kreis oder Badge · [Modi](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Modes.de.md).
- Mitteilungen im Companion-App-Format, Live-Aktivitäten, Live-Badges, Anwesenheit.
- Thermostat, das auch ohne HA weiterregelt, Sprachassistent mit Aktivwort am Gerät (pausiert in Nicht stören oder Schlafen), Bluetooth-Proxy, Gesten und
  Hardware-Tasten als Ereignisse, Akkuautomatik für Tablets, Music-Assistant-Player (Sendspin).
- Einstellungsseite am Display (vom ersten Tab nach rechts wischen), funktioniert ohne HA; 8 Sprachen.
- Meldet, warum eine Verbindung abbrach (Bildschirm an, WLAN-Signal, Absturz), damit Home Assistant die Ursache nennt ·
  [Verbindungsabbrüche](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Connection-Drops.de.md).

## Live-Kameras

Öffne eine Kamera im Vollbild und tippe auf den Verbindungsstatus, um die Wiedergabe für diese Kamera auf diesem
Display auszuwählen. Die Auswahl gilt auch beim nächsten Öffnen einer Live-Karte. HLS bleibt der Standard, sofern
verfügbar. Bietet Home Assistant WebRTC an, kannst du damit die Verzögerung verringern. Probiere bei Bildfehlern
den WebRTC-Kompatibilitätsmodus. Schlägt die Verbindung fehl oder bleibt das Bild stehen, versucht der Player
HLS, sofern verfügbar. Live-Karten sind stumm. Im Vollbild kannst du den Ton ein- und ausschalten.
Gegensprechen wird nicht unterstützt.

## Mitmachen

Neue Karten sind willkommen: [CONTRIBUTING.md](CONTRIBUTING.md) und
[Karten beitragen](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Contributing-Cards.de.md) (mit Prompt für KI-Coding-Assistenten).

## Bauen

```
./gradlew testDebugUnitTest assembleDebug
```

JDK 21, Android SDK 36. Der Debug-Build signiert mit `~/.android/hapanel-signing.keystore` (Alias
`androiddebugkey`; eigenen mit `keytool` anlegen, siehe `.github/workflows/ci.yml`). Passwort:
`HAPANEL_KEYSTORE_PASSWORD`, sonst `password=` in `~/.android/hapanel-signing.properties`, sonst `android`.
Signierte Releases: Tag `v<versionName>` pushen. Releases liefern `hapanel.apk` und `hapanel.json`, die die
Integration lädt. Änderungen: [CHANGELOG.md](CHANGELOG.md); je Karte: [changes.json](changes.json). Übersetzungen:
`app/src/main/res/values-<code>/`.

## Unterstützung

[GitHub Sponsors](https://github.com/sponsors/chochb) oder [Buy Me a Coffee](https://buymeacoffee.com/chochb).

## Lizenz

MIT, siehe [LICENSE](LICENSE). Wetterfotos: CC0 / gemeinfrei ([Credits](weather/CREDITS.md)). Mitgelieferte
Aktivwort-Modelle: microWakeWord (Apache-2.0). Keine Verbindung zu Home Assistant, Shelly oder Sonoff.

Bei der ersten Auswahl von WebRTC im Verbindungsdialog lädt das Display das passende Modul von GitHub und prüft dessen SHA-256-Prüfsumme. HLS bleibt die Standardeinstellung.
