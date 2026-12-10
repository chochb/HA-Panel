# HA Panel – Android app

[![Sponsor](https://img.shields.io/badge/Sponsor-GitHub-ea4aaa?logo=githubsponsors)](https://github.com/sponsors/chochb)
[![Buy Me a Coffee](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-support-ffdd00?logo=buymeacoffee&logoColor=black)](https://buymeacoffee.com/chochb)

**Native Home Assistant dashboard for wall displays and tablets.** For Android wall displays and tablets: Shelly Wall Display X1/X2/XL, Sonoff NSPanel Pro, Android tablets and other Android wall panels.

[Deutsch](README.de.md) · [Integration & installation](https://github.com/chochb/HA-Panel-Integration) ·
[Wiki](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Home.md)

Install the integration first (the app is installed from Home Assistant):

[![Open your Home Assistant instance and open a repository inside the Home Assistant Community Store.](https://my.home-assistant.io/badges/hacs_repository.svg)](https://my.home-assistant.io/redirect/hacs_repository/?owner=chochb&repository=HA-Panel-Integration&category=integration)

![HA Panel on a Shelly Wall Display XL: native dashboard with tiles, weather forecast, chips and media](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/screens/hero-xl.jpg)
<sub>Screenshot from a Shelly Wall Display XL.</sub>

HA Panel renders your Lovelace dashboard natively in Android Views: no WebView, no browser, fast even on small,
slow panels such as the Shelly X2 or the NSPanel Pro – and much quicker than the HA Companion App or a kiosk browser.
On a wall display it takes the place of the maker's app (Shelly, Sonoff eWeLink), on a tablet the place of a kiosk
browser; the original app stays installed and you can switch back at any time. It is installed and configured by the Home Assistant
integration [HA-Panel-Integration](https://github.com/chochb/HA-Panel-Integration) – you do not install this APK
by hand.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/performance/performance-en-dark.svg">
  <img alt="Indicative performance comparison on low/mid-range wall panels: WebView solutions vs. HA Panel (page switch, detail views, charts, images, dynamic content, memory, stutter)" src="https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/performance/performance-en-light.svg" width="100%">
</picture>

## Highlights

- Lovelace rendered natively: sections and masonry views, tiles with features, entities, buttons, headings,
  badges, areas, grids, stacks, conditional cards, thermostat, weather, calendar, to-do, map, logbook,
  media control, live camera (HLS via Media3) with full screen, map with history paths and clusters,
  statistics and energy cards (periods, compare, Sankey in HA's layout).
- **Automatic dashboards:** the HA Overview, Areas, Map and strategy dashboards such as simon42 and Grafit – the
  integration runs the strategy and sends ready views ([compatibility list](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Automatic-Dashboards.md)).
  Overview tiles open the area pages and the HA pages Lights, Climate, Security, Maintenance and Energy; simon42 and
  Grafit cards are drawn natively with live values.
- Sub pages: swipe right or the round back button to go back; linked sub pages are built ahead while idle and open
  instantly (number per display, set in HA).
- **M3 Cards:** all 65 Material 3 cards and the badge of [j0sp0r/m3-cards](https://github.com/j0sp0r/m3-cards)
  drawn natively from the same YAML – lights, climate, weather, rooms, media, energy, security, vacuum, remote,
  3D printer, vehicle, navigation bar and more ([details and known gaps](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/M3-Cards.md)).
- Custom cards: Mushroom (all cards), Bubble Card, button-card, clock-weather-card, vacuum-card,
  berlin-transport-card; also hourly-weather, atomic-calendar-revive, week-planner-card, trash-card and
  advanced-camera-card/frigate-card (live view); more card types as JSON [card packages](cards/README.md). Full list with options: [Supported cards](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Cards.md).
- HA themes, light/dark mode, custom icon sets.
- Swipe between views with the finger, notch with the target view; zoom in 5 % steps (X2/X2i up to 170 %),
  title bar on/off, start page after waking.
- Settings page on the display (swipe right from the first view): screen, appearance, thermostat,
  notifications, gestures, system – works without HA and before setup.
- Own gestures recorded on the display, assigned to system functions or sent to HA as events.
- Display hardware in HA: screen, brightness, light/proximity/temperature/humidity sensors, relays, inputs,
  buttons, swipe and gesture events.
- Screensaver (clock, photos, dashboard page) with weather images – photos with **weather behind glass** (rain,
  snow, hail, lightning, fog, wind, sun and stars between photo and a pane with drops), following the time of day – and photo change/transition options.
- Screen states off < screensaver < dashboard; proximity and notifications wake to nothing, screensaver or
  dashboard; HA can show and hold the screensaver.
- Thermostat with a Bluetooth sensor connected directly to the display that regulates without HA (Bluetooth
  switched on and restarted automatically), voice assistant with on-device wake word, Bluetooth proxy.
- Notifications in Companion App format: banners stacked like on iOS, live activities with progress and
  countdown, mute (15 min to until 7 am), sound, tap/hold actions.
- **Dynamic badges:** swipe a live activity away and it keeps running as a pulsing badge in the view's badge
  row (all views or start page only; centre, left or right). Optionally as a badge right away, in the
  screensaver, and only while someone is there (presence).
- **Android tablets – battery automation**: keeps the battery between 20 and 80 % – stops and starts
  Android's own charging on the device (needs a kernel charging switch, usually root) or switches an optional
  outlet. [Details](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Battery-Automation.md)
- **Voice typing:** the microphone key of the on-screen keyboard dictates into any text field (Android speech
  recognition, otherwise the speech-to-text of your Assist pipeline).
- Self-healing: watchdog, crash restart without dialog, memory care on long uptimes.
- Release build from 2.35 (before: debug build) – noticeably smoother on the X2 / X2i class.

## Screenshots

Taken on our own displays (Shelly Wall Display XL) with a neutral test view – more in the
[integration README](https://github.com/chochb/HA-Panel-Integration#screenshots).

![The same dashboard in the themes visionOS, Graphite and Liquid Glass, each light and dark](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/screens/themes.jpg)

![Left: two live activities with progress and countdown; right: the same activities as live badges in the badge row](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/screens/live-activities.jpg)

![Screensaver animation: rain behind glass, drops on the pane refract the photo](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/weather/rainy.webp)

![M3 Cards drawn natively: home, energy, status and devices views](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/screens/m3-overview-light.jpg)

![Overview of the supported cards in coloured groups](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/screens/cards-overview.png)

## Supported devices

| Device | Status |
|---|---|
| Shelly Wall Display **X2** (Android 8.1), **X2i** and **XL** (Android 11) | ✅ tested, in daily use – stable |
| Shelly Wall Display **X1i** | ✅ user report ([#16](https://github.com/chochb/HA-Panel-Integration/issues/16)) |
| Shelly Wall Display **X1** | 🟡 first user report, runs – [please report](https://github.com/chochb/HA-Panel-Integration/issues/new) how it works |
| Sonoff **NSPanel Pro** 86 and 120 (Gen1, no relays), 86 Gen2 (relays experimental) | ✅ supported (user-tested, [#15](https://github.com/chochb/HA-Panel/issues/15)) |
| Android tablets (Android 7.0 or newer), e.g. **Teclast T65** | ✅ reported working by users – battery level and charging sensor; camera as motion sensor (experimental, opt-in) |
| Other Android wall panels | 🟡 should work – please report |

Own an X1 or X1i? Please try HA Panel and open an issue *“Device report: X1”* (or *X1i*) – what works, what
doesn't, with a screenshot if possible.

You also need Home Assistant with the HA Panel integration.

## Install

See [hapanel-integration › Installation](https://github.com/chochb/HA-Panel-Integration#installation).
Releases of this repository provide `hapanel.apk` and `hapanel.json`, which the integration downloads.

## Contributing

New cards are welcome – see [CONTRIBUTING.md](CONTRIBUTING.md) and the wiki page
[Contributing cards](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Contributing-Cards.md)
(includes a prompt for AI coding assistants).

## Build

```
./gradlew testDebugUnitTest assembleDebug
```
The debug build signs with `~/.android/hapanel-signing.keystore` (alias `androiddebugkey`); create your own with `keytool` (see
`.github/workflows/ci.yml`). Password: `HAPANEL_KEYSTORE_PASSWORD`, else `password=` in
`~/.android/hapanel-signing.properties`, else `android`. Signed releases: push tag `v<versionName>`
(`.github/workflows/release.yml`).
JDK 21, Android SDK 36. Changes per release: [CHANGELOG.md](CHANGELOG.md); per card: [changes.json](changes.json).

## Support

If HA Panel is useful to you, you can support its development via [GitHub Sponsors](https://github.com/sponsors/chochb) or [Buy Me a Coffee](https://buymeacoffee.com/chochb).

## License

MIT, see [LICENSE](LICENSE). Weather photos: CC0 / public domain ([credits](weather/CREDITS.md)).

## Disclaimer

Not affiliated with Shelly / Allterco Robotics or Home Assistant. Bundled wake word models: microWakeWord (Apache-2.0), under their own license.

### Display language

In the display settings, open **Appearance → Language** and choose **Automatic (Home Assistant)**, **English**, **Deutsch**, **Français**, **Nederlands**, **Español**, **Italiano** or **Polski**. The choice is saved on the display and applies immediately. Automatic follows the display user’s Home Assistant profile, falling back to the Android language when no profile language is available. Missing translations fall back to English. This changes interface text and formatting; it does not change dashboard titles, entity names, or the Assist pipeline.
