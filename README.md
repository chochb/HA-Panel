# HA Panel – Android app

[![Sponsor](https://img.shields.io/badge/Sponsor-GitHub-ea4aaa?logo=githubsponsors)](https://github.com/sponsors/chochb)
[![Buy Me a Coffee](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-support-ffdd00?logo=buymeacoffee&logoColor=black)](https://buymeacoffee.com/chochb)

**Turn any Android device into a native Home Assistant wall panel – tablet or dedicated panel.**

[Deutsch](README.de.md) · [Integration and installation](https://github.com/chochb/HA-Panel-Integration) ·
[Wiki](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Home.md)

![Slideshow: native dashboard, themes, live activities, pop-ups, screensaver, M3 Cards, settings in Home Assistant and on the display](https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/gallery-en.webp)

HA Panel draws your Lovelace dashboard natively in Android Views: no WebView (only for single cards if you turn it on), no browser, fast even on small, slow
panels. The original app of the device stays installed and you can switch back at any time. The app is installed,
configured and updated by the Home Assistant integration
[HA-Panel-Integration](https://github.com/chochb/HA-Panel-Integration); you do not install this APK by hand.

[![Open your Home Assistant instance and open a repository inside the Home Assistant Community Store.](https://my.home-assistant.io/badges/hacs_repository.svg)](https://my.home-assistant.io/redirect/hacs_repository/?owner=chochb&repository=HA-Panel-Integration&category=integration)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/performance/performance-en-dark.svg">
  <img alt="Indicative performance comparison on low/mid-range Android devices: WebView solutions vs. HA Panel" src="https://raw.githubusercontent.com/chochb/HA-Panel-Integration/main/docs/images/performance/performance-en-light.svg" width="100%">
</picture>

## Devices

Any device with Android 7.0 or newer, e.g. a tablet or a wall panel. Extra hardware support for Shelly Wall Display
(X1, X1i, X2, X2i, XL) and Sonoff NSPanel Pro (Gen1 and Gen2). Status per device: [integration README](https://github.com/chochb/HA-Panel-Integration#runs-on).

## Highlights

- Lovelace natively: sections, masonry, tiles with features, badges, conditions, more-info dialogs, live camera,
  maps, energy and statistics; HA themes light or dark; swipe between views.
- Automatic dashboards (Overview, Areas, simon42, Grafit) and custom cards: Mushroom, Bubble Card, button-card, all
  65 M3 Cards, card_mod, UIX Forge and more; iframe cards and, as an option, unsupported cards on the web · [all cards](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Cards.md).
- Screensaver with clock, photos, weather behind glass and events & to-dos; screen states as HA entities.
- Users and modes: every user with their own dashboard, screensaver, calendars and voice; modes such as Sleep or
  Do not disturb; shown on the display as a circle or badge · [modes](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Modes.md).
- Notifications in Companion App format, live activities, live badges, presence.
- Thermostat that keeps regulating without HA, voice assistant with on-device wake word (paused in Do not disturb or Sleep), Bluetooth proxy, gestures
  and hardware buttons as events, battery automation for tablets, Music Assistant player (Sendspin).
- Settings page on the display (swipe right from the first view), works without HA; 8 languages.
- Reports why a connection dropped (screen on, Wi-Fi signal, crash), so Home Assistant can name the cause ·
  [connection drops](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Connection-Drops.md).

## Live cameras

Open a camera full screen and tap the connection badge to choose a playback mode for that camera on this display.
The choice also applies the next time a live card opens. HLS remains the default when available. If Home Assistant
offers WebRTC, select it for lower latency. Try **WebRTC compatibility mode** if the picture looks distorted.
If WebRTC fails to connect or video stops, the player tries HLS when available. Live cards are silent.
Full-screen playback supports listening and muting. Two-way audio is unsupported.

## Contributing

New cards are welcome: [CONTRIBUTING.md](CONTRIBUTING.md) and
[Contributing cards](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Contributing-Cards.md) (with a prompt for AI coding assistants).

## Build

```
./gradlew testDebugUnitTest assembleDebug
```

JDK 21, Android SDK 36. The debug build signs with `~/.android/hapanel-signing.keystore` (alias `androiddebugkey`;
create your own with `keytool`, see `.github/workflows/ci.yml`). Password: `HAPANEL_KEYSTORE_PASSWORD`, else
`password=` in `~/.android/hapanel-signing.properties`, else `android`. Signed releases: push tag `v<versionName>`.
Releases provide `hapanel.apk` and `hapanel.json`, which the integration downloads. Changes:
[CHANGELOG.md](CHANGELOG.md); per card: [changes.json](changes.json). Translations:
`app/src/main/res/values-<code>/`.

## Support

[GitHub Sponsors](https://github.com/sponsors/chochb) or [Buy Me a Coffee](https://buymeacoffee.com/chochb).

## License

MIT, see [LICENSE](LICENSE). Weather photos: CC0 / public domain ([credits](weather/CREDITS.md)). Bundled wake word
models: microWakeWord (Apache-2.0). Not affiliated with Home Assistant, Shelly or Sonoff.

### Optional WebRTC engine (#98)

Open a full-screen camera and tap the connection badge. Choosing either WebRTC mode
installs the engine once per display from the matching GitHub release. HLS keeps
playing during installation when already active. A WebRTC-only camera needs an
explicit selection before its first download. No talkback or new permissions.
The APK pins SHA-256 per ABI. Subsequent sessions reuse the verified private file.
After an SDK upgrade, a saved WebRTC choice authorizes the updated module.
For local testing before a release, see [the module build notes](docs/webrtc.md).
