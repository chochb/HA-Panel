# Native Luxe presentation (experimental)

An opt-in native Android Views presentation inspired by the room rail, artwork and two-row tiles in [ruudmens/home-assistant-dashboard](https://github.com/ruudmens/home-assistant-dashboard). Classic remains the default. No WebView, CSS interpreter or new Gradle dependency is used.

## Configuration

Install both companion changes, then open **HA Panel → Overview → Native Luxe → Edit rooms**. Use room paths from the selected dashboard. Set the dashboard path to scope the configuration; an empty path applies to matching rooms on any dashboard. Save the draft, then select Luxe. Unconfigured rooms retain Classic. Select Classic in the integration or in the device Appearance settings to revert immediately.

[Example configuration](luxe-example.json) uses placeholder entities and images. The editor provides artwork, shortcuts, ordered tile fields and JSON import/export by copying the configuration text. Configuration is stored per display, archived with its settings and sent only to apps advertising `presentation.luxe.version = 1`. The admin WebSocket command is `hapanel/config/luxe` with `device_id` and `config`. A connected device may change only its own `luxe_mode` through the existing authenticated settings endpoint.

Schema version 1 supports up to 24 rooms, 4 shortcuts and 48 tiles per room. Room keys: `image`, `image_on`, `image_night`, `light`, `shortcuts`, `tiles`. Tile keys: `entity`, `name`, `icon`, `image`, `image_on`, `brightness`. Unknown fields, malformed entities, non-HTTP URLs and credential-bearing URLs are rejected. Images may use a HA-relative path such as `/local/luxe/room.webp` or an HTTP(S) URL. Files, scripts and protocol-relative URLs are not accepted.

Omit `tiles` to derive unique entities in dashboard order from standard cards, sections and entity lists. Standard tap/hold/double-tap actions are retained; conditional/visibility-controlled sections and cards are skipped to avoid exposing hidden controls. This mode does not reproduce arbitrary custom card layouts, templates or visibility logic. Use Classic for those views, or supply an explicit tile list. An empty tile list displays just the room artwork.

Room artwork precedence is active-light image, then night image when the light is inactive and `sun.sun` is below the horizon, then base image. Missing variants fall back to the base. Media tiles prefer entity artwork. Use optimized WebP/JPEG assets and only artwork you have permission to use. No third-party artwork or fonts are redistributed by this change; Android system fonts are used. Images are decoded in the background, shared in the existing bounded memory cache, and configured artwork has a 24 MB private HTTP disk cache with a one-hour freshness period and offline fallback. HA image credentials are limited to the same scheme, host and port.

## Interaction and voice

The room rail changes views. The horizontal strip scrolls without triggering room swipes, and native sliders own their drag gestures. At most three configured, visible Luxe rooms are kept warm; Settings and Classic pages are not prebuilt while viewing a Luxe room. Scroll positions are retained per dashboard and room while the app is running. Lights support toggle/brightness, media supports play/pause and volume when available, weather shows temperature/humidity, and climate supports target temperature adjustment and native more-info. Hold a tile for more-info. Offline/unavailable controls give an explicit message instead of implying success.

The microphone button starts the existing HA Assist pipeline; wake-word recognition remains in the same native application. Status indicates listening, processing, answering, disabled or offline; pipeline errors use the existing visible notification. French, English and German labels are included. New French/German translations were automatically generated and need native-speaker review; other app languages use English fallback for new labels.

## Validation and rollout

Run Android `./gradlew testDebugUnitTest assembleDebug`. On the integration, run `python -m pytest -q` and `node --test tests/frontend-i18n.test.mjs`. Pure presentation tests run without Home Assistant; tests requiring the Home Assistant package are skipped when it is absent.

Keep a known-good APK and integration backup before an on-device trial. Validate artwork, all room paths, dimmer/scroll gesture ownership, native more-info, Classic rollback, reconnect and microphone behavior on the target hardware. Build success does not verify acoustic wake-word/STT accuracy. A 24-hour trial and repeated live voice tests are required before treating Luxe as a permanent default.

## X2i trial results (5 December 2026)

Local builds based on Android app 2.34 and integration 1.3.0 were deployed to an Android 11 Shelly Wall Display X2i at 1440 × 720. The three configured rooms were inspected on the physical display. Dimming, zero-to-off, tile scrolling without room navigation, long-press more-info, French/English settings, HA reconnect and Classic → Luxe switching were checked.

Over 30 room changes, click-handler-to-first-draw latency was median 68 ms, 95th percentile 227 ms and maximum 260 ms. Before the bounded Luxe preload policy, the same sample was median 121 ms, p95 294 ms and maximum 464 ms. This measures navigation only, not physical touch latency, steady scrolling FPS or Home Assistant service completion.

Validation: 137 Android unit tests passed; integration Python tests reported 47 passed / 8 skipped (HA-dependent modules are unavailable in the lightweight environment); frontend tests reported 12 passed. Android reported active, unsilenced microphone capture. Acoustic wake-word reliability, repeated French spoken answers and a 24-hour soak remain acceptance work, so this presentation stays experimental and Classic remains the default for new installations.
