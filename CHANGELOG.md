# Changelog – HA Panel app

Per-card details: [changes.json](changes.json). Integration changes:
[HA-Panel-Integration › CHANGELOG](https://github.com/chochb/HA-Panel-Integration/blob/main/CHANGELOG.md).

## 3.4.13b4

Beta. Based on 3.4.13b3. Works with integration 3.1.2 and later.

### Optimisations

- **Fewer short freezes from the M3 calendar card:** the card refreshed itself completely every minute, which blocked the X2 for up to 0.3 s each time. It now only rebuilds when the events or a time-dependent text (today, "in 5 min", running/past) actually change.
- **Fewer short freezes from the clock-weather card:** the forecast strip was rebuilt whenever any watched entity changed, about 0.2 s on the X2. It now stays as it is while the shown forecast is the same (the scroll position is kept too), and the forecast is prepared at most once per minute.
- **Calendar and clock-weather cards rest under the screensaver:** hidden behind a covering screensaver they no longer refresh at all; once the screensaver is gone they catch up within 5 seconds.

## 3.4.13b3

Beta. Based on 3.4.13b2. Works with integration 3.1.2 and later.

### Optimisations

- **Diagnosis of the main thread:** when debug logging is turned on for the integration, the app now also records every 10 minutes for one minute what keeps it busy – CPU time per thread, how long each task of the main loop takes, and samples of what the main thread is doing. A short summary goes to the Home Assistant log, the full record into the device's diagnostics download. Works in the normal release build, also on Android 7/8 displays; it is off as long as debug logging is off.
- **Test environment:** in the emulator the app no longer announces itself on the network as a Bluetooth proxy.

## 3.4.13b2

Beta. Based on 3.4.13b1. Works with integration 3.1.2 and later.

### Bug fixes

- **When HA is down never opened the local controls:** every failed reconnect attempt (every 1–30 s) restarted the waiting time, so the view never opened and *Turn the screen on for it* never woke the display (since 3.4.12b1; the old thermostat option had the same problem). The waiting time now starts with the first drop.

## 3.4.13b1

Beta. Based on 3.4.12. Works with integration 3.1.2 and later.

### Optimisations

- **Less drawing by the clock-weather card:** animated weather icons only redraw when they move by at least about a pixel. The small icons in the forecast strip often stood still for several beats but were redrawn every time anyway – on the X2 about 21 icons ten times per second. The animations look the same. Icons scrolled out of view in the hourly strip (up to 24 entries, about 5 visible on the X2) rest until they are scrolled back into view.

## 3.4.12

*Local controls without Home Assistant, the display as a music player and live camera pictures.*

Stable release of 3.4.11b1–3.4.12b5. Works with integration 3.1.2 and later; relay names, *When HA is down*, the music player and the WebRTC switch in HA need integration 3.3.4 – please update both.

### New features

- **Local controls view:** thermostat, relays and local timers get their own view that works without Home Assistant. Switch relays, start timers (+1 min, stop) and see what the thermostat is doing; a relay used by the thermostat shows as “controlled by the thermostat”. Open it from the settings, with the gesture action *Local controls* or the navigation path `__local`. With *When HA is down › Show local controls* (integration) the view opens on its own after about 2 minutes without Home Assistant and closes when it is back; the screen is only turned on for it if you choose so.
- **Display as music player (Sendspin):** the display can join Music Assistant as a Sendspin player and play in sync with your other Sendspin players. Turn it on per display (*Hardware › Music player*). Finds Music Assistant on its own, pairs with a token or without. Muted while the voice assistant listens or replies. Native player, about 17 MB more memory while idle. Thanks to swglitch (#108).
- **Camera live view over WebRTC (optional):** in the full-screen camera view tap the connection badge and choose *WebRTC* – the picture is practically live (about 0 s behind the camera clock, HLS 2–5 s). New switch *Camera live view (WebRTC)* per display (display settings › System, or in HA); off by default. Turning it on downloads the module (7–12 MB) for your display's architecture, loaded only if its checksum matches the one built into the app; turning it off deletes it. Falls back to HLS if WebRTC fails; cameras that only offer WebRTC (e.g. some doorbells) need the choice once. About 50–100 MB more memory while WebRTC is in use. Thanks to swglitch and jasonkuster (#98, PR #107).
- **Streamline Card:** `custom:streamline-card` is drawn natively – templates from `streamline_templates`, `[[variables]]` with defaults and `_javascript` keys. Not yet: templates from a YAML file and `element` templates (#111).

### Improvements

- **Settings on the display reorganised** like the integration's config page: *Display*, *Functions* and *Device*. On the XL list left, details right; on X2 and NSPanel a tap opens a sub-page.
- **Connection analysis:** with every connection drop the app also reports Wi-Fi band, link speed and a short code (hash) of the access point before and after; the integration recognises roaming from it. Reading only, the access point's address never leaves the display.
- Relay icons like in Home Assistant, shorter gesture status.

### Optimisations

- **Less drawing while music plays:** the wavy line of the M3 media card (and the waves of the M3 vacuum, navigation, humidifier and progress cards, and the M3 clock card) now moves in the shared animation beat – 20 frames per second, 10 on X2 – instead of every screen refresh. Measured on an X2 with music playing: about 11 instead of 60 frames per second while idle. Under the screensaver the media card no longer updates its position every second.

### Bug fixes

- **Settings with a PIN could not be opened by swiping** (since 3.4.8b3): swiping asks for the PIN again.
- **Image entities in *More info*** show the image, like Home Assistant (#110).
- **Navigation to the default dashboard** (`lovelace`, `map` and sub views) opens it on the display (#109).
- **Playlist cover in the music screensaver:** playlists with up to 500 titles (before 100) show their mini cover right away.

Support HA Panel: [GitHub Sponsors](https://github.com/sponsors/chochb) · [Buy Me a Coffee](https://buymeacoffee.com/chochb)

## 3.4.12b5

Beta. Based on 3.4.12b4. Works with any integration.

### Optimisations

- **Less drawing while music plays:** the wavy progress line of the M3 media card (and the waves of the M3 vacuum, navigation, humidifier and progress cards, plus the moving shapes and seconds bar of the M3 clock card) now moves in the shared animation beat – 20 frames per second, 10 on Android 7/8 displays such as the X2 – instead of on every screen refresh. Before, a playing player kept the dashboard drawing at about 60 frames per second even when nobody touched the display. The wave moves at the same speed as before. Under the screensaver the media card no longer updates its position every second, and hidden waves redraw at most once per second.

### Bug fixes

- **Playlist cover in the music screensaver:** playlists with up to 500 titles (before: 100) now show their mini cover right away instead of only the “Playlists” badge until tapped; the origin is fetched once per queue.

## 3.4.12b4

Beta. Based on 3.4.12b3. Works with any integration.

### New features

- **Streamline Card:** `custom:streamline-card` is now drawn natively. Templates come from `streamline_templates` in the dashboard (plus the built-in `example_tile`); `[[variables]]` with `default` and `variables` as a list or an object, and keys ending in `_javascript` (with `states`, `user` and `variables`) are evaluated like in the card and again when an entity they read changes. Not yet: templates from a `streamline_templates.yaml` file and `element` templates (#111).

### Bug fixes

- **Image entities in *More info*:** the dialog of an image entity (e.g. a Wi-Fi QR code) now shows the image, centred and up to the width of the dialog, like Home Assistant (#110).
- **Navigation to the default dashboard:** a *Navigate* action to a dashboard whose path has no “-” – such as the default dashboard `lovelace` – and to its sub views now opens it on the display (back arrow returns); before, nothing happened (#109).

## 3.4.12b3

Beta. Based on 3.4.12b2. The switch in Home Assistant needs integration 3.3.4b3; with an older integration it works on the display alone.

### New features

- **WebRTC per display:** new switch *Camera live view (WebRTC)* in the display settings (System) and on the integration config page (Hardware). Off by default; displays where a camera already uses WebRTC keep it on. Turning it on loads the checked module (7–12 MB) in the background, turning it off deletes it. The module can also be loaded or deleted on its own. While it is off, cameras offer only HLS, and a WebRTC-only camera says that WebRTC is off.

### Bug fixes

- **WebRTC module not found on some builds:** builds without their own GitHub release (and while the latest stable release carries no module) could not download the module. The app now also tries the release that first shipped it; the checksum built into the app still decides.

## 3.4.12b2

Beta. Based on 3.4.12b1.

### Bug fixes

- **Settings with a PIN could not be opened by swiping:** with *Settings on the display › With PIN*, swiping right on the first view did nothing instead of asking for the PIN (since 3.4.8b3). It asks for the PIN again.

Support HA Panel: [GitHub Sponsors](https://github.com/sponsors/chochb) · [Buy Me a Coffee](https://buymeacoffee.com/chochb)

## 3.4.12b1

Beta. Based on 3.4.11b3. Relay names, hiding relays, the gesture action and *When HA is down* need integration 3.3.4b1; with an older integration the new view still works with default names and the old thermostat option.

### New features

- **Local controls view:** thermostat, relays and local timers now have their own view that works without Home Assistant. Switch relays directly on the display, start timers (+1 min, stop) and see what the thermostat is doing. A relay used by the thermostat shows as “controlled by the thermostat”. Open it from the settings, with the new gesture action *Local controls* (no gesture by default) or with the navigation path `__local`. With the new integration setting *When HA is down › Show local controls* (per display, not tied to the thermostat) the view opens on its own after about 2 minutes without Home Assistant and closes again when it is back. The screen is only turned on for it if you choose so; otherwise the view is there once someone wakes the display.

### Improvements

- **Settings on the display reorganised** like the integration's config page: *Display*, *Functions* and *Device*. On large displays (XL) the list is on the left and the details on the right; on smaller displays (X2, NSPanel) a tap opens a sub-page.
- Relay icons like in Home Assistant (electric switch), shorter gesture status.

Support HA Panel: [GitHub Sponsors](https://github.com/sponsors/chochb) · [Buy Me a Coffee](https://buymeacoffee.com/chochb)

## 3.4.11b3

Beta. Based on 3.4.11b2. Works with any integration.

### New features

- **Camera live view over WebRTC (optional):** in the full-screen camera view, tap the connection badge and choose *WebRTC* for that camera on this display. The picture is then practically live (measured on the XL: about 0 s behind the camera clock, HLS 2–3 s). HLS stays the default, nothing changes until you choose. The WebRTC module is not in the app: on first use it is downloaded from the GitHub release for your display's architecture and only loaded if its checksum matches the one built into the app. If WebRTC fails, the app falls back to HLS. *Compatibility mode* helps with distorted pictures. Cameras that only offer WebRTC (e.g. some doorbells) need this choice once. No talkback. About 50–100 MB more memory once WebRTC is in use. Thanks to swglitch and jasonkuster (#98, PR #107).

Support HA Panel: [GitHub Sponsors](https://github.com/sponsors/chochb) · [Buy Me a Coffee](https://buymeacoffee.com/chochb)

## 3.4.11b2

Beta. Based on 3.4.11b1. The music player needs integration 3.3.3b3; with an older integration it stays off.

### New features

- **Display as music player (Sendspin):** the display can join Music Assistant as a Sendspin player and play in sync with your other Sendspin players. Turn it on per display in HA Panel › display › Hardware › Music player. It finds Music Assistant on its own (or use a fixed address), and pairs with the pairing token shown there – or allow it without pairing. While the voice assistant listens or replies, the music is muted and comes back afterwards. Native player (Glassworks Sendspin library, MIT), no web view: about 17 MB more memory while idle and no audio focus held. Thanks to swglitch for the idea and the first version (#108).

Support HA Panel: [GitHub Sponsors](https://github.com/sponsors/chochb) · [Buy Me a Coffee](https://buymeacoffee.com/chochb)

## 3.4.11b1

Beta. Based on 3.4.10. Works with any integration; the new Wi-Fi details are used by integration 3.3.3b1.

### Improvements

- **Connection analysis, Wi-Fi details:** with every connection drop the app also reports the Wi-Fi band (2.4/5/6 GHz), the link speed and a short code of the access point before and after the drop. The code is a hash – the access point's address never leaves the display. A different access point after the drop means the display roamed. Reading only, no Wi-Fi setting is changed.

Support HA Panel: [GitHub Sponsors](https://github.com/sponsors/chochb) · [Buy Me a Coffee](https://buymeacoffee.com/chochb)

## 3.4.10

**Happy New Year!** – *Users and modes on every display, a connection check and the Xiaomi vacuum map.*

Stable release of 3.4.9b1–3.4.10b3 plus the connection analysis. Works with integration 3.1.2 and later; users, modes, the circle on the display and the shared gesture list need integration 3.3.2 – please update both.

### New features

- **Users and modes on the display:** the active mode and user appear as a circle – a coloured ring with the mode's icon, the user's picture in the middle – or as a badge at the front of the badge row. Tapping opens *Mode and user* or cycles through; switching to a user with more rights asks for the PIN. The user's settings (dashboard, theme, screensaver, calendars and to-dos, voice and more) come from the integration and apply right away.
- **Circle per place:** dashboard, screensaver and music screensaver each have their own settings (show, show as circle or badge, shows mode/user/both, position, placement, size, tap). In the screensaver *In the image* makes it a field of the layout, *On the edge* puts it close to the screen edge; in the music screensaver clock, weather, cover and live badges make room for it.
- **End the user:** back to *No user* after the screensaver or when presence reports that nobody is there.
- **Xiaomi Vacuum Map Card** (`custom:xiaomi-vacuum-map-card`, [#99](https://github.com/chochb/HA-Panel/issues/99)): native like lovelace-xiaomi-vacuum-map-card – map from a camera or image (with crop), calibration, presets with conditions (e.g. one per floor), room selection, zones (add, move, resize, delete), points and go to, predefined zones and points, repeats, service call templates of all 20 vacuum platforms, pinch zoom and pan with lock. Not yet: path, tiles and icons.
- **Connection analysis:** when the connection to Home Assistant drops, the app reports how many seconds after "screen on" it happened and the Wi-Fi signal; the Wi-Fi signal is also part of the measurements every 60 s. Integration 3.3.2 uses this to tell drops after waking up and drops caused by weak Wi-Fi apart and suggests a fix as a repair.

### Improvements

- **Screensaver gestures from the shared gesture list:** swipes with one to three fingers and double tap, with all actions of the dashboard gestures plus the photo actions.
- **Badge rows make room for the circle**, also scrolling ones in the header; without a title bar the circle sits at the very top.

### Optimizations

- **Logbook card:** as in Home Assistant, a long message takes at most 60 % of the width and wraps, the name is shortened with "…"; entries written with `logbook.log` show the name they were logged with (Home Assistant frontend 20261230.0).

### Bug fixes

- **Covers without position:** *Open* is only disabled for an open cover that cannot be stopped; a cover stopped partway keeps *Open* usable (Home Assistant frontend 20261230.0). Applies to the open/close tile feature, entities rows, more-info and Bubble Card covers.
- **Logbook card:** a long message no longer squeezes the name to nothing and pushes the arrow out of the row.

Support HA Panel: [GitHub Sponsors](https://github.com/sponsors/chochb) · [Buy Me a Coffee](https://buymeacoffee.com/chochb)

## 3.4.10b3

Beta. Contains 3.4.10b2 (needs integration 3.3.2b1 or newer for the new settings).

### New

- **Xiaomi Vacuum Map Card** ([#99](https://github.com/chochb/HA-Panel/issues/99)), stage 2: the mode button now also offers zones, points and go to – from `map_modes` or the platform's templates (e.g. Dreame: clean zone, clean spot, go to). Zones: add with **+**, drag to move, resize with the corner handle, delete with ×, size in metres. Points and go to: tap the map to set the point, then start (or right away with `run_immediately`). Predefined zones and points (`PREDEFINED_RECTANGLE`, `PREDEFINED_POINT`, also from entities) can be selected like rooms. `coordinates_rounding` and `coordinates_to_meters_divider` are honoured. Not yet: path (`MANUAL_PATH`), `tiles`, `icons`.

Support HA Panel: [GitHub Sponsors](https://github.com/sponsors/chochb) · [Buy Me a Coffee](https://buymeacoffee.com/chochb)

## 3.4.10b2

Beta. Contains 3.4.10b1 (needs integration 3.3.2b1 or newer for the new settings).

### Bug fixes

- **Xiaomi Vacuum Map Card** ([#99](https://github.com/chochb/HA-Panel/issues/99)): with `map_locked: true` the lock button shows the locked state right away and the zoom buttons stay hidden; before, it showed an open lock until it was tapped twice.

## 3.4.10b1

Beta. Based on 3.4.9b3, needs integration 3.3.2b1 or newer for the new settings.

### Improvements

- **On the display (mode and user circle):** dashboard, screensaver and music screensaver each have their own settings: show, show as (circle or badge), shows (mode, user or both), also without mode and user, position, placement, size and tap.
- **Screensaver:** placement "In the image" keeps the circle as a field in the grid (as before); "On the edge" puts it close to the screen edge and keeps its grid field free, so nothing is covered. In the top row, other content of the same grid field starts below the circle.
- **Music screensaver:** the circle can sit in any of the eight outer positions (the middle belongs to the cover). Clock, weather, cover and live badges make room for it instead of being covered.

Support HA Panel: [GitHub Sponsors](https://github.com/sponsors/chochb) · [Buy Me a Coffee](https://buymeacoffee.com/chochb)

## 3.4.9b3

Beta. Contains 3.4.9b2 (needs integration 3.3.0b1).

### Bug fixes

- **Logbook card:** a long message no longer squeezes the name to nothing and pushes the arrow out of the row. As in Home Assistant, the message takes at most 60 % of the width and wraps, the name is shortened with "…".

## 3.4.9b2

Beta. Contains 3.4.9b1 (needs integration 3.3.0b1).

### Bug fixes

- **Xiaomi Vacuum Map Card** (#99): pinch zoom works – two fingers on the map no longer count as an app gesture. Switching floors loads the new floor's map image: the camera image is reloaded whenever its picture or attributes change (not only its state) and once more three seconds after the preset changes.
- **Covers without position:** *Open* is only disabled for an open cover that cannot be stopped. A cover with stop that was stopped partway also reports *open*, so *Open* stays usable – as in Home Assistant frontend 20261230.0. Applies to the open/close tile feature, entities rows, more-info and Bubble Card covers.
- **Logbook card:** entries written with `logbook.log` for an entity show the name they were logged with instead of the entity name, as in Home Assistant frontend 20261230.0. Automation and script runs keep the entity name.

## 3.4.9b1

**Make yourself at home** – *Users and modes on every display, a rebuilt settings page and a wiki with pictures.*

Beta. Contains stable 3.4.8 and 3.4.8b4 (Xiaomi Vacuum Map Card). Needs integration 3.3.0b1 – please update both: users, the circle on the display and the shared gesture list only work together.

### New

- **Users and modes on the display**: the active mode and user appear as a circle – a coloured ring with the mode's icon, the user's picture in the middle – or as a badge at the front of the badge row. Tapping opens *Mode and user* or cycles through; switching to a user with more rights asks for the PIN. With the default mode and no user nothing is shown, unless *Also without mode and user* is on. The user's settings (dashboard, theme, screensaver, calendars and to-dos, voice and more) come from the integration and apply right away.
- **Circle in the screensaver**: a field of the screensaver layout with its own position and size, optionally in the music screensaver's large view next to the live badges. In the dashboard without a title bar it sits at the very top; badge rows in the header, also scrolling ones, make room for it.
- **End the user**: back to *No user* after the screensaver or when presence reports that nobody is there.
- **Screensaver gestures from the shared gesture list**: swipes with one to three fingers and double tap, with all actions of the dashboard gestures plus the photo actions.
- **Xiaomi Vacuum Map Card** (`custom:xiaomi-vacuum-map-card`, [#99](https://github.com/chochb/HA-Panel/issues/99)), stage 1 from 3.4.8b4: map from a camera or image (with crop), calibration, presets with conditions, room selection, repeats, service call templates of all 20 vacuum platforms, pinch zoom and pan. Not yet: zones, points, go to, path, tiles and icons.

## 3.4.8b4

Beta. Contains 3.4.8b3 (its actions and speech gain need integration 3.2.9b1); the new card works with integration 3.1.2 and later.

### New

- **Xiaomi Vacuum Map Card** (`custom:xiaomi-vacuum-map-card`, [#99](https://github.com/chochb/HA-Panel/issues/99)), stage 1: native like lovelace-xiaomi-vacuum-map-card – map from a camera or image (with crop), calibration from the camera, an entity, own 3/4 calibration points, identity or the platform, presets with conditions (e.g. one per floor), room selection with outline, icon and label, repeats (×N), start button or run immediately, service call templates of all 20 vacuum platforms of the original, pinch zoom and pan with lock and zoom buttons. Not yet: zones, points, go to, path, tiles and icons.

## 3.4.8

**Who's at the door?** – *Camera and views on command, louder answers, compass and horizon.*

Stable release of 3.4.8b1–3.4.8b3. Works with integration 3.1.2 and later; the two new actions and the speech gain need integration 3.2.9, integration 3.2.9 recommended.

### New features

- **Action `hapanel.show_camera`** ([Int#73](https://github.com/chochb/HA-Panel-Integration/issues/73)): an automation shows a camera's live picture full screen over the current view and turns the screen on, e.g. the door camera when someone rings. Tapping closes it, `duration` closes it by itself, a new call replaces it, and `notify` with `clear_notification` and the same `tag` closes it, e.g. once the door was opened.
- **Action `hapanel.navigate`** ([Int#72](https://github.com/chochb/HA-Panel-Integration/issues/72)): an automation opens a view on the display, like a card's navigate action; optionally the display goes back to where it was after `return_after`.
- **Compass Card** (`custom:compass-card`, [#96](https://github.com/chochb/HA-Panel/issues/96)): native like compass-card 4.0.0 – compass dial with arrow, circle, image or icon indicators per sensor, header with title and icon, values with units, north offset, tick marks, cardinal letters in the card language, colours and sizes per value band (`dynamic_style`), background image and `unknown_direction`.
- **Horizon Card** (`custom:horizon-card`, [#97](https://github.com/chochb/HA-Panel/issues/97)): native like lovelace-horizon-card 1.5.3 – sun and moon on the day curve with dawn, sunrise, solar noon, sunset, dusk, azimuth/elevation, moon phase, moonrise/moonset, all field toggles, own location and time zone or the Home Assistant location, 39 languages.

### Improvements

- **Louder voice replies per display** ([#100](https://github.com/chochb/HA-Panel/pull/100), thanks @swglitch): spoken replies and announcements can be made 0–15 dB louder (*Voice assistant › Output*, integration 3.2.9). Only the reply's own player is amplified; music, timers and system volume stay as they are.

### Bug fixes

- **iframe and web cards** ([#101](https://github.com/chochb/HA-Panel/issues/101)): a touch that starts inside the page stays with the page, so horizontal sliders in your own HTML work. With nothing to swipe to (only one view), the view no longer moves with the finger.
- **Compass Card:** the value line no longer sits almost on top of the direction – text lines use Home Assistant's line height.

## 3.4.8b3

Beta. Contains 3.4.8b2. The two actions and the speech gain need integration 3.2.9b1.

### New

- **Action `hapanel.navigate`** ([Int#72](https://github.com/chochb/HA-Panel-Integration/issues/72)): opens a view on the display from an automation, like a card's navigate action. Optionally goes back to where the display was after `return_after`.
- **Action `hapanel.show_camera`** ([Int#73](https://github.com/chochb/HA-Panel-Integration/issues/73)): shows a camera's live picture full screen over the current view and turns the screen on. Tapping closes it, `duration` closes it by itself, a new call replaces it, and `notify` with `clear_notification` and the same `tag` closes it.
- **Speech gain per display** ([#100](https://github.com/chochb/HA-Panel/pull/100), thanks @swglitch): spoken replies and announcements can be made 0–15 dB louder (Voice Assistant › Output). Only the reply's own player is amplified; music, timers and system volume stay as they are.

### Bug fixes

- **iframe card** ([#101](https://github.com/chochb/HA-Panel/issues/101)): a touch that starts inside an iframe or web card stays with the page, so horizontal sliders in your own HTML work. With nothing to swipe to (only one view), the view no longer moves with the finger.

## 3.4.8b2

Beta. Contains 3.4.8b1.

### Bug fixes

- **Compass Card:** the value line (e.g. a value sensor under the direction) no longer sits almost on top of the direction – text lines use Home Assistant's line height.

## 3.4.8b1

Beta. Based on stable 3.4.7. Works with integration 3.1.2 and later.

### New

- **Compass Card** (`custom:compass-card`, [#96](https://github.com/chochb/HA-Panel/issues/96)): native like compass-card 4.0.0 – compass dial with arrow, circle, image or icon indicators per sensor, header with title and icon, values with units, north offset, tick marks, cardinal letters in the card language, dynamic colours/sizes per value band (`dynamic_style`), background image and `unknown_direction`.
- **Horizon Card** (`custom:horizon-card`, [#97](https://github.com/chochb/HA-Panel/issues/97)): native like lovelace-horizon-card 1.5.3 – sun and moon on the day curve with dawn, sunrise, solar noon, sunset, dusk, azimuth/elevation, moon phase, moonrise/moonset, all field toggles, own latitude/longitude/elevation/time zone or the Home Assistant location, 39 languages.

## 3.4.7

**Who set that timer?** – *Timers on every display, voice on every speaker.*

Stable release of 3.4.7b1–3.4.7rc3. Works with integration 3.1.2 and later; integration 3.2.8 is recommended (speaker output, ringtones, timers of other services, the timer list per display and the new mode settings are set up there).

### New features

- **Voice replies, announcements and timer ends on a speaker:** with a speaker chosen for the display (HomePod, Sonos, Music Assistant …), answers and announcements play there instead of, or together with, the display. Follow-up questions start once the speaker has finished, also with voice via ESPHome. If the speaker can't play, the display plays and rings itself.
- **Timer ringtones and ring duration:** ten alarm tones (Android Open Source Project, Apache 2.0), the Home Assistant Voice PE timer tone (CC BY 4.0) or your own sound file. Ring duration short (3×), 30 s, 1, 2 or 5 minutes, or until confirmed.
- **Stop the ringing by voice:** while a timer rings, say *Stop* or the wake word – the ringing ends on every display and on the speaker, without starting a conversation. This also works when only the speaker rings and the display stays silent.
- **Timers of other services:** timers from timer helpers, other timer lists, Google Home, Alexa, end-time sensors and the like appear as live activity, badge and end message like your own. The live activity only shows the buttons the source supports.
- **Pause and resume a running timer:** the timer's live activity now has *+5 min*, *Time left …*, *Pause*/*Resume* and *Stop*. Timers from Home Assistant pause there, so every display, timer card and phone follows; local timers pause in the app and stay paused after a restart.
- **Timers through the display's timer list:** *Start timer* (gesture, key, settings page) creates the timer in the display's timer list in Home Assistant, the central place for all timers – visible in timer cards and on phones. Without a connection or timer list the timer runs locally as before. After reconnecting, timers that ended in the meantime disappear instead of hanging at 0:00.
- **Tap on the timer:** *Show buttons* (default), *Card as pop-up*, *Open page* or *More info*, per display.
- **Tone after speaking:** optional short tone on the display as soon as Home Assistant has detected the end of your sentence, so you know the assistant is working – also when answers come from a speaker. Two new tones: *Got it* and *Soft*.
- **M3 Tasks Card** (`custom:m3-tasks-card`) and **AppleHAsync Reminders Card** (`custom:apple-hasync-reminders-card`): to-do lists natively, with notes, due date, adding, editing and deleting tasks; for Apple Reminders lists also priority, flag, location, repeat, link and tags.
- **Section background** ([#94](https://github.com/chochb/HA-Panel/issues/94)): the section option `background` is drawn like in Home Assistant – a rounded panel behind the section's cards, theme colour or `color`/`opacity`; neighbouring sections line up with it.

### Improvements

- **Timers ring in every mode:** a timer that ends rings, wakes the display and shows its message like an alarm clock, also in *Do not disturb* and *Sleep* – unless the mode says *Rings on: Nowhere* (integration 3.2.8).
- **Timer badge with seconds:** a running timer counts down with seconds (*4:05*, from one hour *1:02:03*).
- **Screensaver: more room between the clock and now playing** when both sit in the same position. (Suggestion from the community forum)
- **Voice timers: names like “den” or “meinen”** (misrecognised “den Timer auf 3 Minuten”) are treated as a timer without a name.
- **Keyboard:** on Android 8–10 the keyboard no longer covers M3 sheets, and text fields in cards scroll above it.

### Optimizations

- Shorter log noise: the performance line for live Grafit cards is only written while a card is visible, so the Android log keeps more history for diagnosis.

### Bug fixes

- **Voice over ESPHome after a restart:** if Home Assistant reconnected without subscribing to voice again, commands silently went nowhere. The app now notices it, shows “Voice assistant not ready, reconnecting” and lets HA reconnect.
- **Speaker announcements no longer open the *Now playing* screensaver:** a player counts as playing music only after 10 s of continuous playback, and never while the display's own reply, announcement or timer end plays on it.
- **Clock-weather card: night icons without `sun_entity`** ([#95](https://github.com/chochb/HA-Panel/pull/95), thanks @RReverser).
- **Now playing with Music Assistant provider instances** (`spotify--…://`): album, playlist or station badge, mini cover and queue show again ([#93](https://github.com/chochb/HA-Panel/pull/93), thanks @swglitch).

### Known issues

- **Ambient videos on weak displays:** on the Shelly X2 a video loop takes about three quarters of a CPU core and the display gets a few degrees warmer. If that is too much, set *Video quality › Still images only*.

## 3.4.7rc3

Beta. Contains 3.4.7rc2. Needs integration 3.2.8rc4 for the setting below.

### New

- **Tone after speaking:** optional short tone on the display as soon as Home Assistant has detected the end of your sentence, so the wait until the answer is filled – it always plays on the display, also when answers come from a speaker. Played only after the microphone has stopped sending, never while voice is paused. Two new tones for it: *Got it* and *Soft*.
- **Timers of other services** (integration 3.2.8rc4): timers from timer helpers, other timer lists, Google Home, Alexa, end-time sensors and the like appear as live activity, badge and end message like own timers. The live activity shows only the buttons the source supports (e.g. none for a dishwasher end time, only *Stop* for Google timers).

## 3.4.7rc2

Beta. Contains 3.4.7rc1. Needs integration 3.2.8rc3 for the fix below.

### Bug fixes

- **Stop by voice when only the speaker rings:** if a timer rings only on the speaker (the display stays silent), the display now also listens for *Stop* and the wake word for as long as the speaker rings, and the ringing ends everywhere.

## 3.4.7rc1

Beta. Works with integration 3.1.2 and later; ringtones and ring duration from the configuration page need integration 3.2.8rc2. Contains 3.4.7b9. Timers of other displays on their speaker and the presence rule need integration 3.2.8rc2.

### New features

- **Timer ringtones:** ten alarm tones (Android Open Source Project, Apache 2.0) plus the Home Assistant Voice PE timer tone (CC BY 4.0), or your own sound file, besides the existing short tones.
- **Ring duration:** short (3×), 30 s, 1, 2 or 5 minutes, or until confirmed.
- **Stop the ringing by voice:** while a timer rings, say *Stop* (built-in model as on the Voice PE) or the wake word – the ringing ends on every display and on the speaker, without starting a conversation. Integration 3.2.8rc2 reports it as `hapanel_timer_acknowledged`.

## 3.4.7b9

Beta. Works with integration 3.1.2 and later. Contains 3.4.7b8.

### Bug fixes

- **Speaker announcements no longer open the *Now playing* screensaver:** Home Assistant does not mark an announcement on a player – Music Assistant reports *playing* with the last track's title while it speaks. The screensaver (auto on, *Now playing* view and *Playback* row) now counts a player as playing music only after 10 s of continuous playback, and never while the display's own voice reply, announcement or timer end plays on its speaker. Music that was already playing stays on screen.

## 3.4.7b8

Beta. Works with integration 3.1.2 and later. Contains 3.4.7b7; *Pause*/*Resume* on timers from Home Assistant needs integration 3.2.8b5.

### Changes

- **Voice replies, announcements and timer ends on a speaker:** with a speaker chosen for the display (integration 3.2.8b8, *Voice assistant › Output* and card *Timer*), answers and announcements play there instead of, or together with, the display; follow-up questions start once the speaker has finished (also with voice via ESPHome). With *Timer end on: Speaker* a local timer does not ring on the display, the speaker does. If the speaker cannot play, the display plays and rings itself.
- **Timer badge with seconds:** a running timer's badge now counts down with seconds (e.g. *4:05*, from one hour *1:02:03*), like a paused one, instead of whole minutes.

### Bug fixes

- **Clock-weather card: night icons without `sun_entity`:** the card falls back to `sun.sun` like the original, but the panel did not follow it, so day icons could stay at night. ([#95](https://github.com/chochb/HA-Panel/pull/95), thanks @RReverser)
- **Now playing screensaver with Music Assistant providers:** sources like `spotify--Y8WNHzSC://…` (provider instance IDs) are recognized, so the album, playlist or station badge, mini cover and queue show again. ([#93](https://github.com/chochb/HA-Panel/pull/93), thanks @slawekwawrzyniak-glitch)

## 3.4.7b7

Beta. Works with integration 3.1.2 and later. Contains 3.4.7b6; *Pause*/*Resume* on timers from Home Assistant needs integration 3.2.8b5.

### New features

- **Pause and resume a running timer:** tapping a timer's live activity now shows *+5 min*, *Time left …*, *Pause* (or *Resume* while paused) and *Stop*. Timers from the timer list pause in Home Assistant, so every display, timer card and phone follows; local timers pause in the app, stay paused after an app restart and show as paused on mirroring displays. Mirrored timers of other displays pause the original. The four buttons share the width so they fit on small displays.

### Changes

- **Screensaver: more room between the clock and now playing:** when the playing title sits in the same position as the clock (e.g. both centred), it now has more space above it instead of sticking to the clock or weather line. Several players and now playing in its own position keep the tight spacing. (Suggestion from the community forum)
- **Voice timers: names like “den” or “meinen”** (Assist misrecognition of “den Timer auf 3 Minuten”) are shown like a timer without a name – live activity, end notification and timer-list card. Real names stay.

## 3.4.7b6

Beta. Works with integration 3.1.2 and later. Contains 3.4.7b5; best together with integration 3.2.8b4.

### New features

- **Section background** (sections view): the section option `background` is drawn like in Home Assistant – a rounded panel behind the section's cards, `true` for the theme colour (`--ha-section-background-color`, otherwise `--secondary-background-color`) or `color` and `opacity` (default 50 %). Sections next to one with a background line up with it. Also in the sidebar. ([#94](https://github.com/chochb/HA-Panel/issues/94))

### Changes

- **Occasion animations removed for now:** the occasion animations from 3.4.7b4 (screensaver and dashboard) are taken out again, together with the Lottie library. The focus is now on improving existing features, fixing bugs and usability; the animations may come back later.

## 3.4.7b5

Beta. Works with integration 3.1.2 and later; starting timers through the timer list and *Tap on the timer* need integration 3.2.8b3 (and Home Assistant 2026.12 for displays without ESPHome mode). Contains 3.4.7b4.

### New features

- **Timers through the display's timer list:** *Start timer* (gesture, key, settings page) now creates the timer in the display's timer list in Home Assistant, the one central place for all timers. It comes back like a voice timer (live activity, end notification, sound, other displays) and is visible everywhere the timer list is shown, e.g. in timer cards and on phones. Without a connection, without a timer list, or if Home Assistant does not answer within 5 seconds, the timer runs locally in the app as before.
- **Tap on the timer:** follows the display's setting (integration › *Timers & live activities › Timer*): *Show buttons* (default, as before), *Card as pop-up* (`timer-list`, `custom:m3-timer-card`, … with the timer list, settings from the first card of this type in the dashboard), *Open page* or *More info*. Local timers always show the buttons.
- **Timers stay in step with the timer list:** after reconnecting, timers that ended or were stopped in the meantime (or are gone after a Home Assistant restart) disappear from the display instead of hanging at 0:00 (integration 3.2.8b3). Timers from the timer list show their duration instead of „Voice timer“.
## 3.4.7b4

Beta. Works with integration 3.1.2 and later; *Occasion animations* need integration 3.2.8b2. Contains 3.4.7b3.

### New features

- **Occasion animations in the screensaver:** now and then a short, funny animation over the clock or photos – a snowman in winter, fireworks on New Year's Eve, the Easter bunny, pumpkins and bats for Halloween, Santa Claus in Advent and at Christmas, confetti at carnival, cake and confetti on birthdays with “Happy birthday, Anna!” (names from the birthday calendars chosen in the integration). The first one comes shortly after the screensaver starts, then every few minutes (*Interval*); not at night (except the New Year's Eve fireworks) and not in *Do not disturb* or *Sleep*. The animations sit in a free corner, never over the clock, take no touch and are removed completely after playing. Settings and *Test animation* in the integration under Screensaver › Occasion animations.
- **Occasion animations over the dashboard:** with *Also over the dashboard* (integration) they also play over the dashboard page while the screensaver is off, on their own interval (default 60 min): only characters in a corner or across the screen, no full-screen effects, taps go through to the dashboard. Never two at once; with the music screensaver they sit small at the top right; while a weather animation runs, full-screen effects are skipped. If animations are turned off in Android, they are skipped (note in the app log).

## 3.4.7b3

Beta. Works with integration 3.1.2 and later. Contains 3.4.7b2.

### Bug fixes

- **Voice over ESPHome after an app restart:** shortly after a Home Assistant restart, HA could reconnect to the display without subscribing to voice again (HA log: „esphome.assist_satellite has already been setup“). The wake word still reacted, but the command silently went the old way through the integration, and nothing answered. The app now notices the missing subscription and lets HA reconnect (after 30 s, then with growing gaps up to 8 min). A wake word in that state shows „Voice assistant not ready, reconnecting“ instead of a listening tone, and starts the reconnect right away.

### Optimizations

- **Shorter log noise:** the performance line for live Grafit cards is only written when a card is visible (otherwise once a minute in summary), so the Android log keeps more than a few minutes of history for diagnosis.

## 3.4.7b2

Beta. Works with integration 3.1.2 and later; *Timer end sound* per mode needs integration 3.2.8b1. Contains 3.4.7b1.

### Improvements

- **Timers ring in every mode:** a timer that ends now sounds, wakes the display and shows its message like an alarm clock, also while all notifications are muted (*Do not disturb*, *Sleep*). This only applies when a *Timer end sound* is set; with the sound off (for the display or in a mode, integration 3.2.8b1) a muted display stays silent. Notifications muted one by one stay silent too.

## 3.4.7b1

Beta. Works with integration 3.1.2 and later.

### New features

- **M3 Tasks Card** (`custom:m3-tasks-card`, also `custom:m3-tasks-card-vorab`): a to-do list in the M3 look, natively. Each row shows notes and due date; the check mark completes a task, tapping the row opens a sheet to edit title, notes, due date and time, or delete (with confirmation). The „+“ field adds a task directly, or opens the sheet when empty. Options `entity`, `name`, `icon`, `sort_by`, `show_header`, `show_add`, `show_notes`, `show_completed`, `accent_color` and the usual M3 look options.
- **AppleHAsync Reminders Card** (`custom:apple-hasync-reminders-card`): the same lists in Home Assistant's look, with open and completed sections and an edit dialog. Options `entity`, `title`, `display_order`, `hide_completed`, `hide_create`, `hide_notes`; texts in English and German.
- **Apple Reminders fields:** for lists of the AppleHAsync integration both cards also show priority, urgent, flag, location, repeat, link and tags, and can change priority and link. Other to-do lists show what the list supports. Only changed fields are written; if writing fails, the sheet stays open with a short message and a check mark springs back. If the integration can't be reached, notes are shown without the field lines below them.

### Improvements

- **Keyboard:** on Android 8–10 the keyboard no longer covers M3 sheets, and text fields inside cards scroll above the keyboard.

## 3.4.6

Stable release of 3.4.6b1–3.4.6rc4. Works with integration 3.1.2 and later; integration 3.2.7 is recommended (the new screensaver, touch area and timer options are set up there, and mirroring, *Start timer* and the timer end notification need it).

### New features

- **Voice timers as live activities:** a timer set by voice no longer puts its own dark pill over the dashboard. It appears like every other live activity – as a bar under the header or as a live badge – with name, countdown and progress, also on the screensaver. Tapping it shows *+5 min*, *Time left …* (slider, sets the remaining time) and *Stop*; the integration changes the running HA timer directly. Swiping it away collapses it into a badge, the timer keeps running.
- **Timer end on the display:** the end comes as a notification on the display the timer was set on, with the display's timer settings (notification, sound, ringing until confirmed, glowing edge). Tapping or swiping it confirms it on every display.
- **Local timers without voice and without HA:** gesture/key function *Start timer* and a *Start timer* row on the display's settings page. The timer runs entirely in the app – also without a connection to Home Assistant – with the same live activity and buttons, and survives an app restart. Automations start it with the integration action *Start timer* or the blueprint *HA Panel – Timer*; the end fires `hapanel_timer_finished`.
- **Timers of other displays:** with *Show timers of other displays* (integration) a timer running on another display appears with the same live activity and buttons; the buttons change the timer where it runs.
- **Screensaver source „Ambient“** (HP-153): calm Pixabay scenes as video loops and/or still images (clouds, sea, forest, aerial views, starry sky …), optionally following weather and time of day. Videos play muted in a loop and cross-fade like photos (device cache up to 300 MB, 720p on weak displays, otherwise 1080p); animated weather can run on the glass over the video.
- **Screensaver „Dashboard page“: first tap switches** ([#90](https://github.com/chochb/HA-Panel/issues/90), off by default): the first tap on a card acts right away (e.g. switches a light) and ends the screensaver at the same time.
- **Screensaver „Dashboard page“: weather on the glass** (off by default): the moving glass weather of the photo screensaver lies over the dimmed dashboard page; taps still reach the page. Weaker displays (Android < 9) draw half the particles at 20 fps.
- **Timer Bar Card** (`custom:timer-bar-card`, [#91](https://github.com/chochb/HA-Panel/issues/91)): the remaining time of a timer as a bar, natively – single entity or card with `entities`, the usual bar/layout/format options and tap actions; besides HA timers any entity with `active_state` and `duration`/`start_time`/`end_time`/`remain_time`. Not yet: `mushroom`, `modifications`, `header_entity`, `bar_icon`.
- **Larger touch area around small controls** (HP-157): a tap just next to a chip, badge, tile button or navigation bar counts as a tap on that element. *Normal* (default, at least 48 dp), *Large* (64 dp) or *Off*, per display.
- **HOMEii Music Flow 6.5.2** ([#92](https://github.com/chochb/HA-Panel/issues/92)): `active_player_helper_follow` – a change of the active player helper selects that player in the card.

### Improvements

- **M3 media card like in the browser** (m3-cards 2.20): compact progress row with time, wave and remaining time (or „Live“), „+N“ next to the device name, `collapsible` (with `default_collapsed`, `fold_when_idle`, `collapse_state_entity`), live wave for streams, times past an hour like the original, `active_fill` with the cover colour.
- **Button card sized like Home Assistant:** padding, icon size (40 % of the width), fonts and default grid size (6×2, icon only 3×1) as in HA. Layouts with buttons can get taller.
- **Screensaver weather photos** (HP-156): the forecast photo is gone – weather photos always show the current weather.
- **New notification options:** `behavior: duration` on an action (slider card, event carries `duration`), `actions_visible`, `edge_glow`, `sound_repeat` (up to 200, every 3 s), `sound: alarm | blip | chime | computer | robot | click`. Tapping a live activity without its own action shows or hides its buttons.

### Optimizations

- The ambient video pauses while the playback screensaver covers it completely.
- Weather on the glass over the dashboard page draws fewer particles at a lower frame rate on weaker displays.

### Bug fixes

- **Memory kept growing with cards inside other cards** ([#88](https://github.com/chochb/HA-Panel/issues/88)): cards that a parent card rebuilds (cards in `custom_fields` of a button-card, entity filter, automatic area groups, M3 detail/navigation cards) kept every old copy until the view was rebuilt – e.g. a mini-graph-card inside a button-card could pile up hundreds of copies. Old copies are now released.
- **Screensaver events & to-dos stayed empty after a Home Assistant restart:** rejected calendar/to-do subscriptions are now retried (after 10 s, then up to every 5 minutes).
- **Timer list / voice satellite unavailable after an HA restart:** if Home Assistant opens the ESPHome connection but never finishes setting it up, the display closes it after 2 minutes and HA reconnects.
- **ESPHome voice:** changing a wake word no longer resets wake word 2 to „No wake word“; wake word verification follows the change right away.
- **stack-in-card with `mode`** ([#86](https://github.com/chochb/HA-Panel/issues/86)): no longer breaks the dashboard check in the integration.

### Known issues

- **Memory growth** ([#88](https://github.com/chochb/HA-Panel/issues/88)): the fix above removes one cause (cards inside cards that a parent rebuilds). In the original report the mini-graph-cards sit directly in horizontal stacks, which this fix does not touch – that case is still being checked.
- **Ambient videos on weak displays:** on the Shelly X2 a video loop takes about three quarters of a CPU core (photos about half) and the display gets a few degrees warmer. If that is too much, set *Video quality › Still images only*.

## 3.4.6rc4

Release candidate. Works with integration 3.1.2 and later; mirroring, the action *Start timer* and the event `hapanel_timer_finished` need integration 3.2.7b3.

### New features

- **Local timers without voice and without HA:** new gesture/key function *Start timer* and a *Start timer* row on the display's settings page (Notifications card). A slider picks the duration, the timer runs entirely in the app – also without a connection to Home Assistant – as the same live activity as a voice timer, with *+5 min*, *Time left …* and *Stop*. It survives an app restart.
- **Timer end on the display itself:** a local timer ends with the same end notification as a voice timer, following the display's timer settings (notification, sound, ringing, glowing edge). If HA is reachable the app reports the end (event `hapanel_timer_finished`).
- **Timers of other displays:** with *Show timers of other displays* (integration) a timer running on another display appears with the same live activity and buttons, the display name underneath. The buttons change the timer where it runs.
- **Start from automations:** the integration action *Start timer* (and the blueprint *HA Panel – Timer*) starts the same local timer.

### Bug fixes

- **Timer list / voice satellite unavailable after an HA restart:** if Home Assistant opens the ESPHome connection but never finishes setting it up (a race in HA during startup), the display now closes that connection after 2 minutes and HA reconnects by itself. Before, the timer list and the satellite stayed unavailable until the next disconnect.

## 3.4.6rc3

Release candidate. Works with integration 3.1.2 and later; the timer buttons in a running timer need integration 3.2.7b1.

### Improvements

- **Change a running voice timer:** tapping the live activity of a running timer (bar, expanded badge or on the screensaver) shows *+5 min*, *Time left …* (slider card, sets the remaining time) and *Stop*. Before, buttons only appeared once the timer had ended. In general, tapping a live activity without its own tap action or entity now shows or hides its buttons; on the screensaver they show right away.
- **Timer end sound per display:** the integration can now switch the display sound at the timer end off or pick it (system sound, alarm or one of the voice assistant tones).
- **Timer end without buttons:** an ended timer is done – the end notification (integration 3.2.7b1) only shows that it has ended. Tapping or swiping it confirms it and it disappears on every display; extending is done while the timer is running.

### New notification options

- `sound_repeat` up to 200 (every 3 s, i.e. 10 min) – the integration's *until confirmed* ringing; tapping or swiping the notification ends it.
- `sound: alarm` plays the alarm sound (about 3 s), `sound: blip | chime | computer | robot | click` one of the voice assistant tones.

## 3.4.6rc2

Release candidate. Works with integration 3.1.2 and later; the timer end notification needs integration 3.2.6b9.

### Improvements

- **Voice timers as live activities:** a timer set by voice (e.g. "pizza timer 5 minutes") no longer puts its own dark pill top right over the dashboard. It now appears like every other live activity – as a bar under the header or as a live badge, depending on *Notifications › Live activities* – with name, countdown and progress, also on the screensaver. Swiping it away collapses it into a badge; the timer keeps running. Paused timers show the time left.
- **Timer end as notification with buttons:** the big message in the middle of the screen is gone. The integration now sends the end as a live notification to the display the timer was set on, with *+5 min*, *Duration …* (small card with a slider) and *Done*. The same buttons work in any notification from automations, scripts or the blueprint.
- **Buttons on the screensaver:** a notification with visible buttons (e.g. timer end) stays open for 30 s after tapping its badge on the screensaver (before: 8 s), so *Done* can be pressed without leaving the screensaver.

### New notification options

- `behavior: duration` on an action: tapping it opens a small card with a duration slider; the action event carries `duration` (seconds).
- `actions_visible: true`: show the buttons right away instead of on hold.
- `edge_glow: true` or a colour: the screen edge pulses like the voice edge glow while the notification is open.
- `sound_repeat: n`: play the notification sound n times (every 3 s) while the notification is open.

## 3.4.6rc1

Release candidate. Works with integration 3.1.2 and later.

### Bug fixes

- **M3 media card looked different from the browser** (m3-cards 2.20): in the compact layout the time, the progress wave and the remaining time (or a "Live" field) now share one row with the output and library buttons, as in the original. "+N" for further players sits next to the device name instead of floating over the skip button. `collapsible` works: a chevron at the end of the row folds the playing card to the mini row (remembered per card, or in `collapse_state_entity`; `default_collapsed`, `fold_when_idle`). Live streams show a short wave travelling along the bar instead of an empty track. Times past an hour read like the original (66:07 instead of 1:06:07). `active_fill` fills the card with the cover colour at 45 % and opaque, also on glass themes, and a black-and-white cover gives its grey instead of the default lilac.

## 3.4.6b9

Beta. Works with integration 3.1.2 and later.

### New features

- **Timer Bar Card** (`custom:timer-bar-card`, #91): the remaining time of a timer as a thin bar, natively. One entity (a bare row like the original) or a card with `entities` (title, `compressed`, `filter`, `show_empty`). Options `invert`, `layout` (`hide_name`, `full_row`), `bar_height`, `bar_radius`, `bar_width`, `bar_background`, `bar_foreground`, `bar_direction`, `text_width`, `resolution`, `format`, icons per state, `translations` and tap/hold/double tap. Besides HA timers also any entity with `active_state` and `duration`/`start_time`/`end_time`/`remain_time` (attribute, other entity, state or fixed value, with `units`). Not yet: `mushroom`, `modifications`, `header_entity`, `bar_icon`.

## 3.4.6b8

Beta. Works with integration 3.1.2 and later.

### Bug fixes

- **Memory kept growing with cards inside other cards** (#88): cards that a parent card builds again and again – cards in `custom_fields` of a button-card, the inner card of an entity filter, the automatic area groups, the control card of an M3 detail card and the cards in an M3 navigation sheet – kept every old copy registered until the view was rebuilt. A mini-graph-card inside a button-card that redraws on every state change could pile up hundreds of copies with their history within hours, until Android stopped the app. Old copies are now released before the parent draws again.

## 3.4.6b7

Beta. Works with integration 3.1.2 and later (setting „Weather on the glass“ from integration 3.2.6b5).

### New features

- **Screensaver „Dashboard page“: weather on the glass** (off by default): the moving glass weather of the photo screensaver (rain drops running down, snow, fog, hail, lightning, sun, stars) now also lies over the dimmed dashboard page, following the screensaver's weather entity and the time of day. Taps still reach the page, including *First tap switches*. Weaker displays (Android < 9) draw half the particles at 20 frames per second.

## 3.4.6b6

Beta. Works with integration 3.1.2 and later (setting „First tap switches“ from integration 3.2.6b4).

### New features

- **Screensaver „Dashboard page“: first tap switches** (#90, off by default): the page stays visible while the screensaver only dims it, so with this option the first tap on a card acts right away (e.g. switches a light) and ends the screensaver at the same time; the page does not change. Live badges and activities on the screensaver keep their own tap. Clock and photo screensavers and a dark screen still only wake up on the first tap.

## 3.4.6b5

Beta. Works with integration 3.1.2 and later.

### New features

- **HOMEii Music Flow: follow the active player helper** (card 6.5.2): with `active_player_helper_follow: true`, a change of the `input_text` helper set in `active_player_helper_entity` (e.g. from an automation or another dashboard) selects that player in the card, if it is shown and available. Playback and queues stay untouched; empty, unknown, unavailable or excluded values are ignored. The display still does not write the helper itself.

### Bugfixes

- **stack-in-card with `mode`** (#86): a dashboard with a `custom:stack-in-card` that sets `mode` no longer fails the dashboard check in the integration (`'list' object has no attribute 'get'`); the card's capability entry now uses the same value format as all other cards.

## 3.4.6b4

Beta. Works with integration 3.1.2 and later (source „Ambient“ from integration 3.2.6b2).

### New features

- **Screensaver source „Ambient“** (HP-153): calm Pixabay scenes as **video loops** and/or **still images** (clouds, sea, forest, aerial views, starry sky …), optionally following the current weather and time of day. Videos play muted in an endless loop, fill the screen and cross-fade like photos; the display keeps up to 300 MB of them in its own cache. The video pauses while the playback screensaver covers it completely (cover background). Animated weather can run on the glass over the video (without refraction). Video quality automatic: 720p on weak displays (Android 8, screens up to 1440 px, low RAM), otherwise 1080p.
- Video playback on the Shelly X2 has only been tested in the emulator so far, not measured on the device (CPU, heat). If it struggles, set *Video quality › Still images only* in the integration.

## 3.4.6b3

Beta. Works with integration 3.1.2 and later (setting „Larger touch area“ from integration 3.2.6b1).

### New features

- **Larger touch area around small controls** (HP-157): a tap just next to a small element (chip, badge, button in a tile, navigation bar) now counts as a tap on that element instead of the card behind it. *Normal* (default): at least 48 dp, up to 12 dp around the element; *Large*: at least 64 dp, up to 20 dp; *Off*. A separate button next to it keeps its own tap, swiping and scrolling are unchanged. Per display in the integration (Dashboard › Controls) or on the display's settings page. Diagnosis: `--ez tap_debug true` shows small controls (red) and their touch areas (green).

### Improvements

- **Screensaver weather photos** (HP-156): the forecast photo (today/tomorrow) is gone – weather photos always show the current weather.

### Bugfixes

- **ESPHome voice**: changing a wake word in Home Assistant no longer resets the second wake word to "No wake word"; wake word verification follows the change right away.

## 3.4.6b2

Beta. Works with integration 3.1.2 and later.

### Bugfixes

- **Screensaver events & to-dos stayed empty after a Home Assistant restart**: right after a restart Home Assistant rejects calendar and to-do subscriptions while the calendar integration (e.g. CalDAV/iCloud) is still loading ("entity not found"). The app did not try again, so the list stayed empty until the screensaver was rebuilt. Rejected sources are now retried after 10 s, then less often (up to every 5 minutes) as long as the screensaver shows them.

## 3.4.6b1

Beta. Works with integration 3.1.2 and later.

### Improvements

- **Button card** sized like Home Assistant: padding of 4 % of the card width, icon 40 % of the card width (`icon_height` sets the height, at most 40 % of the width), in fixed grid rows at most 80 % of the inner height; name and state in Home Assistant's font sizes. Default grid size like Home Assistant: 6×2 with name or state, 3×1 icon only. Buttons in stacks and wide columns were much flatter before. Layouts with buttons can get taller.

## 3.4.5

Stable release of 3.4.5b1–3.4.5b9. Works with integration 3.1.2 and later; integration 3.2.5 is recommended (the new screensaver and live badge options are set up there).

### New features

- **Now playing: radio, playlist, album at the cover** (Music Assistant): the radio station, playlist or album of the playing track is shown at the cover, as a **badge** (icon and name) or a **mini cover** (picture of the station or playlist, only when it differs from the track cover; albums always as badge), at six positions, optionally on the cover's edge. A tap opens exactly what is playing: the radio stations, the **playing playlist with its tracks** or the **album**. Music Assistant does not pass the playlist of a track to Home Assistant; the app reads it from the queue via the **HOMEii Flow Engine** (if installed), otherwise a tap opens the list of all playlists. Like every live badge it follows *Live badges › Tap in the screensaver* (the screensaver stays by default).
- **Text in the live badge** (`data.badge_text`, [#84](https://github.com/chochb/HA-Panel/pull/84)): `auto` shows only the value (time left of the countdown, else the progress), `""` only the icon, any other text as given. Without it the badge shows title and progress as before.
- **stack-in-card** (`custom:stack-in-card`, [#86](https://github.com/chochb/HA-Panel/issues/86)): cards are drawn on one card surface, inner cards without their own background, shadow and radius. Supports `title`, `mode` (vertical/horizontal), the `keep` options and `--keep-background`.
- **Wake word verification** (Home Assistant 2026.12+, voice over ESPHome, [#85](https://github.com/chochb/HA-Panel/pull/85)): when Home Assistant verifies the wake word, the display sends the last 1.5 s of audio with the start request; the chime and the glow wait for the verdict (usually about 0.4 s), a rejected wake word silently returns to listening. Home Assistant only verifies when every selected wake word has a verifier (currently *Okay Nabu*, *Hey Jarvis*, *Hey Mycroft*); otherwise nothing changes. Thanks to @slawekwawrzyniak-glitch.
- **Memory report** ([#88](https://github.com/chochb/HA-Panel/issues/88)): if the app's memory keeps growing (after cleanup three times the value after start and at least 48 MB more), the display counts on the device which kinds of objects fill it and writes the result to the HA Panel log and the diagnostics download of the display. Only class names with counts and sizes are kept – no texts, entities or dashboard content. Taking a report pauses the app for 1–3 seconds, only while nobody touches the display, at most every 6 hours. **This is a tool to find the cause of #88, not a fix** – the memory growth reported there is not solved yet.

### Improvements

- **Holding a live badge opens the card** from `data.card` like tapping the notification, also without `entity_id` ([#84](https://github.com/chochb/HA-Panel/pull/84)).
- **`data.card` takes only the card type** (e.g. `card: thermostat`); a card without `entity` gets the `entity_id` of the notification.
- **Live badges in the screensaver in one row** (*Live badges › In the screensaver › Single row*): all badges stay in one row; if they don't fit with text, only their icons are shown.
- **Now playing: where the live badges sit** – top edge (default), bottom edge or below clock and weather; clock, weather and cover make room.
- **Screensaver no longer jumps**: the burn-in protection that moved clock and info every minute is now an option (*Layout › Burn-in protection*), off by default. Useful only for OLED displays.

### Optimizations

- **Albums open directly** by their ID instead of loading all albums and searching by name, which was slow and often ended in the full list.
- The playing playlist is read from the queue in the background only for queues of up to 100 tracks; longer queues are read only when you tap.

### Bug fixes

- **Sections view**: no extra gap above the first row when the sections in that row are all hidden, e.g. every card hidden by visibility conditions ([#87](https://github.com/chochb/HA-Panel/issues/87)).
- **Volume in tiles** (`state_content: volume_level`): shown as a rounded percentage like in Home Assistant ("37 %" instead of "0.3675…").
- **Entity names like Home Assistant**: where the entity registry marks the device name as part of the name (`next_name_part: device`), the device name now comes first, as in Home Assistant ([#89](https://github.com/chochb/HA-Panel/issues/89)).
- **Radio stations from Music Assistant** are recognised (Music Assistant sends the station as album name, not as channel).

### Known issues

- **Memory growth on the XL** ([#88](https://github.com/chochb/HA-Panel/issues/88)) is still open; the memory report above helps to find it.
- **Wake word verification**: after changing a wake word, Home Assistant only asks again whether to verify on the next connection – restart the display afterwards. Reloading the ESPHome entry in Home Assistant by hand resets wake word 2 to "no wake word".

## 3.4.5b9

Beta. Works with integration 3.1.2 and later.

### Bugfixes

- **Mini cover without a known playlist**: for a Music Assistant track whose playlist is not known (no HOMEii Flow Engine), the mini cover could show the album picture under "Playlists". It now shows the badge; the mini cover takes the picture of the radio station or the playlist only.
- **Volume in tiles** (`state_content: volume_level`): shown as a rounded percentage like in Home Assistant ("37 %" instead of "0.3675…") (#86).

## 3.4.5b8

Beta. Works with integration 3.1.2 and later; the hint at the option needs integration 3.2.5b3.

### Improvements

- **Mini cover only when it adds something** (Now playing screensaver, radio, playlist, album at the cover): the mini cover now appears only for radio stations and playlists, and only when its picture differs from the cover of the playing track. Albums, and a station or playlist showing the same picture as the track, get the badge.

## 3.4.5b7

Beta. Works with integration 3.1.2 and later; the new settings need integration 3.2.5b2.

### Improvements

- **Radio, playlist, album at the cover** (Now playing screensaver): a tap opens exactly what is playing – radio stations, the **playing playlist with its tracks** or the **album** with its tracks. Albums open directly by their ID (before, the app loaded all albums and searched by name, which was slow and often ended in the full list). Music Assistant does not pass the playlist of a track to Home Assistant; the app reads it from the queue via the **HOMEii Flow Engine** (if installed) and then shows the playlist's name. Without the engine a tap opens the list of all playlists.
- **Show as badge or mini cover**: the source can be a badge (icon and name) or a mini cover with the picture of the station, playlist or album. **Position** at the cover: top or bottom, left, center or right; optionally **on the edge** (centered on the cover's top or bottom edge).

## 3.4.5b6

Beta. Works with integration 3.1.2 and later; the new settings need integration 3.2.5b1.

### Improvements

- **Memory report** (#88): if the app's memory keeps growing (memory after cleanup three times the value after start and at least 48 MB more), the display counts on the device which kinds of objects fill it and writes the result to the HA Panel log and to the diagnostics download on the display's device page in Home Assistant. Only class names with counts and sizes are kept – no texts, entities or dashboard content. One comparison report is taken 15 minutes after start. Taking a report pauses the app for 1–3 seconds, only while nobody touches the display, at most every 6 hours.

## 3.4.5b5

Beta. Works with integration 3.1.2 and later; the new settings need integration 3.2.5b1.

### Improvements

- **Now playing › Source at the cover** (Music Assistant): tapping the pill opens the matching place in *Browse media*: radio → radio stations, playlist → playlists, album → that album. Tracks from an album show the album as pill. Other players open the media browser at the top as before.

## 3.4.5b4

Beta. Works with integration 3.1.2 and later; the new settings need integration 3.2.5b1.

### New features

- **stack-in-card** (`custom:stack-in-card`, #86): cards are drawn on one card surface, inner cards without their own background, shadow and radius. Supports `title`, `mode` (vertical/horizontal), the `keep` options and `--keep-background`.
- **Wake word verification (Home Assistant 2026.12+, voice over ESPHome)**: when Home Assistant verifies the wake word, the display sends the last 1.5 s of audio with the start request; the chime and listening overlay wait for the verdict, and a rejected wake word returns silently to listening. Older Home Assistant versions and wake words without a verifier behave as before. Thanks to @slawekwawrzyniak-glitch (#85).

### Bug fixes

- **Sections view**: no extra gap above the first row when the sections in that row are all hidden (e.g. every card hidden by visibility conditions) (#87).

## 3.4.5b3

Beta. Works with integration 3.1.2 and later; the new settings need integration 3.2.5b1.

### Bug fixes

- **Now playing › Source at the cover**: radio stations from Music Assistant now show up (Music Assistant sends the station as album name, not as channel).

## 3.4.5b1

Beta. Works with integration 3.1.2 and later; the new settings need integration 3.2.5b1.

### New features

- **Text in the live badge** (`data.badge_text`): `auto` shows only the value (time left of the countdown, else the progress), `""` only the icon, any other text as given. Without it the badge shows title and progress as before.
- **Live badges in the screensaver in one row** (*Live badges › In the screensaver › Single row*): all badges stay in one row; if they don't fit with text, only their icons are shown.
- **Now playing: where the live badges sit** – top edge (default), bottom edge or below clock and weather; clock, weather and cover make room.
- **Now playing: source at the cover** (option): the radio station or playlist as a pill on the cover; tapping it opens the media browser of the player over the screensaver (like every live badge it follows *Live badges › Tap in the screensaver*).

### Improvements

- **Holding a live badge opens the card** from `data.card` like tapping the notification, also without `entity_id`.
- **`data.card` takes only the card type** (e.g. `card: thermostat`); a card without `entity` gets the `entity_id` of the notification.
- **Screensaver no longer jumps**: the burn-in protection that moved clock and info every minute is now an option (*Layout › Burn-in protection*), off by default. Useful only for OLED displays.

## 3.4.4

Stable release of 3.4.4b1–3.4.4b9. Works with integration 3.1.2 and later; integration 3.2.4 is recommended (*Voice paused*, web content per display and the new options for events & to-dos are set up there).

### New features

- **Voice paused** (e.g. in the *Do not disturb* mode): the display stops listening for the wake word, plays no wake sound and shows no glow, but the voice assistant stays set up – satellite and ESPHome device remain, so resuming starts no new setup. Announcements and timers keep working; a conversation started by Home Assistant (`assist_satellite.start_conversation`, an announcement with follow-up) shows no listening glow while paused. Resuming also works on slower displays, where the voice assistant could get stuck in the betas.
- **iframe card** ([Int#69](https://github.com/chochb/HA-Panel-Integration/issues/69)): the Home Assistant `iframe` card is shown in a web view (`url`, `aspect_ratio`, `title`). By default only Home Assistant, `/local/…` and addresses in your home network; other addresses can be allowed per display (*Dashboard › Web content*). The web view only runs while the card is visible.
- **Unsupported cards on the web** ([Int#67](https://github.com/chochb/HA-Panel-Integration/issues/67), opt-in, off by default): cards HA Panel cannot draw natively (`custom:…`) can be shown in the real Home Assistant frontend instead of a placeholder. Only on strong displays (from 1.5 GB RAM, Android 8, WebView 100), at most 3 at a time; taps, actions and navigation open HA Panel's own dialogs. Web cards follow the app's theme and light/dark mode; if the web view stops (low memory or a crash), only that card shows a note; a card that never finishes loading shows the placeholder after 40 s. Costs a lot of performance – each card loads the whole HA frontend.
- **SVG images in picture-elements** ([Int#68](https://github.com/chochb/HA-Panel-Integration/issues/68)): `.svg` files and `data:image/svg+xml` work as background `image` and as `type: image` elements, drawn sharp at the display width. Supported: shapes, paths, gradients, clip paths and masks, `<style>` rules with element, `.class` and `#id` selectors, `<use>`/`<symbol>` and simple text. Not supported: animations inside the SVG, filters, embedded images and web fonts.
- **UIX Forge cards** ([#82](https://github.com/chochb/HA-Panel/issues/82)): `custom:uix-forge` with `forge.mold: card` is drawn natively. HA Panel reads the foundry from the UIX integration (including `global`/`global_card`), merges it with the card like UIX does and draws the resulting card. Jinja in the element is rendered by Home Assistant; UIX styles work like card_mod. Not applied: sparks, macros, nested templates (`<< >>`) and molds other than `card`.
- **Styles for tile features** ([#83](https://github.com/chochb/HA-Panel/issues/83)): UIX/card_mod paths into the features of a card (`hui-card-features $` › `hui-card-feature $` › feature `$`, inside it `ha-control-button $` or `ha-control-select $`) are applied: `--control-button-background-color`, `--control-button-background-opacity`, `--control-button-icon-color`, `.button:disabled`, `--control-select-background(-opacity)`, `color`, and `background`/`color` on Spook action buttons. Jinja conditions follow the entity live.
- **Events & to-dos on the screensaver, three looks**: **List by day** (default), **Tiles** (one glass tile per entry with a coloured edge) or **Timeline** (line with dots in the calendar colour and a *now* marker).
- **Events & to-dos, tap an entry**: **Details** (default) opens a pop-up with time, calendar, location and description, to-dos get **Done** to tick them off on the display; **Card** opens the calendar or to-do list card as a pop-up; **Nothing** only ends the screensaver.
- **Events & to-dos, own values per calendar and to-do list**: each source can set its own *Show before* (also **All upcoming**), *Show after*, *Show until*, *Days ahead*, *Keep overdue* and *To-dos without date*. An entry's own `[show …]` line still wins.

### Improvements

- **More element styles in picture-elements** ([Int#70](https://github.com/chochb/HA-Panel-Integration/issues/70)): `width`, `height`, `right`, `bottom`, `font-weight`, `text-align`, `line-height`, `padding`, `background` / `background-color` (colour or `linear-gradient`), `border` (plus `-width`, `-color`, `-style`), `border-radius` (also in %), `opacity` and `filter` on images.
- **CSS units `vw`, `vh`, `vmin`, `vmax` and `clamp()`** ([Int#70](https://github.com/chochb/HA-Panel-Integration/issues/70)) are evaluated against the display size, also inside `calc()`, `min()` and `max()`.
- **Placeholder for unsupported cards** is clearly visible: icon, *Card not supported* and the card type.
- Feature buttons use `--control-button-icon-color` from the theme for their icon, like Home Assistant.
- **Voice**: when Home Assistant sends nothing after the end of speech, the session ends by itself (via ESPHome it is cancelled) and the glow disappears after about 25 s instead of 70 s. The app log shows a detected wake word and the start and end of each session.

### Bug fixes

- **Large icons in picture-elements** ([Int#70](https://github.com/chochb/HA-Panel-Integration/issues/70)): `icon` and `state-icon` elements are no longer clipped above about 34 px; the box grows with `--mdc-icon-size` or `font-size`.
- **Screensaver analog clock cut off**: when the clock shares a row with another content, it shrinks to its field instead of being cut off at the edge.

## 3.4.4b9

Works with integration 3.1.2 and later; integration 3.2.4b6 is needed for *Voice paused*.

### Bug fixes

- **Voice**: after *Voice paused* ended (e.g. leaving *Do not disturb*), the voice assistant could stay stuck – the glow appeared but it reacted to nothing and did not time out. On slower displays the old microphone thread released the microphone after the new one had started and switched it off. The new thread now waits for the old one, and a stopped thread no longer touches the state of the running one.
- **Voice**: when Home Assistant sends nothing after the end of speech, the session now ends by itself (via ESPHome it is cancelled) and the glow disappears after about 25 s instead of 70 s.
- **Voice**: the app log now shows a detected wake word and the start and end of each session (path ESPHome or integration, reason).
- **Web cards**: a card that never finishes loading shows the placeholder after 40 s; shorter note after a stopped web view.

## 3.4.4b8

Works with integration 3.1.2 and later; integration 3.2.4b6 is needed for *Voice paused*. Includes 3.4.4b7.

### Bug fixes

- **Voice paused**: a conversation started by Home Assistant (`assist_satellite.start_conversation`, an announcement with follow-up) no longer shows the listening glow or starts an empty run while voice is paused. The announcement itself still plays.

## 3.4.4b7

Works with integration 3.1.2 and later; integration 3.2.4b2 or later is needed to turn web content on or off per display.

### Bug fixes

- **Web cards**: when the web view stops (low memory or a crash), the app no longer closes – only the affected card shows a note and loads again when the page is rebuilt.
- **Web cards** use the app's theme and light/dark mode (before: always dark).

## 3.4.4b6

Works with integration 3.1.2 and later; integration 3.2.4b6 is needed for *Voice paused*.

### New features

- **Voice paused** (e.g. in the *Do not disturb* mode): the display stops listening for the wake word, plays no wake sound and shows no glow, but the voice assistant stays set up – satellite and ESPHome device remain, so resuming starts no new setup. Announcements and timers keep working.

## 3.4.4b5

Works with integration 3.1.2 and later; integration 3.2.4b5 is needed to set values per calendar or list.

### New features

- **Events & to-dos on the screensaver, own values per calendar and to-do list**: each source uses the general display times but can set its own *Show before* (also **All upcoming**), *Show after*, *Show until* and *Days ahead* (calendars), *Keep overdue* and *To-dos without date* (to-do lists). Example: a "Routines" list showing all upcoming to-dos while the other sources show 1 h before. An entry's own `[show …]` line still wins.

### Bugfixes

- **Screensaver analog clock cut off**: when the clock shares a row with another content (e.g. events at the top right), it now shrinks to its field instead of being cut off at the edge.

## 3.4.4b4

Works with integration 3.1.2 and later; integration 3.2.4b4 stops reporting the supported nested UIX/card_mod paths in the dashboard check.

### New features

- **UIX Forge cards** (#82): `custom:uix-forge` with `forge.mold: card` is drawn natively. HA Panel reads the foundry from the UIX integration (*Settings › UI eXtension › Manage UI foundries*, including `global`/`global_card`), merges it with the card (`element_base`, `element`, `entity` …) like UIX does and draws the resulting card, e.g. a tile with features. Jinja in the element (`{{ config.entity }}`) is rendered by Home Assistant; UIX styles in the element work like card_mod. Not applied: sparks, macros, nested templates (`<< >>`) and molds other than `card`. Without the UIX integration the card's own element is shown.
- **Styles for tile features** (#83): UIX/card_mod paths into the features of a card (`hui-card-features $` › `hui-card-feature $` › feature `$`, inside it `ha-control-button $` or `ha-control-select $`) are applied: `--control-button-background-color`, `--control-button-background-opacity`, `--control-button-icon-color`, `.button:disabled`, `--control-select-background(-opacity)`, `color`, and `background`/`color` on Spook action buttons. Jinja conditions in them follow the entity live. Other nested paths still get the hint in the dashboard check.

### Improvements

- Feature buttons use `--control-button-icon-color` from the theme for their icon, like Home Assistant.

## 3.4.4b3

Works with integration 3.1.2 and later.

### New features

- **SVG images in picture-elements** (Int#68): `.svg` files and `data:image/svg+xml` work as background `image` and as `type: image` elements (before: "invalid image address"). They are drawn sharp at the display width. Supported: shapes, paths, gradients, clip paths and masks, `<style>` rules with element, `.class` and `#id` selectors, `<use>`/`<symbol>` and simple text. Not supported: animations inside the SVG (SMIL/CSS), filters, embedded images and web fonts.

### Improvements

- **More element styles in picture-elements** (Int#70): `width`, `height`, `right`, `bottom`, `font-weight`, `text-align`, `line-height`, `padding`, `background` / `background-color` (colour or `linear-gradient`), `border` (plus `border-width`, `-color`, `-style`), `border-radius` (also in %), `opacity` and `filter` on images.
- **CSS units `vw`, `vh`, `vmin`, `vmax` and `clamp()`** (Int#70) are evaluated against the display size, also inside `calc()`, `min()` and `max()` – wherever HA Panel reads CSS lengths.

### Bug fixes

- **Large icons in picture-elements** (Int#70): `icon` and `state-icon` elements are no longer clipped above about 34 px; the box grows with `--mdc-icon-size` or `font-size` (icon + 16 px, at least 40 px).

## 3.4.4b2

Works with integration 3.1.2 and later; integration 3.2.4b2 is needed to turn web content on or off per display.

### New features

- **iframe card** (Int#69): the Home Assistant `iframe` card is shown in a web view (`url`, `aspect_ratio`, `title`). By default only Home Assistant, `/local/…` and addresses in your home network; other addresses can be allowed per display (*Dashboard › Web content*). The web view only runs while the card is visible.
- **Unsupported cards on the web** (Int#67, opt-in, off by default): cards HA Panel cannot draw natively (`custom:…`) can be shown in the real Home Assistant frontend instead of a placeholder. Only on strong displays (from 1.5 GB RAM, Android 8, WebView 100), at most 3 at a time; taps, actions and navigation open HA Panel's own dialogs. Costs a lot of performance – each card loads the whole HA frontend.

### Improvements

- **Placeholder for unsupported cards** is clearly visible: icon, *Card not supported* and the card type (before: only the type in small grey text, which looked like an empty space).

## 3.4.4b1

Works with integration 3.1.2 and later; integration 3.2.4b1 is needed to choose the look and the tap action.

### New features

- **Events & to-dos on the screensaver, three looks** (*Look*): **List by day** (default; day heading, time on the left, calendar colour as a bar), **Tiles** (one glass tile per entry with a coloured edge, large time, location below) or **Timeline** (line with dots in the calendar colour and a *now* marker).
- **Tap an entry** (*On tap*): **Details** (default) opens a pop-up with time, calendar, location and description, to-dos get **Done** to tick them off right on the display. **Card** opens the calendar or to-do list card as a pop-up. **Nothing** only ends the screensaver. The pop-ups close like all pop-ups over the screensaver (default 60 s).

## 3.4.3

Stable release of 3.4.3b1–3.4.3b2. Works with integration 3.1.2 and later; integration 3.2.3 is recommended (events & to-dos on the screensaver are set up there).

### New features

- **Events & to-dos on the screensaver**: calendar events and to-dos as their own screensaver content, with symbol, title and time. Each entry shows from *Show before* the start or due time until *Show after* the end, a line like `[show -1d +2h]` or `[show always]` in the description overrides that per entry, overdue to-dos come first. The block hides itself when nothing is due and only redraws when an entry appears or disappears (plus midnight).

### Improvements

Follows Home Assistant frontend 20261223.0:

- **Cover more-info, tilt at 0 %**: the tilt position stays visible at 0 % while the cover is open; it is still left out for the position and when the cover is closed.
- **Area card image**: an image tap action "more-info" without an entity and without a camera now runs the card's own action instead of nothing; with the camera display it opens the camera.

### Bug fixes

- **No "-0"**: a negative value that rounds to zero (for example -0.4 °C shown without decimals) now shows 0 instead of -0 in entity states, statistic, gauge, history axes, thermostat, weather and number features.
- **Datetime without a value**: a datetime entity that has no value yet is set only once both date and time are picked, instead of right away with midnight or today's date.
- **M3 navigation bar with labels beside the icon** (`label_position: right` or `left`): the selected page is a full pill like the original again, also with `item_background`.

## 3.4.3b2

Use with integration 3.2.3b3. Contains 3.4.3b1.

### Bug fixes

- **M3 navigation bar with labels beside the icon** (`label_position: right` or `left`): the selected page was a rectangle with rounded corners instead of a pill. It is now a full pill like the original, also with `item_background`.

## 3.4.3b1

Use with integration 3.2.3b1. Builds on 3.4.2 and contains the screensaver content of 3.4.2b6 and the frontend follow-ups of 3.4.2b7 (not part of 3.4.2).

### New features

- **Events & to-dos on the screensaver**: calendar events and to-dos as their own screensaver content, with symbol, title and time. Each entry shows from *Show before* the start or due time until *Show after* the end, a line like `[show -1d +2h]` or `[show always]` in the description overrides that per entry, overdue to-dos come first. The block hides itself when nothing is due and only redraws when an entry appears or disappears (plus midnight).

### Bug fixes

Follows Home Assistant frontend 20261223.0 (beta):

- **No "-0"**: a negative value that rounds to zero (for example -0.4 °C shown without decimals) now shows 0 instead of -0 in entity states, statistic, gauge, history axes, thermostat, weather and number features.
- **Cover more-info, tilt at 0 %**: the tilt position stays visible at 0 % while the cover is open; it is still left out for the position and when the cover is closed.
- **Area card image**: an image tap action "more-info" without an entity and without a camera now runs the card's own action instead of nothing; with the camera display it opens the camera.
- **Datetime without a value**: a datetime entity that has no value yet is set only once both date and time are picked, instead of right away with midnight or today's date.

## 3.4.2

Stable release of 3.4.2b1–3.4.2b4. Works with integration 3.1.2 and later; integration 3.2.2 is recommended (the voice assistant via ESPHome needs 3.2.2, voice timers, button LEDs and the diagnostic values of 3.4 need 3.2.0).

### New features

- **Voice assistant via ESPHome**: with the voice assistant on, HA Panel is an ESPHome voice satellite on the display's ESPHome device (the one the Bluetooth proxy uses). Once Home Assistant has added it, wake words, assistants, finished-speaking detection, timers and announcements run the standard ESPHome way, like on Voice PE. Custom wake words from `/config/custom_wake_words/` are downloaded, checked (SHA-256) and used like the built-in ones. Wake word detection, sound, display hint and playback stay on the display; without the ESPHome connection the voice assistant keeps using the integration.
- **Bluetooth proxy switch and Set up card**: the ESPHome device shows a *Bluetooth proxy* switch and Home Assistant's *Set up* card. The ESPHome server runs while the voice assistant or the Bluetooth proxy is on.

### Improvements

- **Pop-ups close by themselves**: pop-ups of HA Panel (tap in the screensaver, live badges, HOMEii Music Flow, card of a notification) now close after 60 s without touch by default, so they no longer stay on top of the screensaver. More-info opened from the screensaver closes the same way; more-info opened in the dashboard stays open as in Home Assistant. *Dashboard › Pop-ups › Close automatically* = 0 keeps them open.
- **Connection after waking up**: after the screen turns on, a ping checks the connection to Home Assistant and reconnects a dead one after 6 s. The last values stay visible while the entities are subscribed again.

### Optimisations

- **Dashboard rests under the screensaver**: animations that plan their own frames kept drawing while the screensaver covered the dashboard completely, e.g. the wave bar of the M3 Media Card, energy and power flow lines, animated clock-weather icons, the vacuum, nav, alarm, progress and humidifier cards. With the music screensaver on a Wall Display X2 the window was redrawn 42–46 times per second. Covered animations now check only once per second whether they are visible again.

### Bug fixes

- **Connection lost after waking up (Wall Display X2i)**: when Wi-Fi stalled for a moment after waking, the connection to Home Assistant broke after OkHttp's default of 10 s. Reading and writing on the WebSocket now wait up to 60 s.
- **Screensaver photo that failed to load**: the screensaver now tries again (after 5 s, up to 3 times) instead of leaving the photo out.
- **ESPHome device missing after start**: when another app still held port 6053 as HA Panel started, the ESPHome server (voice and Bluetooth proxy) stayed off until the app was restarted. It now tries again after 10 s, then up to every 60 s.

## 3.4.2b4

Use with integration 3.2.2b3.

### Improvements

- **Pop-ups close by themselves**: pop-ups of HA Panel (tap in the screensaver, live badges, HOMEii Music Flow, card of a notification) now close after 60 s without touch by default, so they no longer stay on top of the screensaver. More-info opened from the screensaver closes the same way; more-info opened in the dashboard stays open as in Home Assistant. *Dashboard › Pop-ups › Close automatically* = 0 keeps them open.

### Bugfixes

- **ESPHome device missing after start**: when another app still held port 6053 as HA Panel started, the ESPHome server (voice and Bluetooth proxy) stayed off until the app was restarted. It now tries again after 10 s, then up to every 60 s.

## 3.4.2b3

Voice over ESPHome needs integration 3.2.2b1; with older integrations voice works as before.

### New features

- **Voice assistant via ESPHome**: with the voice assistant on, HA Panel is an ESPHome voice satellite on the display's ESPHome device (the one the Bluetooth proxy uses). Once Home Assistant has added it, wake words, assistants, finished-speaking detection, timers and announcements run the standard ESPHome way, like on Voice PE. Custom wake words from `/config/custom_wake_words/` are downloaded, checked (SHA-256) and used like the built-in ones. Wake word detection, sound, display hint and playback stay on the display; without the ESPHome connection the voice assistant keeps using the integration.
- **Bluetooth proxy switch and Set up card**: the ESPHome device shows a *Bluetooth proxy* switch and Home Assistant's *Set up* card. The ESPHome server runs while the voice assistant or the Bluetooth proxy is on.

## 3.4.2b2

Beta. Bug fixes.

- **Connection after waking up**: the WebSocket to Home Assistant now waits up to 60 s for reads and writes instead of OkHttp's default of 10 s (the Wall Display X2i dropped the connection when Wi-Fi stalled after waking). After the screen turns on, a ping checks the connection and reconnects a dead one after 6 s; the last values stay visible while the entities are subscribed again.
- **Screensaver photo**: a photo that failed to load is tried again after 5 s, up to 3 times.

## 3.4.2b1

Beta. Optimisation.

- **Dashboard rests under the screensaver**: animations that plan their own frames kept drawing while the screensaver covered the dashboard completely, e.g. the wave bar of the M3 Media Card, energy and power flow lines, animated clock-weather icons, the vacuum, nav, alarm, progress and humidifier cards. With the music screensaver on a Wall Display X2 the window was redrawn 42–46 times per second. Covered animations now check only once per second whether they are visible again, like the shared idle beat and the screensaver weather (3.4.1b6).

## 3.4.1

Stable release of 3.4.1b1–3.4.1b9. Works with integration 3.1.2 and later; integration 3.2.1 is recommended (voice timers, button LEDs and the diagnostic values of 3.4 need 3.2.0).

### New features

- **Mini Graph Card follows mini-graph-card v0.14.0** (#81): smoothed lines are drawn as the monotone cubic curve of v0.14 with `tension` (default 0.9); `smoothing: quadratic` keeps the old look. The graph has a left border point (value before the time window), and `unavailable` or non-numeric values leave a gap instead of being skipped. New options: `y_axis` (`primary`/`secondary` with `lower_bound`, `upper_bound`, `min_bound_range`, `decimals`; the old keys still work), `state_map` as an object (`map`, `keep_values` with `value`/`tolerance`/`min`/`max`), `baseline`, `bar_spacing_group`, `line_style` (dash pattern) and `group_by` `week`/`12h`/`30min`/`15min`. Color thresholds sit where v0.14 puts them. Not yet supported: static value lines, `y_axis.zero_position`/`invert`, `datetime_format`, `time_zone`, per-entity or per-axis `state_map`.
- **Diagnostics**: new probe intent (`--ei probe <seconds>`) reports frames, layout passes and the areas of screensaver and notification parts; it is used by the automated interplay check.

### Improvements

- **"Music playing" screensaver and live badges**: with live badges shown in the screensaver, the music view now moves its clock/weather and content below the badges (the cover gets smaller if needed) instead of lying under them, like the regular screensaver fields.
- **Screensaver fields and burn-in protection**: the room below the live badges now includes the burn-in shift, so the clock no longer slides under a badge a minute later.
- **Fogged glass calmer**: no grain and only two drops; their trails (wiped path and droplet beads) fog up again within seconds instead of piling up for hours, which looked like a grid on the Wall Display XL and raised the CPU load. The drifting veils behind are denser.

### Optimisations

- **Less redrawing while a notification is open**: the pulsing glow bar at the top edge drew every frame, so an open notification kept the display at about 40 frames per second and more than one CPU core busy (Wall Display XL). It now runs at 10 frames per second on the shared idle beat and pauses under the screensaver.
- **Music screensaver redraws less**: texts, time and progress bar change only when their value changes (before, every player update and every second caused a new layout, about 7 times per second).
- **Music screensaver with cover background**: the moving weather underneath pauses (1 frame per second instead of 30) while the cover background hides it completely.

### Bug fixes

- **Wall Display X2: input 1 with Shelly firmware 2.8.7** (HA-Panel-Integration#60): firmware 2.8.7 reports the SW input as a different key, so HA Panel never saw it. Input 1, "Input 1 press" and input gestures work again; older firmware is unchanged.
- **Screensaver playback row shows title and cover again**: when all playback rows were hidden at screensaver start, a starting player stayed invisible or the row kept its old size (only the first word, no cover).

## 3.4.1b9

Beta. Card compatibility.

- **Mini Graph Card follows mini-graph-card v0.14.0**: lines with smoothing (default for numeric sensors) are now drawn as the monotone cubic curve of v0.14 with `tension` (default 0.9) instead of the older quadratic curve; `smoothing: quadratic` keeps the old look. The graph uses one point more than before (left border point from the value before the time window), and `unavailable` or non-numeric values leave a gap instead of being skipped.
- **New options**: `y_axis` (`primary`/`secondary` with `lower_bound`, `upper_bound`, `min_bound_range`, `decimals`; the old `lower_bound`, `upper_bound_secondary` … keys still work), `state_map` as an object (`map`, `keep_values` with `value`/`tolerance`/`min`/`max`), `baseline`, `bar_spacing_group`, `line_style` (dash pattern), `group_by` `week`/`12h`/`30min`/`15min`. Color thresholds sit where v0.14 puts them (graph margins included).
- Not yet supported: static value lines, `y_axis.zero_position`/`invert`, `datetime_format`, `time_zone`, per-entity or per-axis `state_map`.

## 3.4.1b7

Beta. Bug fix and diagnostics.

- **Live badges no longer touch the screensaver clock**: the burn-in protection moves the screensaver content by a few pixels every minute, but the fields only made room below the live badges for the position at the moment the badge appeared. A minute later the clock could slide up under the badge (seen with clock and weather at the top centre in portrait). The room below the badges now includes the largest shift.
- **Diagnostics**: new probe intent (`--ei probe <seconds>`) reports frames, layout passes and the areas of screensaver and notification parts, used by the automated interplay check.

## 3.4.1b6

Beta. Bug fix.

- **Music screensaver with cover background uses less power**: the moving weather of the screensaver kept running underneath at 30 frames per second, although the cover background hides it completely. It now pauses (1 frame per second) while it is fully covered.

## 3.4.1b5

Beta. Bug fix.

- **Screensaver playback row shows title and cover again**: when all playback rows were hidden at screensaver start, their field was never laid out and later changes did not arrive, so a starting player stayed invisible or the row kept its old size (only the first word, no cover). The field is now always laid out.

## 3.4.1b4

Beta. Bug fix.

- **Music screensaver redraws less**: it set all its texts again on every player update and the time and progress bar every second, even when nothing had changed, and each time Android laid the screen out again (about 7 times per second). Texts and the progress bar now change only when their value changes.

## 3.4.1b3

Beta. Bug fix.

- **"Music playing" screensaver no longer hides under the live badges**: with live badges shown in the screensaver, the music view kept its layout, so the badges covered the clock/weather at the top and the cover. Like the regular screensaver fields, the covered clock/weather now slides below the badges and the content moves down (the cover gets smaller if needed); without badges everything moves back.

## 3.4.1b2

Beta. Bug fix.

- **Less redrawing while a notification is open**: the glow bar at the top edge (style "pulse") pulsed with an animation that drew every frame, so as long as a notification stayed open (e.g. vacuum or music) the display redrew about 40 times per second and kept more than one CPU core busy (Shelly XL). The pulse now runs at 10 frames/s on the shared idle beat and pauses under the screensaver.

## 3.4.1b1

Beta. Bug fix.

- **Wall Display X2: input 1 with Shelly firmware 2.8.7** (HA-Panel-Integration#60): firmware 2.8.7 reports the SW input as a different key, so HA Panel never saw it. Input 1, “Input 1 press” and input gestures work again on the X2 with 2.8.7; older firmware is unchanged.

## 3.4

Stable release of 3.4b1–3.4b4. Works with integration 3.1.2 and later; voice timers, button LEDs and the new diagnostic values need integration 3.2.0.

### New features

- **Voice timers**: “Set a timer for 10 minutes” now works on the display. Running timers show as pills at the top right with name, time left and a bar; on the screensaver the countdown moves to a free spot instead of covering clock, weather, badges or the music view. When a timer ends, the screen wakes, a chime plays three times and a message stays until tapped (or one minute).
- **Button LEDs** (Wall Display XL): the four button LEDs can be switched from Home Assistant (top to bottom).
- **Diagnostics**: free storage and CPU temperature with Android's thermal status are reported every minute.

### Improvements

- **M3 Power List** `source: energy`: also counts the power sensors from the energy dashboard that do not appear anywhere else on the dashboard.

### Optimisations

- **Smooth scrolling on long pages** (Wall Display XL, view with 58 cards): from about 9 to about 37 frames per second, slowest frames from 465 ms to 56 ms. With a glass theme only the glass cards on screen are redrawn per scroll frame, inset shadows are built once per card size, and cards more than one screen away are left out of the drawing until they come close.

### Bug fixes

- **Values missing after a reconnect**: entities a card finds on its own (M3 cards with automatic sensor search, the M3 Power List with `source: energy`, the screensaver) lost their subscription when the connection to Home Assistant was re-established, e.g. after an HA restart; rows stayed empty or at 0. They now survive the reconnect (#79).
- **M3 cards after switching dashboards**: cards with their own sensor search (openings, presence, climate and lights overview, leak, heating, router, NAS, updates, to-do, multi graph, check-in, pet) showed every sensor as unavailable with its raw entity ID after opening another dashboard and coming back.
- **X2: only one relay** (Int#60): the Wall Display X2 has a single relay, but the app reported two; relay 2 switched the same relay and left the state of relay 1 stale. Home Assistant removes the relay 2 entity.
- **Bubble Card pop-up: slide down to close from anywhere** (#78): with `slide_to_close` at its default, sliding down only closed the pop-up when the swipe started on the header, and with `show_header: false` not at all. Now, as in the browser, sliding down anywhere on the pop-up closes it (on scrollable content once it is scrolled to the top); `slide_to_close: header` limits it to the header, `false` turns it off. Sliders and swipeable cards inside the pop-up keep their own gestures.

## 3.4b4

Beta. Bug fix.

- **Bubble Card pop-up: slide down to close from anywhere** (HA-Panel#78): with `slide_to_close` at its default, sliding down only closed the pop-up when the swipe started on the header, and with `show_header: false` not at all. Now, as in the browser, sliding down anywhere on the pop-up closes it (on scrollable content once it is scrolled to the top); `slide_to_close: header` limits it to the header, `false` turns it off. Sliders and swipeable cards inside the pop-up keep their own gestures.

## 3.4b3

Beta. Performance and bug fixes.

- **Smooth scrolling on long pages** (measured on the Wall Display XL, long view with 58 cards): from about 9 to about 37 frames per second, the slowest frames from 465 ms to 56 ms. With a glass theme (`ha-card-backdrop-filter`) every glass card on the page was redrawn in every scroll frame, including the ones far off screen, and its inset shadow was rebuilt each time; now only the glass cards on screen are redrawn and the inset shadow is built once per card size. Cards more than one screen away from the visible part are left out of the drawing until they come close.
- **M3 cards with automatic sensor search after switching dashboards**: after opening another dashboard and coming back, cards such as M3 Openings showed every sensor as unavailable with its raw entity ID (e.g. "0 of 6 closed · 6 unavailable"). The subscriptions these cards make themselves are now renewed when the card is shown again (openings, presence, climate and lights overview, leak, heating, router, NAS, updates, to-do, multi graph, check-in, pet).
- **Voice timers**: on the screensaver the countdown moves to a free spot instead of covering clock, weather, badges or the music view.

## 3.4b2

Beta. Bug fix.

- **Values missing after a reconnect or from the energy dashboard**: entities a card finds on its own (M3 cards with automatic sensor search, the M3 Power List with `source: energy`, the screensaver) were subscribed separately and lost that subscription whenever the connection to Home Assistant was re-established – after a cold start or an HA restart rows stayed empty or at 0 until the view was rebuilt. These subscriptions now survive the reconnect. The Power List also subscribes the power sensors from the energy dashboard that do not appear anywhere else on the dashboard (before: only the ones that did were counted).
- **X2: only one relay** (Int#60): the Wall Display X2 has a single relay, but the app reported two. Relay 2 switched the same relay, turned relay 1 on in Home Assistant and left its state stale when switched off. The X2 now reports one relay; Home Assistant removes the relay 2 entity.

## 3.4b1

Beta. Works with integration 3.1.2 and later; timers, button LEDs and the new diagnostic values need integration 3.2.0b1.

- **Voice timers**: “Set a timer for 10 minutes” now works on the display. Running timers show as pills at the top right (also over the screensaver) with name, time left and a bar; when one ends, the screen wakes, a chime plays three times and a message stays until tapped (or one minute).
- **Button LEDs** (Wall Display XL): the four button LEDs can be switched from Home Assistant (gpio147–150, top to bottom).
- **Diagnostics**: free storage and CPU temperature with Android's thermal status are reported every minute.

## 3.3.9

Stable release of 3.3.9b1–3.3.9b6. Works with integration 3.1.2 and later; streamed answers and the custom wake word need integration 3.1.8.

### New features

- **Voice assistant – custom wake word** (Int#59): the integration sends the address of a microWakeWord v2 model (manifest .json + .tflite, the same files ESPHome uses); the display downloads and checks it once and listens for it as wake word 1 or 2. If it does not load, the display falls back to the built-in word and Home Assistant shows a repair with the reason.
- **Voice assistant – streamed answers** (Int#62): with an LLM agent and a streaming TTS engine the display starts speaking after the first sentence instead of waiting for the whole answer (about 1–1.5 s earlier). Follow-up questions still open the microphone afterwards.

### Improvements

- **Atomic Calendar Revive** `showTodayTomorrow` (card 10.4 and later): “Today” / “Tomorrow” instead of weekday and month.
- **Relays** (Int#60): the app reads a relay back after switching and logs a mismatch; the diagnostics list the relay nodes with access and value.

### Optimisations

- **Less redrawing when idle**: animated weather icons, M3 slider waves, the analog clock and the screensaver weather share one beat (20 frames/s, Android 7/8: 10) instead of each redrawing on their own; dashboard animations pause under the screensaver. X2: 51 → 10 frames/s on an idle dashboard.

### Bug fixes

- **No crash on Android 7/8** (Shelly X2/X2i, NSPanel, older tablets): screensaver info lines with icon, Grafit keys and the charge control used calls that only exist on newer Android.
- **Picture Elements** (Int#61): image elements load reliably (before, not yet cached images often stayed empty).

## 3.3.9b6

Beta. Bug fix.

- **Less redrawing when idle**: animated weather icons (clock-weather-card) and the moving wave of active M3 sliders each scheduled their own redraws; out of step with each other the display redrew about 50 times per second without any change and kept more than one CPU core busy (Shelly XL). They now share one beat (20 frames/s, Android 7/8: 10), the analog clock and the screensaver weather land on the same frames, and animations under the screensaver pause. X2: 51 → 10 frames/s on an idle dashboard.

## 3.3.9b5

Beta. Bug fix.

- **No crash on Android 7/8** (Shelly X2/X2i, NSPanel, older tablets): screensaver info lines *with icon* and Grafit keys used a text style that only exists from Android 9 and made the app restart; the charge control (root) used a call that only exists from Android 8. Found in an Int#60 diagnostic; checked with Android lint (NewApi) for the whole app.

## 3.3.9b4

Beta. Works with integration 3.1.2 and later; the custom wake word needs integration 3.1.8b2.

- **Relays** (Int#60): after switching a relay the app reads it back; if the relay did not follow, the app log shows what was written, what was read and which node. The hardware report (diagnostics) now lists the relay nodes the app actually switches, with read/write access and current value.

## 3.3.9b3

Beta. The custom wake word needs integration 3.1.8b2.

- **Voice assistant**: custom wake word (Int#59). The integration sends the address of a microWakeWord v2 manifest (.json with the .tflite model next to it, the same format as ESPHome); the display downloads it once, checks the model (streaming input [1, n, 40] int8, 10 ms feature step, test run) and keeps it, then listens for it as wake word 1 or 2. If it does not load, the display listens for the built-in word instead and reports the reason to Home Assistant (repair).

## 3.3.9b2

Beta. Works with integration 3.1.2 and later; fast voice answers need integration 3.1.8b1.

- **Voice assistant**: streamed answers start right away (Int#62). If the assistant streams its answer (LLM conversation agent with a streaming TTS engine), the display starts speaking after the first sentence instead of waiting for the whole answer. Follow-up questions (continue conversation) still open the microphone after the answer. Other assistants work as before.

## 3.3.9b1

Beta. Works with integration 3.1.2 and later.

- **Picture Elements**: image elements now load reliably (Int#61). Before, an image that was not cached yet often stayed empty – it only appeared after it had been loaded elsewhere.
- **Atomic Calendar Revive** `showTodayTomorrow` (card 10.4 and later): for today and tomorrow the day column shows “Today” / “Tomorrow” instead of the weekday and month.

## 3.3.8

Stable release of 3.3.8b1–3.3.8b5. Works with integration 3.1.2 and later; the settings for the new features are in integration 3.1.7.

### New features

- **Screensaver preview**: the display builds the screensaver invisibly with its own settings and sends it as an image to *Screensaver › Preview* in the integration – optionally with another content, photo source, weather, time of day or with “Now playing” hidden. Works while the screensaver is running, too; the running screensaver stays untouched.
- **“Now playing” only for certain apps**: with *Only for apps* the view (and turning the screensaver on by itself) only reacts while one of the chosen apps runs on the player – e.g. Apple Music or Spotify on an Apple TV, but not YouTube.
- **Tap on “Now playing”**: tapping the cover or the title, artist, album or app opens the player like the media row of the screensaver (*Tap on media*: card pop-up, page or more info). Tapping anywhere else still ends the screensaver.
- **Cover gradient over the photo**: with the *Screensaver photo* background, the colour gradient from the cover can be laid over the photo as well, with its own strength (*Cover gradient*, 0–100 %, 0 = off).
- **M3 Cards 2.20 – Dynamic tariff card** (`custom:m3-dynamic-tariff-card`, #74): hourly/quarter-hourly prices (Tibber, Nordpool, EPEX, aWATTar … via attributes or service) as a chart with cheap/expensive bands, average, now marker, cheapest window and touch scrubbing; compact row/tile/pill layouts.
- **M3 Cards 2.20 – Plant card** (`custom:m3-plant-card`, #74): soil moisture per plant with thirst level, dry-since time, watering valves with confirmation, grouping by area with temperature/humidity, auto-discovery of moisture sensors.

### Improvements

- **Smooth cover change**: a new cover and the background gradient fade over (0.7 s) instead of switching abruptly, also when another player takes over.
- **M3 power list `energy_untracked`** (#74): shows the untracked rest of a parent device (parent minus its sub-devices from the energy settings).
- **M3 room card `categories[].add_entities`** (#74): extra entities per category, also from other domains, with toggle and sheet.
- **M3 waste and solar battery `expand_on_tap`** (#74): expanding and collapsing animates smoothly instead of jumping.

## 3.3.8b5

Beta. Works with integration 3.1.2 and later. Rest of M3 Cards 2.20 native (HA-Panel#74).

- **Dynamic Tariff Card** (`custom:m3-dynamic-tariff-card`, new): hourly electricity prices from Tibber, Nord Pool, EPEX Spot or aWATTar – from the sensor's attributes or a service (`service`, `service_data`). Price now and its level (cheap/average/expensive/negative, relative to the day's average or fixed thresholds), how long it lasts, the next price, a bar chart for today, tomorrow or the next 24 h with the cheapest window, the peak and the average; tap or drag across the chart for a bar's details. Compact `layout: row | tile | pill` with `expand_on_tap`.
- **Plant Card** (`custom:m3-plant-card`, new): soil moisture of every plant (moisture sensors or `plant.*`), thirstiest first, dry since (from the history), overdue and too wet, grouping by area or floor with the area's temperature and humidity, a valve per plant or per area (with confirmation), `max_visible`, `auto_discover` with area/floor/label filters, compact sizes with `expand_on_tap`.
- **Power List Card** `energy_untracked` (with `source: energy`): a device the Energy dashboard has others *included in* shows only the power they leave untracked.
- **Room Card** `categories[].add_entities`: devices of any kind, also from other rooms, join a category tile (e.g. a heater plug under climate); with an own domain name a category of its own. Each device counts as active by its own kind, a mixed tile toggles with `homeassistant.toggle`.
- **Waste and Solar Battery Card** `expand_on_tap`: the compact card now opens and closes as one moving surface – the frame eases to its new height, the content comes in block by block (off with `animation: off`).

## 3.3.8b4

Beta. Works with integration 3.1.2 and later; the new setting is in integration 3.1.7b4.

- **Tap on “Now playing”**: tapping the cover or the title/artist/album/app text opens the player like the media row of the screensaver (setting *Tap on music*: card pop-up, page or more info). Tapping anywhere else still ends the screensaver.
- **Photo background with cover colours**: with the photo background, the colour gradient from the cover can now be laid over the photo as well, with its own opacity in percent (*Cover gradient*, 0 % = off).
- **Smooth cover change**: a new cover and the background gradient fade over instead of switching abruptly.

## 3.3.8b3

Beta. Works with integration 3.1.2 and later; the preview needs integration 3.1.7b1 or later.

- **Screensaver preview while the screensaver runs**: the preview is always built in its own invisible instance, so the chosen content, photos, weather and time of day apply while the screensaver is running, too; the running screensaver stays untouched.

## 3.3.8b2

Beta. Works with integration 3.1.2 and later; the setting is in integration 3.1.7b2.

- **“Now playing” only for certain apps**: with *Only for apps* the view (and turning the screensaver on by itself) only reacts while one of the chosen apps runs on the player – e.g. Apple Music or Spotify on an Apple TV, but not YouTube.

## 3.3.8b1

Beta. Works with integration 3.1.2 and later; the preview needs integration 3.1.7b1.

- **Screensaver preview for the settings page**: the display builds the screensaver invisibly with its own settings and optional overrides (content, photo source, weather, time of day, Now playing) and sends it as an image to *Screensaver › Preview* in the integration.

## 3.3.7

Stable release of 3.3.7b1–3.3.7b5. Works with integration 3.1.2 and later; the settings for the new screensaver options are in integration 3.1.6.

### New features

- **Spook action buttons** ([#73](https://github.com/chochb/HA-Panel/issues/73)): the tile feature `custom:spook-action-buttons-feature` from Spook is drawn natively. Each button has an icon and/or label and its own tap action, optionally with a confirmation; a button with its own entity lights up in that entity's state colour. Works on tile, area and thermostat cards.
- **M3 Cards 2.20 options**: group card `columns` (up to six cards side by side); cover and mini cover card `set_on_release` (the slider sends the position once, when it is let go); appliance card `show_status_line`/`status_line` and `show_status_chip`/`status_chip`; multi graph `chip_unit: full` and every chip shows its own sensor's unit; solar battery card compact `layout: row | tile | pill` with `expand_on_tap`.
- **“Now playing” background of your choice**: *Cover colour* (a calm gradient from the cover's colour) or *Screensaver photo* – the screensaver's photo and weather animation behind a pane of glass, darkened 0–90 %. With *Cover colour*, *Without cover: screensaver photo* uses the photo whenever the playback has no cover.
- **“Now playing” clock and weather placed freely**: each top or bottom, left, centre or right; the same position stacks them.

### Improvements

- **“Now playing” easier to read**: clock, weather, cover, title, artist and buttons are larger (the clock and weather were hard to read on the X2), the cover fills more of a portrait display.
- **German time with “Uhr”** in “Now playing” (“11:15 Uhr”, 24 h).

### Bug fixes

- **M3 climate and lights overview empty** ([#70](https://github.com/chochb/HA-Panel/issues/70)): an empty `include_state: []` (as the card editor writes it) no longer hides every room.
- **Screensaver weather line broke word by word** in narrow columns (X1 with large font, [Int#58](https://github.com/chochb/HA-Panel-Integration/issues/58)): it now wraps only between the values and uses a smaller font for a value that does not fit; the digital clock shrinks instead of being cut off.
- **“Now playing” background** showed the enlarged, sharp cover instead of a calm background.

## 3.3.7b3

Beta. Works with integration 3.1.2 and later.

- **Spook action buttons** (#73): the tile feature `custom:spook-action-buttons-feature` from Spook is drawn natively. Each button has an icon and/or label and its own tap action, optionally with a confirmation; a button with its own entity lights up in that entity's state colour. Works on tile, area and thermostat cards.

## 3.3.7b1

Beta. Works with integration 3.1.2 and later.

- **M3 Cards 2.20 options**: group card `columns` (cards side by side, up to six to a row); cover card and mini cover card `set_on_release` (the slider sends the position once, when it is let go); appliance card `show_status_line`/`status_line` and `show_status_chip`/`status_chip` (leave out the line under the name or the pill, or give them your own text, a template included); multi graph `chip_unit: full` ("21.4 °C" instead of "21.4°"), and every chip now shows its own sensor's unit ("699 W" instead of "699°" on a card without `device_class`); solar battery card compact `layout: row | tile | pill` with `expand_on_tap`.

## 3.3.6

Stable release of 3.3.6b1–3.3.6rc4. Works with integration 3.1.2 and later; the settings for the new features are in integration 3.1.5.

### New features

- **New screensaver clocks** (HP-152): besides digital and analog now flip clock, wall clock, word clock (German or English grid, minutes as corner dots), M3 clock, Clock-Weather, big bold with a colour gradient from the photo, and minimal stacked. Font and colour can be set, also for the digital clock.
- **Screensaver “Now playing”** (HP-149): while a chosen media player plays, the screensaver shows a large cover with the cover as soft background, title, artist, album, progress and previous/play/next buttons; clock and weather stay small at the top. With several media players you choose which of them trigger it; content (title, artist, album, app) and cover follow the media settings. Optionally the screensaver turns on by itself when playback starts.
- **Pop-ups in one look** (HP-151): cards HA Panel shows as pop-up (tap in the screensaver, card of a notification, HOMEii) take the colour of the card and follow the per-display settings – centred or sheet from the bottom, size, corners, background blur (Android 12+), dimming, opacity, close on tap outside or automatically. Per card via `hapanel_popup:` in the card YAML.
- **Back button on subviews** (HP-150): without a title bar, subviews and dashboards shown for now get a round back button top left – per display and per subview switchable in the integration.
- **Tap on music and weather in the screensaver opens any card**: a card as pop-up, a page, or more info.
- **Rain and snow look more real** (HP-143): gusts of wind, drifting snowflakes, rings and splashes where raindrops hit the ground, soft mid-distance and out-of-focus near flakes.
- **HOMEii Music Flow – Quick play**: pin up to five tracks, albums, artists, playlists or stations and open them from the Quick play fan (hold *Library*), shared through the HOMEii Flow Engine with `shortcut_scope`.
- **Remaining Home Assistant actions** ([#69](https://github.com/chochb/HA-Panel/issues/69)): *navigate* keeps a history like the browser (*Back*, `navigation_replace`), *url* opens the device's browser, *assist* starts a voice session or the Assist dialog.

### Improvements

- **More info of unavailable entities** shows the reason, since when and the last known state like Home Assistant; cards of unknown entities show *Entity not found*.
- **Features and cards closer to Home Assistant**: valve open/close as a switch (buttons for assumed state), humidifier toggle and target humidity slider, humidifier cards with target and current humidity, fan preset and direction icons, lawn mower *Dock* greyed out while docked, climate fan and swing icons, cover tilt slider with slat pattern, open covers blue like HA 2026.12.
- **Card style M3 removed**: badges always follow the theme and more-info always shows Home Assistant's content; a card's own `detail_mode: sheet` still applies.

### Optimizations

- **Screensaver fields stay in place** when live badges appear and shrink if needed, instead of sliding below the badges.
- **Date off means no date at all**: also hides the date inside the clock and the date of the M3 and stacked clocks.
- **Drawn clocks follow the theme** colour when no own colour is set; the digital clock stays on one line and shrinks in portrait.

### Bug fixes

- **M3 cards empty after a reconnect** ([#70](https://github.com/chochb/HA-Panel/issues/70)): requests open while the connection drops are retried, and the shared sensor search gives up after 15 s and tries again; while searching the cards stay empty instead of showing *No temperature sensors found*.
- **Screensaver clock cut off** in portrait when a live badge was shown.
- **Clocks invisible in a light theme** (white text on a light background).
- **“Now playing” without clock** for analog and drawn clocks, background shining through while the cover loaded, empty cover box without a picture.

## 3.3.6rc4

Release candidate on top of 3.3.6rc3. Works with integration 3.1.2 and later; choosing the media players for "Now playing" needs integration 3.1.5rc6.

- **Now playing: choose which media players may trigger it** when several are set for the screensaver (empty = all). Auto-on follows the same choice.
- **Now playing shows the clock** for every clock style (analog and drawn clocks had none in the header).
- **Now playing follows the media settings**: title, artist, album and app/source as ticked, cover only when "Show cover" is on and a picture exists (no empty cover box).
- **Now playing has an opaque background** while the cover is still loading or missing (photo and tiles shone through before).
- **Date off means no date at all**: also hides the date inside the clock and the date of the M3 and stacked clocks.

## 3.3.6rc3

Release candidate on top of 3.3.6rc2. Works with integration 3.1.2 and later.

- **Screensaver: clock no longer cut off** when a live badge is shown at the top: the field now keeps its place, leaves room below the badge and shrinks if needed (big clock top left in portrait was cut in half before).
- **Digital clock with seconds stays on one line**: too wide in portrait, the font gets smaller instead of wrapping.
- **Drawn clocks follow the theme** without their own colour: dark text in a light theme (word clock, bold, stacked … were white and invisible on a light background).

## 3.3.6rc2

Release candidate on top of 3.3.6rc1. Works with integration 3.1.2 and later; the new clocks need integration 3.1.5rc4.

- **New screensaver clocks** (HP-152): besides digital and analog now flip clock, wall clock, word clock (German or English grid, minutes as corner dots), M3 clock, Clock-Weather (weather symbol and condition next to the time), big bold with a colour gradient taken from the photo, and minimal stacked. Font (system, light, serif, monospace, condensed, rounded) and colour can be set, also for the digital clock.

## 3.3.6rc1

Release candidate on top of 3.3.6b9. Works with integration 3.1.2 and later; the pop-up settings need integration 3.1.5rc3.

- **Pop-ups in one look** (HP-151): cards HA Panel shows as pop-up (tap in the screensaver, card of a notification, HOMEii) take the colour of the card – card colour or entity colour, lights in their light colour – and follow the per-display settings: centred or sheet from the bottom, width/height, corners, background blur (Android 12+), dimming, opacity, close on tap outside, close automatically. Per card via `hapanel_popup:` in the card YAML.
- **Card style M3 removed**: badges always follow the theme and more-info always shows Home Assistant's content. A card's own `detail_mode: sheet` (M3 Cards) still opens its sheet.

## 3.3.6b9

Beta on top of 3.3.6b8. Works with integration 3.1.2 and later; the settings need integration 3.1.5rc2.

- **Screensaver “Now playing”** (HP-149): while a media player chosen for the screensaver plays, the screensaver shows a large cover with the cover as soft background, title, artist, album, progress and previous/play/next buttons; clock and weather stay small at the top. The buttons work without closing the screensaver. Optionally the screensaver turns on by itself when playback starts (display on and untouched for 10 s).

## 3.3.6b8

Beta on top of 3.3.6b7. Works with integration 3.1.2 and later.

- **M3 cards stay empty after a reconnect** (HA-Panel#70): after the display lost and regained the connection to Home Assistant, M3 cards that search their sensors themselves (Climate overview, Multi graph, Openings, Router, Presence) could stay empty – *No temperature sensors found* – until the app was restarted. Requests still open when the connection drops are now answered with an error and retried, and the shared sensor search gives up after 15 s and tries again.
- **M3 cards while searching**: Climate overview, Multi graph and Openings stay empty while their sensor search is still running instead of briefly showing *No temperature sensors found* / *No entities*; that message only appears once the search has finished.

## 3.3.6b7

Beta on top of 3.3.6b6. Works with integration 3.1.2 and later.

- **Rain and snow in the screensaver look more real** (HP-143, like Apple Weather): wind comes in gusts – rain leans more or less, snowflakes drift and sway with the gusts and wrap around the screen edges. Raindrops hitting the ground leave small rings and splashes in the lower half of the picture. Mid-distance snowflakes are soft and slightly larger, near ones big and out of focus.

## 3.3.6b6

Beta on top of 3.3.6b5. Works with integration 3.1.2 and later; the switch in the integration needs 3.1.5b9.

- **Back button on subviews can be turned off** (HP-150): without a title bar, subviews and dashboards shown for now get a round back button top left. New switch *Back button on subviews* per display (integration: Dashboard and appearance › Display; on the display: Settings › Screen), default on. Turn it off if your dashboard brings its own back buttons (e.g. Bubble Card, M3 navigation). Going back by gesture or key still works; with the title bar on, its back arrow stays. **Per subview** (integration *Subviews › Choose …*): single subviews, and dashboards shown for now, can differ from the switch; new subviews follow the switch.

## 3.3.6b5

Beta on top of 3.3.6b4. Works with integration 3.1.2 and later. Remaining Home Assistant frontend actions (HA-Panel#69).

- **Navigate action**: the display keeps a history like the browser in Home Assistant – *Back* returns to the previous view or dashboard; `navigation_replace: true` replaces the current place instead of adding one.
- **URL action** (`url_path`): opens the address in the device's browser (no embedded web view); a path without scheme is relative to Home Assistant. Without a browser a hint appears.
- **Assist action**: with `start_listening` and the display's voice assistant on, a voice session starts right away; otherwise the Assist dialog opens for typed requests, using `pipeline_id`.
- **More info of unavailable entities**: like Home Assistant, entities that Home Assistant doesn't know or that their integration doesn't provide show the reason (not found, not provided, disabled, integration state), when they became unavailable and their last known state instead of the controls.
- **Entity not found**: tile cards and entities rows of an entity that Home Assistant doesn't know show the warning *Entity not found* like Home Assistant (was an empty card with a dash).

## 3.3.6b4

Beta on top of 3.3.6b3. Works with integration 3.1.2 and later.

- **Lawn mower commands**: *Dock* is greyed out while the mower is docked, like in Home Assistant.
- **Climate fan modes**: low, medium and high use Home Assistant's speedometer icons.
- **Climate horizontal swing modes**: own icons like Home Assistant (arrow-expand-horizontal for on).
- **Cover tilt position**: the slider looks like Home Assistant's – a cursor instead of a filled bar, open on the left and a slat pattern that follows the tilt.
- **Covers**: open covers are blue like in Home Assistant 2026.12 (was purple).

## 3.3.6b3

Beta on top of 3.3.6b2. Works with integration 3.1.2 and later.

- **HOMEii Music Flow – Quick play**: pin up to five tracks, albums, artists, playlists or stations from the ⋮ menu of the library, and hold the Library button to open the Quick play fan (pins first, then pinned stations and recently played). *Edit* removes pins. With `shortcut_scope: user` or `global` the pins are shared through the HOMEii Flow Engine (1.3.1 or later), otherwise they stay on the display ([r11a/homeii-music-flow#115](https://github.com/r11a/homeii-music-flow/issues/115)).

## 3.3.6b2

Beta on top of 3.3.6b1. Works with integration 3.1.2 and later.

- **Valve open/close feature**: now a switch between open and closed, as in Home Assistant. Valves that report an assumed state, or whose state is unknown, get buttons instead – close, stop and open, each only if the valve supports it. Before, there were always three buttons, including a stop button the valve may not have.
- **Humidifier features**: *Humidifier toggle* is now a choice between off and on with Home Assistant's icons, and *Target humidity* shows a slider unless `style: buttons` is set (it showed buttons by default). The step follows `target_humidity_step`.
- **Humidifier cards**: the humidifier card shows the target humidity while the humidifier is off too, with the humidity icon next to the current value. Mushroom's humidifier card shows the current humidity next to the state, also while off. Values like 42.0 % read 42 % on these cards and in tiles.
- **Fan features**: *Fan preset modes* and *Fan direction* use Home Assistant's icons (a dot for each preset, rotate right/left for the direction).

## 3.3.6b1

Beta on top of 3.3.5. Works with integration 3.1.2 and later; the setting in the screensaver card needs integration 3.1.5b5.

- **Tap on music and weather in the screensaver opens any card**: tapping music or weather in the screensaver opens per the screensaver card's *Tap on music* / *Tap on weather*: a card as pop-up (the first card of the chosen type in the dashboard, with the tapped entity), a page, or more info. Music stays HOMEii Music Flow by default, weather stays more info. A card the app does not know opens more info. Live badges and live activities are not affected: they open the card sent with the notification, otherwise more info.

## 3.3.5

Stable release of 3.3.5b1–3.3.5rc3. Works with integration 3.1.2 and later; integration 3.1.4 adds the weather station settings, the confirmation labels in the dashboard check and the HOMEii tap setting.

### New features

- **button-card: JavaScript templates run like in the browser** ([#64](https://github.com/chochb/HA-Panel/issues/64)): templates in `[[[ … ]]]` are executed by a real JavaScript engine (QuickJS) instead of a small expression parser – `const`/`let`, `if`, arrow functions, `map`/`filter`, template strings, `Number(…).toFixed(1)`, `Math`, optional chaining, `html` and `Intl` work in names, labels, states, icons, colors, styles, `custom_fields`, `variables` and actions. The card redraws when an entity used in a template changes, also when it is read indirectly, without `triggers_update`.
- **Power Flow Card Plus native** ([#67](https://github.com/chochb/HA-Panel/issues/67)): `custom:power-flow-card-plus` is drawn by the app with live values like the original 0.6 – grid, solar, battery, home, low-carbon, up to four devices, flows in the order of the HA energy dashboard, moving dots, colours, thresholds and actions. Not applied: `style_ha_card`/`style_card_content` and `full_size`.
- **Local weather station in the screensaver** ([Integration#58](https://github.com/chochb/HA-Panel-Integration/issues/58)) *(integration 3.1.4)*: your own sensors for temperature, humidity and rain replace the weather service's values. The rain sensor also corrects the weather (dry → clouds, rain → rain) for photo, animation and icon. Weather changes now switch the photo at once.
- **M3 Cards 2.19** ([#65](https://github.com/chochb/HA-Panel/issues/65)): nav card mini player (`media_bar`), pet card devices (feeder, litter box, fountain), media card Spotify in the library (`show_spotify`), and the new options of the appliance, printer, humidifier, detail, waste, media, pet and badge cards.
- **More-info dialog** ([#66](https://github.com/chochb/HA-Panel/issues/66)): date and time fields with pickers for `input_datetime`, `date`, `time` and `datetime`; controls for alarm panels, humidifiers, water heaters, lawn mowers, timers, updates and `timer_list`.
- **New tile features** from the coming Home Assistant frontend: `time-set` and `timer-progress`.
- **Masonry views in columns** like in the browser from 600 dp width (up to 4 columns, cards sorted by height).
- **HOMEii Music Flow**: a tap on music (live badge, live activity, screensaver) opens HOMEii as a full-screen pop-up with that player *(integration 3.1.4 for the setting)*; shared radio shortcuts with `shortcut_scope: user`/`global` (HOMEii 6.3.1, Engine 1.3.1).

### Improvements

- **Confirmations** read `confirm_text` and `dismiss_text`, and users under `confirmation.exemptions` run the action without the question, as in Home Assistant.
- **Grafit cards**: all options of Grafit 0.2.0 are known, no more "unknown option" repairs.
- **Crash loop**: the adb fallback after 30 minutes without Home Assistant now fires even while the app keeps crashing, and a final crash goes to Android's "keeps stopping" dialog instead of a black screen.

### Optimizations

- **Faster on large dashboards**: visibility conditions are checked per card in one pass instead of comparing every card with every other; hidden button-card fields are skipped in layout.

### Bug fixes

- **Memory grew with every dashboard rebuild** ([#68](https://github.com/chochb/HA-Panel/issues/68)): heading badges kept each old page alive, so the display got slower over the day. Rebuilt dashboards are released again.
- **Photo screensaver crashed on Android 7** ([Int#57](https://github.com/chochb/HA-Panel-Integration/issues/57)), for example on the Shelly Wall Display X1.
- **Invalid entity IDs broke every card**: an ID like `sensor.a|sensor.b` made Home Assistant reject the whole state subscription and all cards showed "–". Such values are now split or left out.
- **Light colour favourites stayed empty** when no favourites were saved in Home Assistant; they now show Home Assistant's default favourites.

## 3.3.4

Stable release of 3.3.4b1–3.3.4b7. Works with integration 3.1.2 and later; integration 3.1.3 adds the repairs for crashes and broken cards and draws Grafit cards in normal dashboards.

### New features

- **A broken card no longer takes the app down**: if a card fails while it is built, measured or drawn, an error card takes its place and the rest of the dashboard keeps working. The error is listed in Home Assistant under *Settings › Repairs* and in the diagnostics *(integration 3.1.3)*.
- **Safe mode**: if the app still crashes three times within five minutes, it starts once more without the dashboard, stays connected to Home Assistant and reports the crash there *(integration 3.1.3)*. As soon as the dashboard is changed in Home Assistant (or another one is chosen), the display loads it again; *Load dashboard again* on the display does the same. Before, a Shelly display went back to the Shelly app after three crashes and stayed offline.
- **Grafit cards placed by hand in a normal dashboard are drawn** ([Int#55](https://github.com/chochb/HA-Panel-Integration/issues/55)) *(integration 3.1.3)*: until now the app drew Grafit cards only in dashboards built by a strategy. A normal dashboard that contains a Grafit card (`custom:grafit-room`, `-card`, `-glance`, `-media`, `-key`, `-cameras`, also inside stacks or `grafit-columns`) is now loaded through the integration, which computes the cards' content like in the Grafit dashboard. With an older integration the dashboard shows as before.
- **HOMEii Music Flow: extras from the card** – the actions fan follows `mobile_quick_actions`: **sleep timer** (15–90 min or end of track, Music Assistant timer, cancel), **lyrics** (from Music Assistant, with `lrclib_lyrics_enabled` also from lrclib.net; synced lyrics highlight and follow the current line), **Queue Flow** (queue covers side by side, tap jumps straight to that track like card 6.3.0), **track radio** and **history** (recently played albums). Shuffle and repeat stay in the fan.
- **HOMEii Music Flow: volume wheel** – tapping the volume percentage opens the wheel (`volume_wheel`, on by default): drag around the ring, mute, close.
- **HOMEii Music Flow: radio shortcuts** – with `radio_shortcuts_enabled` (on by default) a row of up to 5 stations sits above the bottom bar; tap plays the station. The card keeps its pinned stations in the browser, which a wall display cannot read, so each display keeps its own pins: long-press a shortcut, or use the menu of a radio station in the library or search, to pin or unpin it (up to 5 per card). Without pins the row shows your radio favorites from Music Assistant.
- **m3-nav-card: card_mod on the entries** – rules for `.item`, `.item:first-child`, `.item:last-child` and `.item:nth-child(n)` with `background-image: linear-gradient(…)` plus `background-size`, `background-position` and `background-repeat` are drawn like in the browser, e.g. a thin divider before the last entry. Other images (`url(…)`, radial gradients) are not read.

### Improvements

- **PIN for the settings: one entry instead of two** ([Int#54](https://github.com/chochb/HA-Panel-Integration/issues/54)): the PIN window has its own number pad (like the Alarmo code dialog) and no longer opens the Android keyboard, which showed a second full-screen input box on small displays such as the NSPanel Pro. On low displays the keys get smaller and the explanation is left out so everything fits. A wrong PIN shows as a text line in the window.
- **Locked settings lock other apps too** ([Int#54](https://github.com/chochb/HA-Panel-Integration/issues/54)): while the settings on the display are locked (*Never*, *… with PIN* before the PIN is entered, *Only without connection* while connected), HA Panel comes back to the front after about a second if another app takes over – for example the Sonoff app via the hidden floating button of the NSPanel Pro. The other app keeps running in the background; switching to the original interface from Home Assistant works as before.
- **Touch sound in dialogs** ([#49](https://github.com/chochb/HA-Panel/issues/49)): the touch sound now also plays for buttons in dialogs – the Alarmo code dialog, the PIN window and all other HA Panel dialogs.
- **HOMEii Music Flow:** the volume slider looks like card 6.3.0 (inset track, wider grip).

### Optimizations

- **m3-nav-card with `max_width: fit`**: if the bar does not fit, the entries first move closer together and then share the width by their size – before, the last entry got only the rest and its label shrank to „H…“.
- **Subscriptions that Home Assistant refuses for lack of permission are no longer retried** every 10 s (display users are usually not admins).

### Bug fixes

- **App crashed on dashboards with certain button-cards** ([Int#56](https://github.com/chochb/HA-Panel-Integration/issues/56), [Int#52](https://github.com/chochb/HA-Panel-Integration/issues/52), [#64](https://github.com/chochb/HA-Panel/issues/64)): a `custom:button-card` that shows neither icon, name, state nor label (for example only `custom_fields`, or a name template that returns nothing) crashed the app while the dashboard was drawn. After three crashes the app stayed closed and a Shelly display went back to the Shelly app.
- **Tile card with a timer: no more "Unauthorized"** ([#62](https://github.com/chochb/HA-Panel/issues/62)): the tile subscribed to the `timer.finished` event, which Home Assistant does not allow for non-admin users such as the display user. The pulse at the end of a timer now follows the timer's own state (active → idle at `finishes_at`).
- **Alarmo Card: code dialog closes after the code** ([#49](https://github.com/chochb/HA-Panel/issues/49)): with `use_code_dialog: true` the dialog now also closes when the alarm state changes after the code was sent. Before, it only closed on Alarmo's own event, which is not matched when the alarm panel has no Alarmo area.

## 3.3.3

Stable release of 3.3.3b1–3.3.3b2. Works with integration 3.1.2; *Always, with PIN* needs it, everything else works with integration 3.1.1.

### New features

- **Settings access: Always, with PIN** *(integration 3.1.2)*: the display asks for the PIN before it opens the settings, connected or not ([Integration #54](https://github.com/chochb/HA-Panel-Integration/issues/54)).

### Improvements

- **Calendar times in badges and tiles relative like Home Assistant** ([Integration #50](https://github.com/chochb/HA-Panel-Integration/issues/50)): with `state_content`, `start_time` and `end_time` of a calendar now read like in HA (*Tomorrow*, *In 3 days*) instead of a full date. The same applies to `timestamp` of `input_datetime`, the `next_*` times of `sun` (relative) and `finishes_at` of a timer (date and time). Other date attributes and the more-info attribute list stay as in 3.3.2.
- **Timestamp sensors in heading badges** relative like Home Assistant (*In 14 hours*) instead of the full date.

## 3.3.2

Stable release of 3.3.2b1–3.3.2rc1. Works with integration 3.1.1; the settings access and the temperature correction need it, everything else works with integration 3.1.0.

### New features

- **Dates and times like Home Assistant, everywhere**: one central module formats every date and time the way the Home Assistant frontend does, following your HA profile: language, time format (12/24 h), date format (order or custom), first weekday and time zone (server or local). Relative times use HA's thresholds and wording (*Tomorrow*, *The day after tomorrow*, *Next week*). Applies to timestamp states, tiles, badges, entities and glance rows, logbook, calendar, weather and forecasts, history and statistics axes, energy period labels, the date card and the screensaver clock. M3 cards format like their original cards (with the profile hour cycle and the date order of every language), all HACS cards read timestamps like HA.
- **Settings access on the display** *(integration 3.1.1)*: per display *Always* (default), *Offline only*, *Offline only, with PIN* or *Never*. Covers every way into the settings (swipe, cog, gestures and buttons, the Android settings opened from there); an open settings page closes as soon as access is no longer allowed. Works after a restart without Home Assistant; remote administration through HA is not affected. Only a salted hash of the PIN reaches the display ([#56](https://github.com/chochb/HA-Panel/issues/56)).
- **Temperature correction for the built-in sensor** *(integration 3.1.1)*: a static offset of −10 to +10 °C per display (HA Panel page › Hardware › Sensors). The corrected value goes to the temperature sensor in HA, is shown on the display and is used by the thermostat with the display sensor, also without HA ([#53](https://github.com/chochb/HA-Panel/issues/53)).
- **M3 Cards 2.18** with the new **Pet card** (`custom:m3-pet-card`): feeding slots, chores as rings and bars, food stock with refill and edit, presets for cat, dog and other animals; tap sets the helper to now, *Undo* sets it back ([#58](https://github.com/chochb/HA-Panel/issues/58)).

### Improvements

- **M3 Cards 2.18 options**: area and floor filters (`exclude_area`, `include_floor`, `exclude_floor`), `group_by_floor`, cover card `icon_states`/`show_since`/`chips`, openings card `include_covers`, departures card line options and `show_arrival_options`, waste card calendar events, printer card `layout: appliance`, room card `category_picker_mode`, `detail_options`/`control_options` for the detail sheet ([#58](https://github.com/chochb/HA-Panel/issues/58)).
- **HOMEii Music Flow**: in a panel view the card fills the whole view like in the browser (`height` only caps it); on portrait screens the cover grows to the column width and the player is centred.
- **Entities card**: timestamp sensors are shown relative like in HA (row option `format`: `date`, `time`, `datetime`).
- **Long date with time** on displays with Android 7–13 reads like current browsers and HA ("18. Dezember 2026 um 18:00", "December 18, 2026 at 6:00 PM").
- **clock-weather-card**: the v2 options `forecast_rows`, `hourly_forecast` and `hide_forecast_section` are applied.
- **Thermostat › Temperature correction**: range widened to −10 to +10 °C; it adds to the sensor correction.

### Optimisations

- **Shelly Wall Display X1**: the proximity sensor the X1 announces but does not have is no longer read; the flickering proximity entity disappears ([Int#46](https://github.com/chochb/HA-Panel-Integration/issues/46)).
- Dates and times come from one module instead of separate formatters per card, so every card shows the same format.

### Bug fixes

- **Dates shown as raw text** ([Int#50](https://github.com/chochb/HA-Panel-Integration/issues/50)): timestamp states written with a space (`2026-12-16 00:00:00`, e.g. Waste Collection Schedule) and date attributes such as `start_time` of a calendar in `state_content` or the more-info attribute list are now formatted like HA.
- **Notification card pop-up** (`data.card` + `popup: true`) now closes together with its notification (`timeout`, `clear_notification`, removed in HA) ([Int#47](https://github.com/chochb/HA-Panel-Integration/issues/47)).
- **Bubble Card horizontal-buttons-stack** is fixed at the bottom of the screen like the original (`width_desktop`, gradient, rise animation), with extra space below the last cards.
- **M3 Cards**: rooms within a floor follow HA's area order; the openings card shows "open since" from HA's history and found covers are no longer unavailable.
- **HOMEii Music Flow**: the actions fan stays opaque (it turned see-through after the first redraw).
- History timeline labels, tile `state_content: state` and M3 camera times now look like HA.

## 3.3.1

Stable release of 3.3.1b1. Works with integration 3.1.0 (dashboard check for `uix`); older integrations keep working.

### Improvements

- **UIX support** (successor of card-mod, [Int#45](https://github.com/chochb/HA-Panel-Integration/issues/45)): `uix:` is read like `card_mod:` on cards, badges, rows, sections and views (`uix:` wins if both are set); theme styles `uix-card`, `uix-badge` and `uix-root` work like their `card-mod-*` counterparts.

### Optimisations

- Release build: more memory and a time limit for the build step (a release build could hang).

## 3.3

Stable release of 3.3b1–3.3b3. Works with integration 3.0.4.

### New features

- **HOMEii Music Flow native** – `custom:homeii-music-flow` and `custom:homeii-music-mobile` are drawn natively through the HOMEii Flow Engine (required, like the original): immersive player with blurred cover background, actions fan (shuffle, repeat, favourite, queue, players, group, transfer) and player fan, queue (play, play next, move, remove, clear), players page (volume, mute, move queue here, join/leave/dissolve groups), library (playlists, artists, albums, tracks, radio, podcasts, favourites filter, open album/playlist/artist; `mobile_library_tabs`) and search. Every item can play now, play next, be added, replace the queue, start radio or toggle favourite. Details: [wiki › HOMEii Music Flow](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow).
- **Weather Forecast Card native** – `custom:weather-forecast-card`: current weather and a scrolling daily/hourly forecast as list or chart, attribute selector, extra attributes, sun times and condition effects ([#54](https://github.com/chochb/HA-Panel/issues/54)).

### Improvements

- README: any Android device can be a wall panel, not only Shelly.
- HOMEii extras that are switched on in the card but not native yet (screensaver, lyrics, ambient light, voice, radio shortcuts, studio shortcut, theme toggle, volume wheel, power/extra buttons, hotel/night mode, quick actions other than favourite/queue) show as a *partly supported* finding with a link to the wiki; extras that are off cause no finding.

### Bugfixes

- HOMEii card: opening a card page a second time no longer restarts the app (3.3b1 only).

## 3.2.1

Stable release of 3.2.1b1–3.2.1b6. Works with integration 3.0.3; the mini graph note needs it.

### New features

- **Android tablets: real display off** – tablets without a Shelly/NSPanel profile now get screen control (window or system brightness) and can switch the display really off via Android's *Lock the screen* permission (Settings › Advanced). A row shows whether battery optimisation is off ([#21](https://github.com/chochb/HA-Panel/issues/21)).
- **Card Style Studio** – styles from the visual card_mod editor now show natively: icon colour and size on entity cards, icon size on tile/entity/Mushroom cards, accent colour on tile, button, Mushroom and gauge cards, heading style (layout, alignment, icon). Not yet: visual filters (grayscale, brightness, blur) and font colour/family.

### Improvements

- Bubble Card: with `scrolling_effect: false`, long names wrap onto two lines like the original ([HA-Panel-Integration#41](https://github.com/chochb/HA-Panel-Integration/issues/41)).
- Bubble Card: `state_content: []` shows no state line ([HA-Panel-Integration#41](https://github.com/chochb/HA-Panel-Integration/issues/41)).
- Style check knows card_mod animations and icon targets, so they are no longer reported ([HA-Panel-Integration#40](https://github.com/chochb/HA-Panel-Integration/issues/40)).

### Bugfixes

- Mini graph card: the *hover* note only appears when `show.points`/`labels` are really set to `hover` ([HA-Panel-Integration#42](https://github.com/chochb/HA-Panel-Integration/issues/42)).

## 3.2

Stable release of 3.2b1–3.2b6. Needs integration 3.0.2 for the features marked *(integration 3.0.2)*.

### New features

- **Second wake word** *(integration 3.0.2)*: two wake words listen at the same time, each with its own assistant, sensitivity, sound, volume and colour – like Voice PE. Follow-up questions stay with the assistant that started the conversation ([#48](https://github.com/chochb/HA-Panel/issues/48)).
- **Wake word sounds** *(integration 3.0.2)*: five built-in sounds or none, with their own volume; *Listen* plays them on the display ([#48](https://github.com/chochb/HA-Panel/issues/48)).
- **Visual cue for the voice assistant** *(integration 3.0.2)*: optional edge glow, bubble with text, or both, in the colour of the wake word. Shows listening, thinking, answer and error, also above the screensaver. Off by default.
- **Restart display** *(integration 3.0.2)*: Settings › System › Maintenance, gesture or key action *Restart display*. Works on the display itself via local adb (allow USB debugging once); the integration is the fallback.
- **Alarmo card** native (`custom:alarmo-card` 1.6.9): state ring with countdown, sensor messages with force arming, arm options, keypad or code dialog ([#49](https://github.com/chochb/HA-Panel/issues/49)).
- **Mini graph card** native (`custom:mini-graph-card`) ([#50](https://github.com/chochb/HA-Panel/issues/50)).
- **Search card** native (`custom:search-card`, used by the simon42 strategy 1.5.0).
- **card_mod animations** *(integration 3.0.2)*: `@keyframes`/`animation` on `ha-card` and icons, animated GIF/WebP in picture cards; can be switched off per display ([HA-Panel-Integration#40](https://github.com/chochb/HA-Panel-Integration/issues/40)).
- **Slovak** app texts – HA Panel now speaks 8 languages.

### Improvements

- clock-weather-card in all languages of the card; the 24-hour format follows the HA profile everywhere.
- Mini graph legend with spacing, Alarmo key text adapts to the key size, button-card `spin` follows animations.
- Heading badges accept `show_name`.

### Optimizations

- The second wake word runs on the same microphone and audio frontend; measured on a Wall Display X2 it adds about 1.5 % of one CPU core.

### Bugfixes

- Voice errors are shown once (bubble or status line, not both).
- Restart display waits up to 8 s for adb after switching it on.

## 3.1

Stable release of 3.1b1–3.1rc2. Needs integration 3.0.1 for the features marked *(integration 3.0.1)*.

### New features

- **Modes** *(integration 3.0.1)*: the display knows its mode (Standard, Do not disturb, Focus, Sleep or your own). Settings › Screen shows the active mode; tapping it opens the quick selection with a duration (until changed, 1, 3 or 8 hours). New gesture/key action *Choose mode*. Optional *Mode icon* on the left of the screensaver's badge bar.
- **Diagnostics for bug reports** *(integration 3.0.1)*: the app answers *Download diagnostics* with its log (last 500 lines), crash reports with stack trace, screen and hardware state, memory use and the last 120 proximity/light sensor changes. IP/MAC addresses, e-mail addresses, host names and tokens are removed on the display.
- **Verbose logging** *(integration 3.0.1)*: *Enable debug logging* for HA Panel in Home Assistant switches the displays to verbose logging too; their anonymised log lines, sensor values and brightness changes go into the Home Assistant log.
- **M3 Cards 2.17.0** ([#46](https://github.com/chochb/HA-Panel/issues/46)): label filters on battery, leak, occupancy, openings, power list, presence, top consumers, updates and the room card; media card `players`, `player_grouping`, `hide_when_idle`; room card `active_*` per category; cost card `export_compensation`, `daily_fee_entity`, `currency_position`; energy usage `split_grid`; collapsible climate overview; calendar `all_day_style: compact`; aquarium `leak_entities`; openings `show_chips_when_closed`.
- **Grafit Cards 0.1.2** ([#45](https://github.com/chochb/HA-Panel/issues/45)): camera card `grafit-cameras` (still image every 10 s while visible, tap opens live), "N batteries low" opens the list per device, the room name opens the room.

### Improvements

- Crashes: the stack trace is kept on the display (last 5 crashes) instead of being lost with the automatic restart.
- Sonoff NSPanel Pro (Gen1 and Gen2) report their proximity sensor as 0/1 like Sonoff's own MQTT state; occupied/free change at once. Raw value and range are reported to HA for diagnosis ([HA-Panel-Integration#38](https://github.com/chochb/HA-Panel-Integration/issues/38)).
- Gestures: edge swipes use the real screen size and a slightly wider edge strip (28 dp), so swiping up from the bottom edge is recognised reliably.
- Settings › Appearance: the light/dark selection is now called *Light/Dark*.

### Optimizations

- Verbose logging writes sensor values at most every 2 s per sensor, with the number of changes and their range.

### Bugfixes

- Sections views with conditional sections no longer start as one column after a restart, and the clock-weather card shows its forecast once the weather entity reports ([#47](https://github.com/chochb/HA-Panel/issues/47)).
- The wake word confirmation sound plays on the media stream; Stargate mutes the notification stream at boot, so it was silent on Shelly displays ([#48](https://github.com/chochb/HA-Panel/issues/48)).
- Wall Display XL: the screen no longer turns itself back on after `light.turn_off` with auto-off, and no longer flashes while "off" (Stargate's own brightness automation is switched off by integration 3.0.1).
- The 120 Gen1 NSPanel Pro never read "occupied" ([HA-Panel-Integration#38](https://github.com/chochb/HA-Panel-Integration/issues/38)).
- A temporary mode shows "until HH:MM" instead of a cut-off "temporary".
- Vacuum `show_battery: not_full` hides a full battery on the dock even when the robot still reports charging (M3 2.17.0).

## 3.1rc2 (beta)

### Changes

- Screensaver mode: instead of the chip under the clock, the icon of the active mode now sits on the left of the badge bar, and only with the new option *Mode icon* (integration 3.0.1rc1, default off).

## 3.1rc1 (beta)

### New features

- Screensaver: a small chip under the clock shows the active mode (e.g. *Do not disturb · until 14:22*) whenever the display is not in *Standard*.

## 3.1b11 (beta)

### Bugfixes

- Settings › Screen › Mode: a temporary mode now shows "until HH:MM" under the label instead of a cut-off "temporary".
- Settings › Appearance: the light/dark selection is now called *Light/Dark* (was *Mode*, same name as the new modes).

## 3.1b9 (beta)

### New features

- **Modes** (integration 3.0.1b9): the display knows its mode (Standard, Do not disturb, Focus, Sleep or your own). Settings › Screen shows the active mode; tapping it opens the quick selection with a duration (until changed, 1, 3 or 8 hours). New gesture/key action *Choose mode*.

## 3.1b8 (beta)

### Optimizations

- Verbose logging: sensor values are logged at most every 2 s per sensor, with the number of changes and their range (the XL light sensor alone produced several lines per second).

## 3.1b7 (beta)

### New features

- Verbose logging: when *Enable debug logging* is switched on for HA Panel in Home Assistant (integration 3.0.1b8), the displays switch to verbose logging too. Their log lines (anonymised) go into the Home Assistant log, plus sensor values (proximity, lux), every brightness change and brightness changes made by other apps (checked every 5 s). Switching debug logging off returns to normal; verbose ends after 24 h at the latest.
- Diagnostics: the report now contains the last 120 changes of the proximity and light sensors with time.

## 3.1b6 (beta)

### New features

- Diagnostics for bug reports: the app now answers the integration's "Download diagnostics" (integration 3.0.1b6) with its log (last 500 lines), crash reports with stack trace, screen and hardware state and memory use. IP/MAC addresses, e-mail addresses, host names and tokens are removed before anything leaves the display. See the wiki page [Reporting issues](https://github.com/chochb/HA-Panel-Integration/wiki/Reporting-Issues).

### Improvements

- Crashes: the stack trace is now kept on the display (last 5 crashes), not only the error message. Before, it was lost with the automatic restart.

## 3.1b5 (beta)

### Bugfixes

- Sonoff NSPanel Pro (HA-Panel-Integration#38): both Gen1 and Gen2 report their proximity sensor as 0/1 (1 = someone in front), like Sonoff's own MQTT state. The app now uses that value directly: occupied/free change at once, without the 3 s hold. The 120 Gen1 never read "occupied" before (it was treated as a reflectance sensor); the threshold entity only applies to real reflectance sensors and stays unavailable otherwise. The screen is woken by the same evaluation.
- Gestures: edge swipes use the real screen size (a hidden navigation bar was left out) and a slightly wider edge strip (28 dp), so swiping up from the bottom edge is recognised reliably.

## 3.1b4 (beta)

### Bugfixes

- Wall Display XL: the brightness guard from 3.1b3 is removed again – it made the screen flash briefly while "off". The real cause was Shelly Stargate's own brightness automation in the background, which the integration (3.0.1b5) now switches off.

## 3.1b3 (beta)

### Bugfixes

- Sonoff NSPanel Pro (HA-Panel-Integration#38): the proximity sensor in HA now follows the sensor. "Near" is held for at least 3 s, so that short approaches reach HA (120 Gen1 always read "free"). On the 86 Gen2 the "far" level is learned from the values, because the sensor never reaches its maximum range (it always read "near").
- Proximity: raw value and range (and on the NSPanel Pro the learned levels) are reported to HA for diagnosis.
- Wall Display XL: the 3.1b2 change to reading the screen state is reverted; instead the app restores its brightness when the backlight is changed from outside (the Shelly service writes the Android minimum).

## 3.1b2 (beta)

### Bugfixes

- Wall Display XL: the screen no longer turns itself back on after `light.turn_off` with auto-off. The backlight file reads the Android minimum while the app has the screen off, which was taken as "on".

## 3.1b1 (beta)

### New features

- **M3 Cards 2.17.0** ([#46](https://github.com/chochb/HA-Panel/issues/46)):
  - Label filters `include_label` / `exclude_label` on battery, leak, occupancy, openings, power list, presence, top consumers and updates; `include_labels` / `exclude_labels` on the room card. Device labels count too.
  - Media card: `players` (hold or "+N" to switch, the playing one comes first), `player_grouping` (join/leave, group volume), `hide_when_idle`; a custom `icon` shows in every state.
  - Room card: per category `active_entity`, `active_style` (tint, badge, dot, none), `active_icon`, `active_color`; Jinja in `hidden` / `visible` of nested cards.
  - Cost card: `export_compensation` (minus export earnings), `daily_fee_entity`, `currency_position`.
  - Energy usage: `split_grid` (one row per grid import). Climate overview: `collapsible`, `default_collapsed`, `collapse_memory`, `collapse_state_entity`.
  - Calendar `all_day_style: compact`, aquarium `leak_entities`, openings `show_chips_when_closed`.
- **Grafit Cards 0.1.2** ([#45](https://github.com/chochb/HA-Panel/issues/45), needs integration 3.0.1b1): camera card `grafit-cameras` (still image every 10 s while visible, tap opens live), "N batteries low" opens the list per device, the room name opens the room.

### Bugfixes

- Vacuum `show_battery: not_full` hides a full battery on the dock even when the robot still reports charging (M3 2.17.0).

## 3.0

Major release: everything since 2.53. Some features need integration 3.0.0.

### New features

- **Screensaver gestures**: swipe left/right for the next/previous photo, up to the dashboard, down to turn the screen off, double tap pauses (small pause mark); two-finger swipe down starts the screensaver. Gestures also work when the swipe starts on an entity or badge.
- **Live activities in the screensaver**: swipe a badge or activity away (it follows the finger), swipe the expanded activity to collapse it, tap it to open its card or entity pop-up; the same mute/delete and hold options as on the dashboard. Widgets covered by live badges slide aside.
- **Cards in notifications**: `data.card` opens as a pop-up when the notification is tapped (`card_size`, `popup: true`).
- **History**: the display reports what switched the screen, the screensaver or the local thermostat and why; actions from the display name the display in Home Assistant's logbook and *What happened*.
- **Touch sound**: short click when tapping controls, with its own volume slider in the device settings; works in silent ringer mode.
- **card_mod on all native cards**: background (also `linear-gradient`), border (width, colour, dashed/dotted), radius, shadow, opacity and CSS variables; Jinja templates rendered live; icon styling via `ha-state-icon`, `ha-icon` and `ha-tile-icon`; tile text via `ha-tile-info`; `config` and `entity` variables like card-mod (#25).
- **simon42 climate group card** drawn natively (live regrouping by heating, cooling, idle, off).
- **Grafit `palette: ha`** uses the Home Assistant theme colours.

### Improvements

- **Screensaver readability adapts to the photo**: brightness measured under every element, soft backdrop in the element's shape, stronger on bright photos, text shadows, analog clock with light hands and an adaptive disc.
- **Screensaver info entities**: multi-line layout and a name per entity.
- **Live badges**: tapping a badge expands the live activity; holding it shows the entity. On by default in the screensaver.
- Switching the display on lifts the "only when someone is present" lock for live activities until it goes off.
- **Text fields in M3 pop-ups**: dictation microphone, the keyboard no longer covers the pop-up, no full-screen white text box.
- M3 departures card: `hero_time_format` and 12/24-hour clock (m3-cards 2.16).
- Self-check: the hardware report includes the clock and time zone.
- Card packages removed; the Home Connect cards are built in and work as before.
- README shorter, all device types on equal footing.

### Optimisations

- Grafit dashboard: a tapped key switches at once and the live answer confirms it; live answers only rebuild the regions that changed.

### Bug fixes

- A card_mod template Home Assistant rejects no longer leaves an empty space; the card is shown without its style (#25).
- A closed cover (0 %) shows the position track and handle like Home Assistant.

## 3.0rc1 (beta)

- Actions from the display (switching a light, a scene, a script …) name the display in Home Assistant: the logbook and
  *Activity › What happened* show e.g. "triggered by Living room Shelly Wall Display XL" instead of only the HA Panel
  user (HP-127, needs integration 3.0.0rc3; with an older integration the app calls Home Assistant directly as before).
- README shorter, all device types on equal footing, screenshots as a slideshow.

## 3.0b9 (beta)

- card_mod templates ([#25](https://github.com/chochb/HA-Panel/issues/25)): `config` (the card's configuration, e.g.
  `config.entity`) and `entity` are available like in card-mod. A template Home Assistant rejects no longer leaves an
  empty space: the card is shown without its style.
- card_mod on badges (`entity`, `shortcut`, `state-label`): icon colour, size, opacity and glow via `ha-icon` /
  `ha-state-icon`, with Jinja.
- card_mod on tiles: `ha-tile-icon` (`color`, `--tile-icon-color`) and `ha-tile-info$` (`.primary` / `.secondary`:
  `color`, `font-size`, `font-weight`).
- Cover position feature: a closed cover (0 %) shows the track in the "open" colour and the handle, like Home Assistant.

## 3.0b8 (beta)

- Card packages removed (HP-136): no more download from the catalog or from `/config/www/hapanel/cards/`.
  The Home Connect cards (dishwasher, dryer, washer, oven, coffee) are built into the app and work as before.
- M3 departures card: hero_time_format (countdown, clock, both) and clock times follow the 12/24-hour setting (m3-cards 2.16).

## 3.0b6 (beta)

- card_mod with Jinja ([#25](https://github.com/chochb/HA-Panel/issues/25)): templates in `card_mod.style` are
  rendered live by Home Assistant on every native card; the card restyles when the result changes.
- card_mod icon styling: `ha-state-icon` takes `color` (or `--card-mod-icon-color`), `opacity`, `--mdc-icon-size`
  (also `vw`/`vh`) and a glow via `filter: drop-shadow(…)`.

## 3.0b5 (beta)

- card_mod (HP-126): `background: linear-gradient(...)` is drawn as a gradient on native cards, and `border-style`
  `dashed`/`dotted` (also inside `border: 2px dashed …`) draws a dashed or dotted frame instead of a solid line.
- Card packages: an older local copy in `/config/www/hapanel/cards/` no longer hides a newer catalog version of the
  same card (fixes findings like "option aquastop_entity unknown" on Home Connect cards with a local 1.0.0 copy).

## 3.0b4 (beta)

- Self-check (HP-128, integration 3.0.0b2): the hardware report now includes the display's clock and time zone, so the
  self-check can compare them with Home Assistant.

## 3.0b1 (beta)

- History (HP-127, integration 3.0.0b1): the display reports what switched the screen, the screensaver or the local
  thermostat and why (touch, proximity, gesture, key, presence, motion, notification, timeout, schedule, temperature,
  Home Assistant). Shown in the Home Assistant logbook and the new "History" card in the sidebar.
- card_mod on the card itself (HP-126) now works on all native cards like theme styles: background, border (none,
  width, colour), border-radius, box-shadow, opacity and CSS variables on `ha-card` (without Jinja; with Jinja on the
  cards that already supported it).

## 2.54b9 (beta)

- Grafit dashboard responds faster (integration 2.4.7b7): a tapped key switches at once and the live answer confirms
  it (or reverts after 5 s); a live answer only rebuilds the regions that changed instead of the whole card. The perf
  log shows the time from tap to live answer.

## 2.54b8 (beta)

- Screensaver: a swiped live badge or activity now follows the finger and slides out. Swiping the expanded activity
  only collapses it (the badge stays); swiping the badge removes the activity.
- Screensaver: when live badges would cover a widget (e.g. the clock on a portrait X2), that widget slides down below
  them with a short animation and slides back once the badges are gone. Widgets that are not covered stay in place.

## 2.54b7 (beta)

- Grafit dashboard: `palette: ha` in the strategy (or on a Grafit card) now uses the Home Assistant theme colours
  instead of Grafit's own palette, with the same contrast fallback as Grafit in the browser.

## 2.54b6 (beta)

- Screensaver: swiping a live activity (badge or expanded card) sideways dismisses it; the screensaver stays open.
- Screensaver gestures also work when the swipe starts on an entity or badge; previously touching any element closed
  the screensaver immediately.

## 2.54b5 (beta)

- Screensaver gestures (HP-115, integration 2.4.7b6): swiping left/right shows the next/previous photo, up goes to the
  dashboard, down turns the screen off, a double tap pauses the slideshow (small pause mark); a single tap still closes
  the screensaver. Assignable in HA, including "Send to HA". Swiping down with two fingers starts the screensaver.
- Screensaver info entities (HP-121): multi-line layout (name above, smaller value below) and a name per entity like
  the tile card (entity, device, area, floor or own text).
- Live activities in the screensaver: tapping the expanded activity now opens its card or entity pop-up on top of the
  screensaver instead of closing it.

## 2.54b4 (beta)

- Presence: with "live activities only when someone is present", switching the display on (by hand, automation or
  touch) now shows the running live activities until the display goes off again. Activities that arrived while the
  display was off keep running in the background and appear as soon as it is switched on.

## 2.54b3 (beta)

- simon42 dashboards: the climate group card of the next simon42 release (`custom:simon42-climate-group-card`) is
  drawn natively; thermostats move live between heating, cooling, idle and off, with area headings when
  "group by areas" is on (integration 2.4.7b4).

## 2.54b2 (beta)

- Notifications can carry cards: `data.card` (one card or a list, like in the dashboard) opens as a pop-up when the
  notification is tapped; `card_size` normal/wide/fullscreen, `popup: true` opens it as soon as it arrives (HP-129,
  integration 2.4.7b2).
- Live badges: tapping a badge now expands the live activity; holding the badge, or tapping the activity, shows the
  entity as a pop-up. The previous behaviour can be chosen in HA ("Tapping a badge": Open entity) (HP-130).

## 2.54b1 (beta)

- Text fields in M3 popups (e.g. the M3 to-do card): microphone for dictation in the field, the keyboard no longer
  covers the popup, and the keyboard's microphone no longer opens a full-screen white text box (HP-125).
- Screensaver on photos: readability adapts to the photo. The brightness under every element (also the clock) is
  measured; the soft gradient now follows the element's shape and gets stronger on bright photos, text shadows grow
  with the brightness, and without a backdrop text switches to dark grey on very bright photos. The analog clock uses
  light hands and numbers with a shadow, its disc darkens more on bright photos. The tile behind "now playing"
  disappears when playback ends (HP-119). Backdrop opacity can also be fixed in HA (integration 2.4.7b1) (HP-120).
- Live badges in the screensaver are on by default (HP-132).

## 2.53 (2026-12-09)

Stable release of 2.53b1–2.53b3:

- Details on small screens: light and media pages are compact too (NSPanel and similar)
  ([#39](https://github.com/chochb/HA-Panel/issues/39)).
- Bubble Card: `large-2-rows` lays out sub-buttons in columns of two ([#43](https://github.com/chochb/HA-Panel/issues/43)).
- Lock details: "Done" after opening the door stays visible.
- Thermostat: temperature correction for the sensor (with integration 2.4.6,
  [HA-Panel-Integration#34](https://github.com/chochb/HA-Panel-Integration/issues/34)).
- New native card: **TrashCard** (`custom:trash-card`).
- Wall Display X1 and other Android 7 devices: detail pages no longer close the app
  ([HA-Panel-Integration#35](https://github.com/chochb/HA-Panel-Integration/issues/35)).

## 2.53b3 (beta)

- Wall Display X1 and other Android 7 devices: opening a detail page (e.g. tapping a lock tile) no longer closes the
  app. Java time classes are now bundled for Android older than 8
  ([HA-Panel-Integration#35](https://github.com/chochb/HA-Panel-Integration/issues/35)).

## 2.53b2 (beta)

- New native card: **TrashCard** (`custom:trash-card`, idaho/hassio-trash-card) – next waste collections from one or more
  calendars, recognised by `pattern` with label, icon or picture and colour; `card_style` card, chip or icon, `layout`
  vertical/horizontal, `day_style` date or counter, `color_mode`, `event_grouping`, `next_days`, `filter_events`,
  `use_summary`, `drop_todayevents_from`, `hide_time_range` ([HA-Panel-Integration#35](https://github.com/chochb/HA-Panel-Integration/issues/35)).

## 2.53b1 (beta)

- Details on small screens (Sonoff NSPanel Pro 86, 120 in landscape): big controls (light, fan, lock, switch) shrink
  down to 120 high instead of at least 200, the media player artwork (22 % of the screen height) and spacing are
  smaller, so volume and source buttons fit ([#39](https://github.com/chochb/HA-Panel/issues/39)).
- Bubble Card `card_layout: large-2-rows`: sub-buttons stacked like Bubble Card – columns of two, 20 high, 4 apart,
  left-aligned, centered on the right; the card keeps its one-row height ([#43](https://github.com/chochb/HA-Panel/issues/43)).
- Lock details: "Done" after opening the door stays without the red fill (as in Home Assistant), so it is readable.
- Thermostat: temperature correction from the integration (2.4.6b1 or later) is applied to the measured temperature,
  for control and display ([HA-Panel-Integration#34](https://github.com/chochb/HA-Panel-Integration/issues/34)).

## 2.52 (2026-12-09)

Stable release of 2.52b1–2.52b4:

- Home Connect cards (card package **home-connect 1.1.0**): all options of home-connect-card-pack 1.9, the new coffee
  machine card, own program names, foldable details and extra rows; entities card with conditional and text rows.
- Buttons, scenes and events show their state as relative time ("Yesterday", "3 months ago") like Home Assistant
  ([#41](https://github.com/chochb/HA-Panel/issues/41)).
- Details on small screens (Sonoff NSPanel Pro 480 × 480): the sheet uses the full height and keeps the app full
  screen; cover drawing, switch, buttons and favorite positions fit without scrolling
  ([#39](https://github.com/chochb/HA-Panel/issues/39)).

## 2.52b4 (beta)

- Details dialog on small screens (NSPanel Pro 480 × 480): the sheet may use almost the full screen height (before:
  90 % of the height without the hidden navigation bar), the state header is smaller and the cover controls use
  tighter spacing and lower buttons, so drawing, switch, buttons and favorite positions fit without scrolling
  ([#39](https://github.com/chochb/HA-Panel/issues/39)).

## 2.52b3 (beta)

- Home Connect cards (card package **home-connect 1.1.0**): all options of home-connect-card-pack 1.9 are shown –
  dishwasher (AquaStop, Hygiene Plus, VarioSpeed, half load, silent, filter and care warnings), dryer, washer, oven
  (rapid preheat, Crisp, microwave power, timer, child lock, display and tone settings) and the new coffee machine card.
  `program_names` show your own program names, `default_expanded` folds the details under the tile like the original
  (tap the arrow), and `extra_status`, `extra_program` and `extra_warnings` add your own rows, shown only while their
  conditions hold. Older apps keep working with the package, without these extras.
- Entities card: conditional rows (`type: conditional`) and text rows (`type: text`) like Home Assistant.
- Card packages ([cards/README](cards/README.md)): a placeholder that stands alone in a list and holds a list inserts its
  entries; entity rows understand `state_names`; vertical stacks understand `collapse`.
- Cover details on small screens (NSPanel Pro 480 × 480): the drawing now shrinks to what is really visible, and the
  details dialog keeps the app full screen (no status/navigation bar) ([#39](https://github.com/chochb/HA-Panel/issues/39)).

## 2.52b2 (beta)

- Cover details on small screens (Sonoff NSPanel Pro 480 × 480): the cover drawing shrinks so that it, the
  position/tilt switch, the buttons and the favorite positions fit without scrolling; the button row is never wider than
  the screen ([#39](https://github.com/chochb/HA-Panel/issues/39)).

## 2.52b1 (beta)

- Buttons, scenes and events show their state like Home Assistant as relative time ("Yesterday", "3 months ago")
  instead of date and time – in tiles, entity rows, badges and picture elements. Relative times of timestamp sensors
  now also use weeks, months and years instead of only days ([#41](https://github.com/chochb/HA-Panel/issues/41)).

## 2.51 (2026-12-08)

Stable release of 2.50b1–2.51b5:

- Screensaver: **weather behind glass** (inspired by Apple Weather). Photo → weather in depth → clear glass pane →
  clock and infos. Rain in three depths with drops on the glass that slide, merge and refract the photo; snow with
  crystals melting on the glass; hail bouncing off; lightning; fogged-up glass; sun rays, lens flares and dust in the
  light; stars and shooting stars; gusts with cloud wisps for windy. The photo is tinted per weather. Android 8 devices
  use half the particles and 20 fps. "Test weather" now shows the test weather in the weather line too.
- Weather photos (repository): five unfitting photos replaced, two rain photos and one overcast photo added (CC0).
- Statistics graph and history graph: `logarithmic_scale` ([#15](https://github.com/chochb/HA-Panel/issues/15)).
- Sonoff NSPanel Pro (now supported; Gen2 relays experimental), 120: screen off by touch switches the backlight off right away (device admin
  "lock screen" right, set by integration 2.4.3 or later via adb; fallback via adb), no black picture with backlight on, waking
  shortly after works, HA Panel shows above Android's lock screen ([#15](https://github.com/chochb/HA-Panel/issues/15)).

## 2.51b5 (beta)

- Weather animation "windy" redone: gusts that swell and ease off, cloud wisps racing across the sky, dust and seeds
  in three depths with motion blur, faint haze veils; no more drawn lines and leaves.

## 2.51b4 (beta)

- Statistics graph and history graph: `logarithmic_scale` is supported (base 10, ticks per power of ten, values ≤ 0 are
  left out like in Home Assistant) (#15).

## 2.51b3 (beta)

- Weather animation: the glass also shows dust in the light when partly cloudy or windy, and weaker lens flares when
  partly cloudy.

## 2.51b2 (beta)

- Weather photos (repository, without Pixabay): removed five that did not fit (flower close-up, hailstones close-up,
  sunny beach for cloudy, snowy road for windy, colourful galaxy montage); added two rain photos and one overcast photo (CC0). Takes effect once merged into main.
- Weather animation: the night/dawn/dusk tint flickered (its strength followed the last drawn star or drop), and every
  settings update started an extra drawing loop, so frame rate and CPU load crept up over time. Drop highlights were
  drawn too faint.

## 2.51b1 (beta)

- Screensaver weather animations redone ("weather behind glass", inspired by Apple Weather): photo → weather in depth →
  clear glass pane → widgets. Rain as fine streaks in three depths with wind and rain curtains; drops on the glass that
  grow, slide down jerkily, merge and leave a trail, with real refraction of the photo. Snow in three depths with
  crystals landing on the glass and melting, frost in the corners; hail bouncing off the glass; lightning with a
  branching bolt; fogged-up glass that runnels wipe clear; sun rays, lens flares and dust in the light; twinkling stars
  only in dark parts of the photo plus shooting stars; wind gusts with leaves; drifting cloud shadows. The photo is
  tinted per weather (rain desaturated and darker). Weaker devices (Android 8) use half the particles and 20 fps.
- "Test weather" now also shows the test weather in the weather line (it showed the real weather, so the test looked broken).
- Repository photos that already show drops on glass are skipped when the animation is on.

## 2.50b3 (beta)

- NSPanel Pro 120: waking by touch or proximity shortly after turning the screen off no longer leaves a black screen
  with the backlight on (the first tap was ignored as an echo of the screen-off). HA Panel also shows above Android's
  lock screen right from the start and removes a simple lock screen (without PIN) when waking. ([#15](https://github.com/chochb/HA-Panel/issues/15))
- Emulator test setup: HwSim simulates a locked backlight (`--ez hwsim_screen true`, default for NSPanel profiles), so
  screen off/on can be tested without hardware.

## 2.50b2 (beta)

- Sonoff NSPanel Pro 120: screen off by touch is now instant – HA Panel uses Android's "lock screen" right (device
  admin, only the force-lock policy; set by integration 2.4.3b2 via adb) instead of the adb detour. Without that right
  the 2.50b1 way stays. ([#15](https://github.com/chochb/HA-Panel/issues/15))

## 2.50b1 (beta)

- Sonoff NSPanel Pro 120 and other displays without permission to sleep: turning the screen off by touch now switches
  the backlight off right away (with integration 2.4.3b1 and adb on) instead of showing a black picture with the
  backlight on for about 10 s. ([#15](https://github.com/chochb/HA-Panel/issues/15))

## 2.49 (2026-12-08)

Stable release of 2.49b1–2.49b3 (needs integration 2.4.2):

- New cards ([#15](https://github.com/chochb/HA-Panel/issues/15)): `custom:hourly-weather`, `custom:atomic-calendar-revive`,
  `custom:week-planner-card`, `custom:advanced-camera-card` / `custom:frigate-card` (live view).
- M3 Cards 2.16.0 ([#36](https://github.com/chochb/HA-Panel/issues/36)): new aquarium layout, media cassette style and output
  speakers, calendar filter and add event, battery charging, vacuum layouts and more (details below).
- picture-elements `state-label` and timestamp sensors are formatted like Home Assistant; history-graph timelines show
  the state name inside the bars.
- Quieter findings: `masonry` not reported on narrow displays, `resources` accepted.
- Wiki: [Supported cards](https://github.com/chochb/HA-Panel-Integration/wiki/Cards), generated from the app.

## 2.49b3 (beta)

Fixes from [#15](https://github.com/chochb/HA-Panel/issues/15), on top of 2.49b2:

- picture-elements `state-label`: timestamp sensors show a relative time (or `format`: date, time, datetime) like Home Assistant instead of the raw ISO text.
- Timestamp sensors show date and time everywhere the plain state is shown, instead of the raw ISO text.
- history-graph: timelines (person, device tracker, switches …) show the state name inside each bar when it fits, like Home Assistant.
- Wiki: new page [Supported cards](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Cards.md), generated from the app by `tools/cards_wiki.py`.

## 2.49b2 (beta)

M3 Cards 2.16.0 ([#36](https://github.com/chochb/HA-Panel/issues/36)), on top of 2.49b1:

- Aquarium: new layout (water against target band, lighting day, equipment as button group with confirm/read-only,
  care list with “Fed” button and undo), `variant: compact`, `collapsible`; the old layout stays as `variant: classic`.
- Media: `style: cassette` (animated tape with aging label), output speakers (`output_players`, `output_mode`,
  `artwork_action: output`), `volume_only_title`, `icon_toggle`, compact `show_device_chip`/`show_volume`.
- Calendar: calendar filter chips, add event (`show_add_event`), per-calendar label, include/exclude, `all_day_until`.
- Battery: charging state (`show_charging`, `charging_entity`, `charging_color`).
- Vacuum: `layout` row/tile/compact/medium, `show_battery`.
- Top consumers / tariff: `collection_key` follows the energy date picker or an M3 energy usage card.
- Heading `style: card` + `subtitle`, heating `off_style`, multi-graph `show_chip_values`/`show_subtitle`/`summary: focus`,
  power list `show_idle`/`source: energy`, room `icon_tap_action` + nested card visibility, camera `show_header`/
  `live_button_color`/`show_still_time`, network router `latency`.

## 2.49b1 (beta)

New cards and quieter findings ([#15](https://github.com/chochb/HA-Panel/issues/15)):

- `custom:hourly-weather`: colour band of the hourly forecast (same conditions merged, label or icon), hours,
  temperatures and optional wind/precipitation below; `colors`, `num_segments`, `offset`, `label_spacing` and the
  hide/show options.
- `custom:atomic-calendar-revive`: event list per day (date, calendar colour bar, title, time, location, optional
  description); allow/block lists, `maxDaysToShow`, `maxEventCount`, `startDaysAhead`, hide/dim finished events.
  Calendar mode is shown as the list.
- `custom:week-planner-card`: days as tiles (columns by width, `columns`), today/tomorrow named, events with colour
  border, time, title and location, optional daily weather; `startingDay`, `days` (also `month`), `hideWeekend`,
  `hidePastEvents`, `hideDaysWithoutEvents`, `maxEvents`, `compact`, `texts`.
- `custom:advanced-camera-card` / `custom:frigate-card`: live view of the first camera (tap: next camera, or open it
  large). No clips, snapshots, timeline or menu.
- Findings: `masonry` views are no longer reported on displays narrower than 600 dp (Home Assistant shows one
  column there too); `resources` on a YAML dashboard is accepted.

## 2.48 (2026-12-08)

Stable release of 2.48b1–2.48b5 (needs integration 2.4.1):

- Screensaver: no more black screen without a photo after the saver was closed and reopened quickly (e.g. by
  proximity).
- Settings page: “Dynamic badges” is now called “Live badges”, as in the Home Assistant sidebar (7 languages); new
  help dialogs and setup instructions per device type come with the integration.
- Original interface (eWeLink, tablet launcher): HA Panel no longer takes the screen back when Android starts it as
  home screen; it hands over to the stored original home instead. ([#15](https://github.com/chochb/HA-Panel/issues/15))
- Sonoff NSPanel Pro 86 Gen2 (**experimental**, not yet confirmed on real hardware): both relays as switches in
  Home Assistant; they can be turned off per display under *Features*. ([#15](https://github.com/chochb/HA-Panel/issues/15))
- Includes the 2.47.1 fix (Diagnostics › *Findings* available again).

## 2.47.1 (2026-12-07)

- Fix: Diagnostics › *Findings* was "not available" on every display since 2.47. Three M3 card specs (appliance,
  button, camera) were broken JSON, so the app could not report its capabilities and the integration stopped checking
  dashboards. Specs repaired; a broken spec now only affects its own card, and a unit test checks all specs.
  ([#15](https://github.com/chochb/HA-Panel/issues/15))

## 2.48b5 (beta)

- Sonoff NSPanel Pro 86 Gen2: the relay switches appear again after a reboot. The integration (2.4.1b3) switches the
  relays as root; the app now reports readable relay nodes instead of requiring writable ones.
  ([#15](https://github.com/chochb/HA-Panel/issues/15))

## 2.48b4 (beta)

- Fix: Diagnostics › *Findings* was "not available" on every display since 2.47. Three M3 card specs (appliance,
  button, camera) were broken JSON, so the app could not report its capabilities and the integration stopped checking
  dashboards. Specs repaired; a broken spec now only affects its own card, and a unit test checks all specs.
  ([#15](https://github.com/chochb/HA-Panel/issues/15))

## 2.48b3 (beta)

- Settings page: “Dynamic badges” is now called “Live badges”, as in the Home Assistant sidebar (7 languages).
- Goes with integration 2.4.1b2 (new help dialogs and setup instructions per device type).

## 2.48b2 (beta)

- Sonoff NSPanel Pro 86 Gen2: both relays as switches in Home Assistant (driver nodes `/sys/class/st_relay/relay1|2`;
  needs integration 2.4.1b1, which makes them writable after every boot). eWeLink doesn't see changes made by HA Panel.
  ([#15](https://github.com/chochb/HA-Panel/issues/15))
- Original interface (eWeLink, tablet launcher): HA Panel no longer takes the screen back when Android starts it as
  home screen (e.g. while the eWeLink launcher restarts); it hands over to the stored original home instead (with
  integration 2.4.1b1, switch once more after updating). ([#15](https://github.com/chochb/HA-Panel/issues/15))

## 2.48b1 (beta)

- Screensaver: no more black screen without a photo after the saver was closed and reopened quickly (e.g. by
  proximity). A late image load from the previous saver session blocked the next photo for up to 15 minutes.

## 2.47 (2026-12-07)

Stable release of 2.47b1–2.47b3 plus the card style (needs integration 2.4.0):

- Card style per display (Display › Dashboard › Card style, only when M3 Cards are installed as a dashboard
  resource): *Standard* as in Home Assistant, or *M3*: entity badges of the views look like `m3-badge` and more-info
  opens as the M3 detail sheet for every card. A card's own `detail_mode` still applies; entities the sheet cannot
  show open more-info as before. Bubble pop-ups are unchanged. `m3-badge` understands `double_tap_action`.
- HA frontend 2026.12 (#31): new cards `timer-list`, `gas-sankey` and `gas-flow-sankey`; `combine_sources` on the
  energy cards and "Combine sources" in the date selection; gauge `color`, bar-gauge `segments`/`severity`,
  fan-speed buttons and `style`, distribution `expand_legend`.
- clock-weather-card 3.2.0 (#32): `weather_animation`, new thunderstorm and raindrop icons, list labels today with
  its weekday.
- Live badges (HP-116): live activities as badges right away (per display or per notification with `badge`), and
  as badges in the screensaver.
- Battery automation (HP-117): the display can stop and start Android's own charging itself where a kernel charging
  switch is writable (usually root); below 10 % it always charges. The plug stays optional.
- Presence (HP-118): live activities and badges only while someone is there; optional screen actions on absence
  and return. While someone is there the screen stays at least at the chosen level (screensaver: not off;
  dashboard: no saver/off) and wakes on every presence report.
- M3 Cards checks: `card_version` and `detail_mode` known on every card.

## 2.47b3 (beta)

Needs integration 2.4.0b3 (2.4.0b4 recommended).

- HA frontend 2026.12 (#31): new cards `timer-list` (timers of a timer_list entity: add, +1:00, pause/resume,
  cancel/remove), `gas-sankey` and `gas-flow-sankey`. Energy cards understand `combine_sources` (solar, gas and water
  graphs as one series, sources table one row per type, water/gas Sankey one source node); the date selection offers
  "Combine sources" with `show_combine_sources`. Gauge `color`, bar-gauge feature `segments`/`severity`, fan-speed
  feature with speed buttons and `style`, distribution `expand_legend` accepted.
- clock-weather-card 3.2.0 (#32): `weather_animation` (rain, snow, hail, clouds, fog, stars, sun and lightning behind
  the card, wind from the weather entity; off when Android animations are off), thunderstorm icons without sun or
  moon, raindrops in strip and list, the list labels today with its weekday.
- M3 Cards checks: `card_version` and `detail_mode` known on every card.

## 2.47b2 (beta)

Needs integration 2.4.0b3.

- Battery automation (HP-117): the display can stop and start Android's own charging itself (no plug needed). Android
  has no public API for this, so it only works where a kernel charging switch exists and the app may write it (usually
  root). Safety: below 10 % the app always charges again. Otherwise the optional plug stays available.
- Live badges (HP-116): per notification `data: badge: true` shows a live activity right away as a badge,
  `badge: false` always as a bar, regardless of the display setting.
- Presence (HP-118): mainly decides whether live activities and badges are shown; screen actions are now off by default.

## 2.47b1 (beta)

Needs integration 2.4.0b2 for the new settings.

- Live badges (HP-116): option "show live activity as badge" – a new live activity appears right away as a badge
  in the badge row and disappears when it ends (no bar to swipe away); tapping the badge opens it large. Option
  "in the screensaver": running live activities as badges at the top of the screensaver; tapping one keeps the
  screensaver (details over it) or ends it, as set.
- Presence (HP-118): the integration reports whether someone is there; the display shows the screensaver or turns the
  screen off when nobody is there, wakes when someone returns, and can hide live activities while nobody is there
  (they keep running and appear on return).

## 2.46 (2026-12-07)

Stable release of 2.46b1–2.46b3: every view of the M3 Cards in M3 style, plus the new departures card.

- `detail_mode: sheet`: more-info opens the M3 detail view as a sheet (bottom sheet on phones, centred on large
  displays, frosted like the card). Without `detail_mode` nothing changes.
- Card popups (`m3-popup-card`, appliance/vacuum `popup`, presence `person_popups`, hold popup of the lights and
  climate overviews), media library with queue, network device sheet and all confirmations/selections open as
  M3 sheets instead of standard dialogs.
- New `custom:m3-departures-card` (public transport, proposed upstream in j0sp0r/m3-cards#106) with presets for
  Berlin Transport, DB Infoscreen, HAFAS, Wiener Linien, HVV, RMV and a generic `fields` mapping.

## 2.46b3 (beta)

Contains 2.46b2 (departures card). M3 Cards: every view of the cards now opens in the M3 style instead of standard
dialogs:

- Confirmations (camera, counter calibration, printer, vacuum maintenance), calendar event, room categories,
  vacuum cleaning mode, appliance selections and the navbar menu open as M3 sheets.
- Card popups: `popup` of the appliance and vacuum cards (`title`, `size` normal / wide / fullscreen, `content`),
  `person_popups` of the presence card, and the hold popup of the lights and climate overviews (`popup.mode`
  `default-grid` = the same card for that room, `default-detail`, `custom` with `[[entity_id]]`, `[[name]]` …).
- Media card: the sheet has tabs *Queue* and *Library* when the player offers a queue.

## 2.46b2 (beta)

New native M3 card `custom:m3-departures-card` (public transport departures, proposed upstream in
j0sp0r/m3-cards#106). Works with any departures integration: presets for Berlin Transport, DB Infoscreen, HAFAS,
Wiener Linien, HVV and RMV, one-entity-per-departure sensors (Entur, GTFS, NS …) and a `fields` mapping for
everything else. Hero with the next reachable departure and walking time ("leave in 3 min"), layouts `list`,
`grouped` and `row`, delays, platform changes, cancellations, filters for lines, types and destinations.

## 2.46b1 (beta)

M3 Cards: their own sheets instead of standard dialogs (not yet in a stable release).

- `detail_mode: sheet`: a tap that would open more-info opens the M3 detail view as a sheet (bottom sheet with
  grip on phones, centred on large displays; frosted like the card, solid with `glass_background: false`). Drag
  down, Back or a tap outside closes it. The device's other entities step the view; anything it cannot show
  (update, button, script, scene) closes the sheet and opens more-info. Without `detail_mode` nothing changes.
- `m3-popup-card` opens in the M3 sheet (icon, title, close button, cards on 12 columns) instead of a Bubble pop-up.
- Media card: the library opens in an M3 sheet (back arrow per level, play button, source logos).
- Network card: the device sheet (details, rename, known/ignore) is an M3 sheet.

## 2.45 (2026-12-07)

Stable release of 2.44b1 (with integration 2.3.0): Grafit only. The M3 detail sheet of 2.44 (2.44b2) is taken
out again until it is complete; it returns in a later beta.

- Grafit (automatic dashboard) looks like in the browser: no more "cannot display" findings, rooms in the same
  columns, glance lists in columns from 600 dp (energy sources beside consumers), type size by card width, media
  card with cover art and every player. Agenda, to-dos and forecast need integration 2.3.0.

## 2.44 (2026-12-07)

Stable release of 2.44b1–2.44b2 (with integration 2.3.0):

- Grafit (automatic dashboard) looks like in the browser: no more "cannot display" findings, rooms in the same
  columns, glance lists in columns from 600 dp (energy sources beside consumers), type size by card width, media
  card with cover art and every player. Agenda, to-dos and forecast need integration 2.3.0.
- M3 Cards: `detail_mode: sheet` opens the M3 detail view as a sheet instead of more-info.

## 2.44b2 (beta)

Contains 2.44b1, plus:

- M3 Cards: `detail_mode: sheet` now works on the display. A tap that would open more-info opens the M3 detail
  view as a sheet instead (bottom sheet with grip on phones, centred on large displays; frosted like the card,
  solid with `glass_background: false`). Drag down, Back or a tap outside closes it. Taps inside stay in the
  sheet: the device's other entities step the view, anything it cannot show (update, button, script, scene)
  closes the sheet and opens more-info. Without `detail_mode` nothing changes.

## 2.44b1 (beta)

- Grafit (automatic dashboard): no more "cannot display" findings for grafit-room/-card/-glance/-media/-columns.
- Grafit columns are assigned like the card does (best balance of the column ends), so rooms sit in the same
  columns as in the browser.
- Grafit glance from 600 dp: lists in columns, sources beside consumers (energy), the dot before the value; type
  size follows the card width like Grafit's size classes; bold titles.
- Grafit media: cover art, player list with the card's LEDs.
- Needs integration 2.3.0b1 for agenda, to-dos and forecast in Grafit.

## 2.43 (2026-12-07)

Stable release of 2.43b1:

- Settings › Advanced › **Android settings** opens the standard Android settings (Wi-Fi, sound, date …); Back
  returns to HA Panel. Also in the HA Panel sidebar (*Now*, optionally as a button entity; integration 2.2.3).
  ([#28](https://github.com/chochb/HA-Panel/issues/28))
- Camera motion (tablets): switching a light on or off no longer triggers *Motion*. ([#21](https://github.com/chochb/HA-Panel/issues/21))
- Sonoff NSPanel Pro 86 Gen2: own device profile (name and manufacturer in Home Assistant, touch wake); relays
  follow. ([#15](https://github.com/chochb/HA-Panel/issues/15))
- Release notes for app updates in Home Assistant come from this CHANGELOG.

## 2.43b1 (beta)

- Settings › Advanced › **Android settings** opens the standard Android settings (Wi-Fi, sound, date …); Back
  returns to HA Panel. Also in the HA Panel sidebar (*Now*, optionally as a button entity; integration
  2.2.3b1). ([#28](https://github.com/chochb/HA-Panel/issues/28))
- Camera motion (tablets): switching a light on or off no longer triggers *Motion*. Whole-frame brightness jumps
  start a 2 s quiet time and cells are compared brightness-normalised. ([#21](https://github.com/chochb/HA-Panel/issues/21))
- Sonoff NSPanel Pro 86 Gen2: own device profile (name and manufacturer in Home Assistant, touch wake). Relays
  follow once a hardware report shows their nodes. ([#15](https://github.com/chochb/HA-Panel/issues/15))

- Release tooling: the app update in Home Assistant now shows the CHANGELOG section of its version as release notes
  (stable versions had none, because only their betas had entries in changes.json).

## 2.42 (2026-12-07)

Stable release of 2.42b1–2.42b5:

- M3 navigation bar docks like the original: footer, floating and sheet bars at the bottom edge over the page, header
  bars at the top; the page keeps room so the last card is not hidden (`inline: true` or a view footer keeps it in
  the flow). A docked floating bar fits its entries.
- M3 detail card: timestamps in the same-device list read as date and time; `m3-badge` counts as supported in the
  dashboard check.
- Fix (XL): restart loop when a page with a docked M3 navigation bar was rebuilt.
- Fix: the view footer no longer covers the last card when scrolled to the end.
- Fix: weather more-info forecast columns take the width of their widest entry (no more "…", half icons or cut
  low temperatures).
- Mushroom 5.4: `icon_color` on fan, cover, media player, humidifier and vacuum cards; on the cover card it also
  colours the position and tilt slider while open.

## 2.42b5 (beta)

- Fix: weather more-info forecast columns were too narrow – weekdays showed as "…", icons were cut in half and
  low temperatures were shortened ("-0,…"). Every column now takes the width of its widest entry, as in HA.

## 2.42b4 (beta)

- Fix: the app restarted in a loop (XL) when a page with a docked M3 nav bar was rebuilt – the bar left its dock
  while Android was still detaching the page. It now undocks right after that.

## 2.42b2 (beta)

- M3 nav card docks like the original: footer, floating and sheet bars sit at the bottom edge over the page,
  header bars at the top; the page keeps room for the bar so the last card is not hidden. In a view footer, or with
  `inline: true`, the bar stays in the flow.
- View footer: the end of the page leaves room for the footer plus its bottom gap, so the footer no longer covers the
  last card when scrolled to the end.
- M3 detail card: timestamps in the same-device list read as date and time.

## 2.41 (2026-12-07)

Stable release of 2.41b1–2.41b7: all 65 M3 Cards (and the M3 badge) drawn natively, in six waves – basics, clock
and weather, room and media, status and helpers, energy, security and climate, and the rest (updates, calendar,
camera, NAS, router, vacuum, remote, printer, vehicle, aquarium, detail view, navigation bar). The navigation bar
stays in the card flow instead of docking to the screen edge.

## 2.41b7 (beta)

- M3 Cards wave 6 (everything else), drawn natively: updates, to-do, calendar, waste collection, camera and
  doorbell, NAS and system monitor, router, router diagnostics, network devices, vacuum and vacuum maintenance,
  appliance, remote (D-pad, rockers, number pad, app shortcuts per TV platform), 3D printer (camera, AMS,
  temperatures, speed), vehicle (charging, range, lock, climate), aquarium (day plan, devices, feeding), detail
  view (value, trend, range switch, chart with min/max, statistics, state timeline, same-device list) and
  navigation bar (footer, floating with action button, segmented, sheet, badges, submenus). The navigation bar
  stays in the card flow instead of docking to the screen edge.
- All 65 M3 cards and the badge are now native.

## 2.41b6 (beta)

- M3 Cards wave 5 (security, presence, climate), drawn natively: multi graph (smooth curves per room, scrubbing,
  ranges up to a week from long-term statistics), alarm (connected mode buttons, keypad, countdown, open sensors),
  lock (single and several locks, confirm before opening, code entry), openings (open doors and windows with real
  duration and outdoor temperature), leak (all dry banner, shut-off valve, battery), occupancy (rooms with 3 hour
  timeline), presence (avatars with zone and distance), heating (tiles per room, hold and drag to set, arrows),
  humidifier (wave slider, modes, fan steps, tank), climate overview (rooms by area, comparison scale, outlier
  chip, trends), lights overview (rooms or single lights, toggle per room, brightness tiles) and check-in
  (segmented, status and swipe style, confirmation, people on one card).
- Cards that discover their entities themselves now also find entities the dashboard does not subscribe to.

## 2.41b5 (beta)

- M3 Cards wave 4 (energy), drawn natively: power list, top consumers, power summary (grid balance, self
  sufficiency, metric tiles), tariff (active tariff, split and daily history), cost (day/month/year with projection
  and budget), energy (day/hour/month bars, solar mode), energy flow (animated flow diagram, consumers), energy usage
  (stacked periods, shared period between cards, devices), solar battery (state of charge, reserve and charge limit,
  MPPT inputs) and supply (refill counter with steppers and consumption rate).
- Energy values use the same daily statistics as the Home Assistant energy dashboard.

## 2.41b4 (beta)

- M3 Cards wave 3, drawn natively: gauge card (split semicircle for grid import/export or two entities, needle dial
  with segments), group card (one shared frame, nested M3 cards lose their own), progress card (appliance states,
  wavy bar, indeterminate segment, countdown from a timestamp), battery card (auto discovery, stages, expandable
  healthy list), counter card (rolling digit cells, power chip, daily ticker, correction incl. utility_meter
  calibrate), status card (hero, badge, grid and row layouts, rule list and presets, 24 h trend), timer card
  (timer_list from HA 2026.12 with pause, +1 min, cancel), availability card (offline devices grouped by outage age,
  outage start from history, integration filter chips, mute with durations), popup card (opens on its hash like a
  Bubble pop-up) and search card (opens the entity search).
- M3 cards that discover entities (battery, availability) now ask Home Assistant directly instead of relying on
  the entities the dashboard already uses.

## 2.41b3 (beta)

- M3 Cards wave 2, drawn natively: clock card (tiles, shapes, lockscreen, scallop, ring; date, alarm/sun chips, day
  progress, extra zones), time card (stepper, wheel, compact; presets, apply/revert), weather card (clock, header with
  chips, hourly curve with rain bars and sun markers, daily rows coloured by temperature, collapsible), room card (area
  discovery like HA, sensor chips, category tiles with per-device list, nested cards, fold pill, presence tint) and
  media card (full, compact and mini playing layouts, wavy progress and volume, artwork colour, sources, library).
- 12/24-hour display of M3 cards follows the Home Assistant profile; entities referenced by `*_entity` keys are
  subscribed automatically.

## 2.41b2 (beta)

- M3 Cards fine-tuning after a side-by-side check against Home Assistant: tints and ink on light themes now keep the
  accent's hue like the original (light card wells, chips, cover position chip), a chip without an entity stays
  inactive, cover preview frame/stacked buttons/group rows match, climate mini switches to its one-row header on short
  cards and keeps the stepper at the bottom, and the target temperature shrinks to fit instead of being cut off.

## 2.41b1 (beta)

- M3 Cards (j0sp0r/m3-cards) drawn natively, wave 1: `m3-light-card`, `m3-button-card`, `m3-chip-buttons-card`,
  `m3-heading-card`, `m3-badge`, `m3-cover-card` (+ mini, group mode, switch pairs), `m3-climate-card` (tiles style;
  expressive is shown as tiles for now) and `m3-climate-card-mini`. Texts in the card's own translations. The other
  M3 cards follow in later betas and are still shown via the web fallback until then.

## 2.40 (2026-12-06)

Stable release of 2.40b1 (integration 2.2.0 recommended): Sonoff NSPanel Pro 86/120 Gen1 profiles without relays.

## 2.40b1 (beta)

- Sonoff NSPanel Pro device profiles (tester report #15): the NSPanel Pro 86 Gen1 has no relays – the relay switches
  are gone and no GPIO is written any more. New profile NSPanel Pro 120 (Gen1, told apart from the 86 by its screen
  size, no relays). The NSPanel Pro 86 Gen2 (two relays) still runs as a generic display until a hardware report
  shows its board name and relay nodes. Device names in HA: „Sonoff NSPanel Pro 86“ / „Sonoff NSPanel Pro 120“
  (integration 2.2.0b1).

## 2.39 (2026-12-06)

Stable release of 2.39b1: cover details with the drawn cover from HA 2026.12 and the HA 2026.12 camera player controls
in the camera full screen.

## 2.39b1 (beta)

- Covers: new details view as in HA 2026.12. The cover is drawn by its device class (roller shade, shutter, venetian
  blind, curtain, awning, garage door, gate; doors, windows, dampers and covers without a class get a plain panel) in
  front of a sky, and the drawing is the control: tap to send the cover there, drag to move it from its position,
  open/close-only covers react to a swipe past halfway. While moving, the requested position shows separately until the
  cover arrives. Labeled Open/Stop/Close buttons, a position/tilt switch for covers with slats, favorite positions
  (default 0/25/75/100). Cover icons per device class and state as in HA 2026.12 (awning, gate arrows, window).
- Camera full screen: the HA 2026.12 camera player controls – pinch or double tap to zoom (up to 5×), drag to pan,
  minimap and reset button while zoomed; a stream badge (Live/Connecting/Disconnected) that shows the connection
  details; sound button bottom left only when the stream has audio; controls hide after 3 s, a tap toggles them.

## 2.38 (2026-12-06)

Stable release of 2.38b1–2.38b2 (integration 2.1.2 recommended): repairs and updates popups in the Overview, dashboard
check without false findings for the Overview, Gradle cache and retry in CI.

## 2.38b2 (beta)

- Dashboard check: the Overview's sidebar (`sidebar` in the view) and the visibility condition `view_columns` are
  reported as supported – the app has handled both since 2.35; the check flagged them as errors.

## 2.38b1 (beta)

- Overview: the repairs and updates cards open a popup instead of the HA settings pages (which don't exist on the
  display). Repairs lists the open issues with the integration's own title and severity; updates lists the available
  updates with installed → latest version, an install button and live progress; tapping an update opens its details.
- Release/CI: Gradle cache and one retry when Maven Central answers 429.

## 2.37 (2026-12-06)

Stable release of 2.37b1 (needs integration 2.1.0). Camera motion is **experimental**: not yet tested on a tablet with a
camera, reports welcome.

## 2.37b1 (beta)

Needs integration 2.1.0b1.
- **Camera as motion sensor** (tablets with a camera, replaces Fully Kiosk motion detection): opt-in per display
  (switch „Camera motion“, off by default), sensitivity 1–100. Runs only while HA Panel is in front, purely on the
  device: small grey frames are compared, no image leaves the tablet. Motion wakes the screen like proximity (same
  target). A green dot top right shows while the camera runs.
- Brightness estimate from the camera's exposure (sensor „Illuminance (camera)“); on devices without a light sensor it
  drives automatic brightness.
- Shelly displays have no camera: nothing changes there.

## 2.36 (2026-12-06)

Stable release of 2.36b1 (needs integration 2.0.0, 2.0.1 recommended for X1/X1i).

## 2.36b1 (beta)

- Shelly Wall Display X1i: hardware profile without buttons and power button (touch only, #16, thanks @deichy). HA no
  longer shows buttons 1–4 and a power button event that don't exist. Relay 2 stays (optional 2-output power base);
  with the standard base it can be switched off in HA.

## 2.35 (2026-12-06)

Stable release of 2.35b1–2.35b10 (needs integration 2.0.0):
- **Automatic dashboards** (HA Overview, Areas, Map, simon42, Grafit, automatic sections): views computed by the
  integration; simon42 summary/lights/covers cards and Grafit room, glance, columns, media and key cards drawn natively
  with live values; new cards `empty-state` and the Overview's home summary links.
- Overview links: area pages, and the HA pages Lights, Climate, Security, Maintenance and Energy shown temporarily;
  back arrow (also as a round button without title bar) and swipe right to go back in every sub page.
- Faster sub pages: press feedback before opening, the last 3 sub pages stay built, linked sub pages are pre-built
  while idle (number per display, automatic or 0–16, with a memory guard), the own dashboard stays built while another
  page is shown.
- Release build instead of debug build: noticeably smoother on the X2 / X2i class; cheaper card shadows.
- Security: the HA token is only sent with image requests to the same scheme, host and port as HA (#18, thanks
  @jf2020).

## 2.35b10 (beta)

- Releases are now built as release builds (not debuggable). Android then compiles the app fully; scrolling and
  page building are noticeably faster on the X2 / X2i class (energy page on the X2i: 36 → 21 ms per frame).
- Smoother scrolling on long pages (e.g. the Overview): card shadows are only drawn for cards in view.
- New card: `empty-state` (Overview, empty areas): icon, title and text; its buttons open HA settings dialogs and are
  left out.

## 2.35b9 (beta)

- Going back from another dashboard or HA page (e.g. Overview › Lights) is instant: the own dashboard's pages,
  including pre-built sub pages, stay built meanwhile. Before, the Overview was rebuilt on every return.
- Sub pages are pre-built after 10 s without touch (was 5 s), since building one blocks touches for 1–3 s on small
  displays.

## 2.35b8 (beta)

- Preloaded pages: up to 16, and a changed value takes effect at once (before, only after the next page change).
  A page costs about 10 MB of app memory; pre-building stops when the app memory is 60 % full, so a high value
  cannot make small displays run out of memory.

## 2.35b7 (beta)

- The number of pre-built sub pages can be set per display in the HA Panel sidebar (Dashboard › Advanced ›
  Preloaded pages, 0–8). Automatic keeps the device-based default (2, 4 or 6). Needs integration 1.4.0b8.

## 2.35b6 (beta)

- Sub pages the current view links to (e.g. the area pages of the Overview) are built ahead while the display is
  quiet (5 s without touch, one at a time; 2 to 6 depending on the device memory). Opening them takes well under a
  second instead of 2 to 4 seconds.

## 2.35b5 (beta)

- Area and summary cards show the pressed state before the next page opens (it stays while the page builds).
- The last three opened sub pages stay built: opening them again is instant.

## 2.35b4 (beta)

Needs integration 1.4.0b7:
- Overview: area tiles open their pages (relative view paths), summary tiles open the HA pages Lights, Climate,
  Security, Maintenance and Energy for the moment.
- Sub pages: swipe right goes back; without the header bar a round back key shows top left.
- Links to other dashboards open them for the moment (back arrow returns).

## 2.35b3 (beta)

Needs integration 1.4.0b4:
- Grafit (`custom:grafit`) drawn natively: room, glance, home, key and media cards with the Grafit look (keys with
  LED, signal border, offline dashed, "+N more"), live clock, transport, player list and volume slider. Taps run the
  same actions as in the browser (confirm twice for locks and alarms).
- Live updates: Grafit cards refresh from the integration as soon as a watched entity changes.
- Automatic sections: view and section strategies (common controls, device, entities) in normal dashboards.
- Tile features inline width, narrow media playback, logbook names and lock commands as in HA 2026.12.
- Icons by value range (`getIconFromRange`); SVG glyphs use the root attributes (stroke, fill).

## 2.35b1 (beta)

Needs integration 1.4.0b1:
- Automatic dashboards: the Overview (`home`) and strategy dashboards (Areas, Map, original states, custom strategies
  such as simon42) now work. The integration runs the strategy and sends ready views; the panel reloads only when
  something really changed.
- simon42 cards drawn natively: summary, lights group, covers group.
- Fix: the default dashboard is requested correctly (`url_path` null instead of "lovelace").

## 2.33 (2026-12-05)

Stable release of 2.33b1–2.33b3 (needs integration 1.2.0):
- Fix: the screensaver now subscribes to `sun.sun` itself – before, the time of day only worked when the dashboard
  used it, so night showed day photos.
- Night photos slightly darkened even when they match the night; clouds, haze and fog dark at night.
- Screensaver clock like the clock card: date inside the clock, all dial styles; analog *Background* is a round disc
  only.
- Forecast photo only with the new switch *Forecast image*.

## 2.33b3 (beta)

- Screensaver clock (needs integration 1.2.0b2): date inside the clock like the clock card (analog in the dial, digital
  below the time), all dial styles of the clock card; *Background* on an analog clock is a round disc only, no tile.
- Weather photos: the forecast photo only rotates in with the new switch *Forecast image*.

## 2.33b2 (beta)

- Fix: screensaver photos followed the time of day only when the dashboard itself used `sun.sun`; otherwise the
  screensaver always assumed day (day photos at night, no night tint). The screensaver now subscribes to `sun.sun`.

## 2.33b1 (beta)

- Screensaver at night: photos are always darkened a little, also Pixabay photos that already match the night (many
  are bright long exposures); lighter at dawn and dusk. Clouds, haze and fog of the moving weather are dark at night
  instead of light grey, so they no longer brighten the photo.

## 2.32 (2026-12-05)

Stable release of 2.32b1–2.32b4 (needs integration 1.1.0):
- Screensaver time of day in 6 steps by sun elevation (dawn twilight, sunrise, day, sunset, dusk twilight, night) for
  weather, Theme and own photos. Own photos follow subfolder or file names (e.g. `Sunrise`, `Night`, `lake_evening.jpg`).
- *Test time of day* in the sidebar, like *Test weather*.
- Experimental Sonoff NSPanel Pro 86 (Gen1) profile and a hardware report for adding new displays.

## 2.32b4 (beta)

- Screensaver time of day in 6 steps by sun elevation (needs integration 1.1.0b4): dawn twilight, sunrise, day,
  sunset, dusk twilight, night. Own photos use folder/file names per step (fallback to the neighbouring step, then
  photos without a time-of-day word); Theme and Pixabay weather photos are searched per step; HA-Panel weather photos
  and moving weather keep morning/day/evening/night.

## 2.32b3 (beta)

- Screensaver: *Test time of day* from the sidebar (needs integration 1.1.0b3) – weather, theme and own photos as at
  morning, day, evening or night for 2 minutes.

## 2.32b2 (beta)

- Screensaver › Own photos by time of day (needs integration 1.1.0b2): with the trigger *On time-of-day change*, only
  photos whose subfolder or file name says morning, day, evening or night (also sunrise/sunset, in the panel
  languages) are shown for the current sun position; photos without such a word are the fallback.

## 2.32b1 (beta)

- Experimental support for the Sonoff NSPanel Pro 86 (Gen1, needs integration 1.1.0b1). Device profile from public
  reports, not yet tested on a real unit: two relays, light sensor, proximity as reflectance with a learned resting
  level and adjustable threshold, brightness via system settings, display off via timeout and wake on touch.
- Device profiles carry vendor and name, so HA shows "Sonoff NSPanel Pro" instead of the board name.
- New hardware report (diagnostics download in HA): sensors, backlight/LED/GPIO/input nodes and home apps, without
  network addresses or serial numbers. Helps to add new displays without having one.

## 2.31 (2026-12-05)

Stable release of 2.31b1–2.31b2:
- View and card themes also apply to content that loads later (Graphite light: forecast highs no longer white on
  white).
- Screensaver: fog drawn as soft, drifting veils; weather photo caption only without the screensaver's own weather
  display.

## 2.31b2 (beta)

- Screensaver weather photos: the caption ("Today · Cloudy") is only shown when the screensaver has no weather
  display of its own; before it appeared twice for the forecast photo.

## 2.31b1 (beta)

- Card themes (view or card `theme`, card-mod) now also apply to content that loads later, e.g. the forecast of the
  weather forecast card: with Graphite light the high temperatures were white on white.
- Screensaver "Moving weather": fog is now made of soft, slowly drifting veils instead of coarse ellipses.

## 2.30 (2026-12-05)

Stable release of 2.30b1–2.30b7:
- Screensaver photos restructured (needs integration 0.64.0): one source (Weather, Theme, Own, Image entities),
  Pixabay themes, image entities rotating or as a grid, combinable image-change triggers, "Test weather"; the drawn
  "Animated" weather style, random picsum photos and the Openverse fallback were removed.
- Photos shown upright according to EXIF orientation (#9); media covers via `entity_picture_local` (Integration #11);
  battery level and charging state on tablets with a battery (#8).
- Fixes: screensaver photos no longer go black after about 30 minutes (fresh access token per image); "Home page on
  wake" also works with the screensaver. Details in the beta entries below.

## 2.30b7 (beta)

- Photos are shown upright according to their EXIF orientation (portrait phone photos no longer lie sideways),
  in the screensaver and in cards ([#9](https://github.com/chochb/HA-Panel/issues/9)).
- Screensaver media cover uses `entity_picture_local` (Home Assistant proxy) like the HA frontend, so covers from
  players with self-signed certificates (e.g. WiiM) appear
  ([Integration #11](https://github.com/chochb/HA-Panel-Integration/issues/11)).
- Tablets with a battery report battery level and charging state; the integration creates a battery sensor and a
  charging binary sensor (needs integration 0.63.0b8). Shelly Wall Displays get no battery entities
  ([#8](https://github.com/chochb/HA-Panel/issues/8)).

## 2.30b6 (beta)

- Screensaver: "Test weather" in the sidebar shows photo and weather animation for a chosen condition for two
  minutes (needs integration 0.63.0b7).

## 2.30b5 (beta)

- Fix: "Home page on wake" did nothing when the screen went to the screensaver instead of turning off (e.g. with
  "Turn off automatically" off). The home page is now also set after 10 s of screensaver; with the content
  "Dashboard page" the screensaver returns to the home page instead of the previous page.
- Screensaver on photos: the clock has no background tile or disc by default (text shadow only); "Background" in the
  clock editor turns it on (integration 0.63.0b5).

## 2.30b4 (beta)

- Screensaver weather photos from Pixabay: several motifs at once (needs integration 0.63.0b3).

## 2.30b3 (beta)

Needs integration 0.63.0b2.
- Screensaver photo change triggers combine: after a time, on a time-of-day change, on a weather change. Without a
  due trigger the photo stays.
- Theme: several topics; with the time-of-day trigger the photos match morning, day, evening or night.

## 2.30b2 (beta)

Screensaver photos restructured (needs integration 0.63.0b1):
- One photo source: Weather, Theme, Own or Image entities.
- Theme: Pixabay photos on a topic via the integration; replaces random photos from picsum.photos (which the display
  loaded directly from the internet).
- Image entities: rotating with a separate refresh interval for camera stills, or all at once as a grid; fill or show
  whole.
- Removed: the drawn "Animated" weather style (rendered sky) and the Openverse fallback for weather photos.
- Older integrations keep working: the old mixed source list is mapped to one source.

## 2.30b1 (beta)

- Fix: screensaver photos (Pixabay, media) and other Home Assistant images went black about 30 minutes after
  connecting. Images now use a fresh access token for every request and retry once on 401 (before, the token was only
  updated when the WebSocket reconnected).

## 2.29 (2026-12-05)

Stable release of 2.29b1–2.29b14:
- Display language: Automatic (Home Assistant), English, Deutsch, Français, Nederlands, Español, Italiano, Polski
  (Appearance → Language). All app texts are translated (settings, cards, dialogs, notifications, connection status).
  Language selection contributed by @jf2020 (#7); translations generated with AI, corrections welcome.
- Screensaver: weather photos from Pixabay (own key), backdrop tiles/soft gradient, "new image" / "doesn't fit",
  rendered animated weather sky.
- Voice input on the on-screen keyboard (microphone key), gesture actions for screensaver, screen off, script, action
  and entity, plus the other board items HP-105 to HP-110. Details in the beta entries below.

## 2.29b12 (beta)

- Rendered sky: overcast now a dark, moody grey deck with soft noise-based cloud texture instead of a light blue sky
  with round blobs; cumulus clouds from fractal noise with flat bases; textures scale uniformly, so portrait displays
  are no longer stretched.

## 2.29b11 (beta)

- Screensaver weather style "Animated" is now a rendered sky: gradient by sun elevation that turns grey with cloud
  cover, soft cloud textures in three drifting layers lit by time of day, sun glow, moon with its real phase, stars,
  fog banks, lightning strikes; rain and snow with depth.

## 2.29b10 (beta)

- Screensaver: "New photo" and "Doesn't fit" from the integration's settings page; weather photos follow the chosen
  motif (integration 0.61.0b9) and new settings take effect right away.

## 2.29b9 (beta)

- Voice input from the keyboard: the app registers as a voice input method, so the microphone key of the
  on-screen keyboard records, inserts the recognised text and switches back to the keyboard (Android speech
  recognition if available, otherwise HA speech-to-text; needs integration 0.61.0 or later).
- Screensaver photos: clock and texts sit on tinted tiles by default (option "Backdrop": tiles, soft gradient,
  none; integration 0.61.0b8).

## 2.29b8 (beta)

- Keyboard closes when tapping outside the text field or pressing Done on the keyboard.

## 2.29b7 (beta)

- Screensaver weather photos: no photographer credit in the caption; the caption ("Now · Cloudy") is hidden when the
  weather is already shown on the screensaver (forecast photos keep their label).
- Better matching Pixabay photos with integration 0.61.0b7 (night photos at night).

## 2.29b6 (beta)

- Capabilities for repairs: state-label badge options (name, icon, image, actions, show_icon/show_state) and
  `entity_id` of the mushroom template badge are supported; button-card declares `protect` in actions.

## 2.29b5 (beta)

Needs integration **0.61.0b5**.
- Weather photos from Pixabay instead of Pexels; the images are served by HA (Pixabay forbids hotlinking), the
  photographer is credited in the caption.

## 2.29b4 (beta)

Needs integration **0.61.0b4** for Pexels.
- Screensaver weather photos from Pexels when chosen as photo source: the integration searches with your key by
  condition and time of day; the photographer is credited in the caption. Falls back to the HA Panel photos.

## 2.29b3 (beta)

- Screensaver photos: a soft dark gradient behind clock, weather and infos keeps them readable on bright photos;
  its strength follows the brightness of the photo underneath (dark photos stay untouched).
- Bubble media player: the main buttons have no background unless the theme sets
  `--bubble-media-player-button-background-color` (as bubble-card; full-width bottom buttons unchanged) (HP-105).
- Tile card: the icon background only shows when the icon is tappable (toggle domains or an `icon_tap_action`), as in HA (HP-105).
- Tile features and sliders: background opacity is applied on top of the colour's own alpha, as CSS opacity does
  (inactive colours with transparency were drawn too bright) (HP-105).

## 2.29b2 (beta)

- Dictation uses Android's own speech recognition when the device has one installed, otherwise HA Assist as before
  (HP-106).
- Screensaver weather photos stayed black: the HA access token was also sent to other servers (GitHub refused
  the request). It is now only sent to HA itself.
- Screensaver: the photo caption ("Now · Cloudy") moves to a free corner instead of overlapping the weather.

## 2.29b1 (beta)

Needs integration **0.61.0b2** for dictation, the gesture builder and the screensaver layout.
- Screensaver on proximity: the screensaver is drawn before the backlight comes on, so the dashboard no longer
  flashes up first (HP-107).
- Dictation: text fields show a microphone while focused. Tap to speak; the text is recognised by the Assist
  pipeline in HA (speech-to-text only) and inserted at the cursor. A running wake word pauses meanwhile (HP-106).
- Gestures: combinations can also run a script, a service or open an entity (switches to its page if it is on
  the dashboard, otherwise a pop-up), show the screensaver or turn the screen off. They are set up in the
  integration sidebar; changes in the app are reported back (HP-108).
- Screensaver layout: clock, date, weather, infos and playback each get a position in a 3×3 grid and a size;
  same position stacks, nothing overlaps, too large content is scaled down. Clock options like the HA clock card
  (time format; analog face, ticks, border, second hand). Info entities show icon, name, state, last changed as
  chosen; playback shows title, artist, album, app as chosen (HP-110).
- Theme check: an invalid `url(…)` in `lovelace-background` (also ignored by browsers) and
  `card-mod-state-history-charts` (more-info spacing only) are no longer reported as repairs (HP-109).

## 2.28 (2026-12-01)

Changes since 2.27, including the betas 2.28b1–b2. New screen logic, needs integration **0.59.0**.
- States off < screensaver < dashboard. Waking (proximity, notification) only raises the state and restarts
  the timers; the extra 10 s keep-awake is gone.
- Proximity and notifications wake to a target: nothing, screensaver or dashboard. Important notifications
  always wake to the dashboard, low/min never.
- Screensaver turned on from HA is held: no auto-off, it comes back after a touch. Off from HA shows the
  dashboard.
- Screen on from HA keeps a running screensaver (e.g. when only the brightness changes).
- Automatic brightness works without *Turn off automatically*.
- Settings page: *Turn off automatically*, *Time until off*, *Proximity* and *Notification* targets.
- Dynamic badges: settings (on/off, add badge row, pages, position) now come from the integration sidebar,
  changes are reported back (b2).

## 2.27 (2026-12-01)

Changes since 2.26, including the betas 2.27b1–b9. Needs integration **0.58.0** for the new settings in the
sidebar (proximity action, weather image style, photo change and transition).

### Live activities and dynamic badges
- **Dynamic badges:** swipe a live activity up, right or fully left and it keeps running as a small, softly
  pulsing badge in the **badge row of the view** – icon, title and progress in % in the notification colour.
  If the view has no badge row, it appears just for the badges (b1, b6, b7).
- Tap a dynamic badge: more-info of the related entity (`entity_id`); without an entity, or on hold, the
  live activity is shown again.
- New settings on the display (settings page › Notifications): **Dynamic badges** on/off, **show on** all
  views or start page only, **position** centre, left of the first or right of the last badge (b7).
- Deleting a live activity now only via a half swipe left and *Delete*; a full swipe left collapses it (b6).
- With dynamic badges off, collapsed activities are shown by the glow bar as before.

### Screensaver
- **Weather images** in three styles: free photos per weather condition from this repository (Openverse only
  as fallback), photos with **moving weather** (rain, snow, lightning, fog, stars) or a **drawn animated
  scene** (b1).
- Weather follows the **time of day** by sun elevation: dawn, day, dusk and night; new photos for dawn, dusk
  and night, day photos tinted at twilight and night (b3).
- Animated sky colours follow the sun elevation, rising and setting; colours from the
  [Nimbus Weather Card](https://github.com/maxfok/nimbus-weather-card) (MIT) (b4).
- **Photo change:** after a time, on a change of weather or time of day, or off; **transition** fade, Ken Burns
  (fade with slow zoom) or cut, with adjustable duration (b8).

### Proximity and screen
- **Proximity action:** nothing, wake, or wake and end the screensaver (b1).
- *Wake* while the screensaver runs keeps the screensaver, switches the screen on and restarts the
  screen-off timer (b9).

### Bluetooth and thermostat
- The Bluetooth temperature sensor stays connected **directly to the display**: the scan restarts after
  4 min without data, alternates filtered/unfiltered scanning and restarts when Bluetooth comes back;
  readings received through the Bluetooth proxy count too. HA is only the fallback (b1).
- Bluetooth is switched on automatically when the thermostat sensor or the Bluetooth proxy needs it
  (it was off by default on the Wall Display XL) (b2).
- Bluetooth is restarted when Android stops accepting BLE scans (status 133), at most once an hour (b5).

### Cards
- **Camera full screen:** tap a camera for a full-screen live view with sound toggle, details and optional
  action buttons (attribute `hapanel_actions`) (b1).
- **Energy:** day / week / month / year, *compare with previous period*, `energy-date-selection` card with
  range chips, moving dots in the distribution card (b1).
- **Sankey:** Home Assistant's own layout (pass-through nodes, fewer crossings, even spacing, wrapped labels) (b1).
- **Map:** history paths (`hours_to_show`), marker clusters, scale ruler, `show_zone_radius`, per-entity
  conditions, overview list (`show_list`) (b1).
- **Badges:** state/label options, entity picture, Mushroom template badge with `entity_id`, Mushroom quickbar
  chip opens a search (b1).
- **button-card:** `custom_fields` (text, template or card), lock with unlock action, PIN/password protection,
  tooltip, spinner, `live_stream` background, opacity and grayscale; `show_live_stream` with a camera entity (b1, b3).
- **clock-weather-card:** animated weather icons, loading placeholders, display precision from HA (b1).
- **picture-entity** fills the section width by default, as in Home Assistant (b3).
- **Card packages:** unsupported card types can be added as JSON packages from the catalog (`cards/`) or
  from `/config/www/hapanel/cards/`; first package: Home Connect appliances. `entity-button` and
  `shopping-list` work as aliases (b1).

### Fixes and build
- Template rendering no longer overloads on many subscriptions.
- Release workflow publishes versions with `a`/`b`/`rc` as pre-releases (beta channel).
- README: *Add to Home Assistant* buttons.

## 2.26 (2026-11-29)

- First public release. Signed releases on GitHub by tag; signing password no longer in the code.
