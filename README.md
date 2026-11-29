# HA Panel – Android app

[![Sponsor](https://img.shields.io/badge/Sponsor-GitHub-ea4aaa?logo=githubsponsors)](https://github.com/sponsors/chochb)

**Native Home Assistant dashboard for Shelly Wall Displays (X2, X2i, XL).**

[Deutsch](README.de.md) · [Integration & installation](https://github.com/chochb/HA-Panel-Integration) ·
[Wiki](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Home.md)

![HA Panel on a wall display (drawn illustration)](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/hero.svg)

HA Panel replaces the Shelly app on the display and renders your Lovelace dashboard natively in Android Views:
no WebView, no browser, fast on the X2's small CPU. It is installed and configured by the Home Assistant
integration [HA-Panel-Integration](https://github.com/chochb/HA-Panel-Integration) – you do not install this APK
by hand.

## Highlights

- Lovelace rendered natively: sections and masonry views, tiles with features, entities, buttons, headings,
  badges, areas, grids, stacks, conditional cards, thermostat, weather, calendar, to-do, map, logbook,
  media control, live camera (HLS via Media3), statistics and energy cards.
- Custom cards: Mushroom (all cards), Bubble Card, button-card, clock-weather-card, vacuum-card,
  berlin-transport-card.
- HA themes, light/dark mode, custom icon sets.
- Display hardware in HA: screen, brightness, light/proximity/temperature/humidity sensors, relays, inputs,
  buttons, swipe and gesture events.
- Screensaver (clock, photos, weather photos, dashboard page), thermostat with Bluetooth sensor that regulates
  without HA, voice assistant with on-device wake word, Bluetooth proxy, notifications in Companion App format.
- Self-healing: watchdog, crash restart without dialog, memory care on long uptimes.

## Requirements

- Shelly Wall Display X2 (Android 8.1), X2i or XL (Android 11)
- Home Assistant with the HA Panel integration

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
JDK 21, Android SDK 36. Card changes per release are listed in [changes.json](changes.json).

## Support

If HA Panel is useful to you, you can support its development via [GitHub Sponsors](https://github.com/sponsors/chochb).

## License

MIT, see [LICENSE](LICENSE).

## Disclaimer

Not affiliated with Shelly / Allterco Robotics or Home Assistant. Bundled wake word models: microWakeWord (Apache-2.0), under their own license.
