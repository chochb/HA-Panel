# Sendspin playback (experimental)

In Settings → Connection on Android 8 or later, tap Music Assistant to edit the player name and optional WebSocket URL. Leave the address blank for local discovery or specify e.g. `ws://music.local:8927/sendspin` to choose a server. Use a current Android System WebView (Chromium 100+). Enable Sendspin, then pair the new player in Music Assistant using the code displayed in the connection settings. Do not share that code. Unpaired playback is disabled. Pairing keys and player volume live in the dedicated local WebView origin. Disabling closes playback but retains pairing.

Use Music Assistant to set music volume, output delay and sync group membership. The panel attenuates only the music signal by 20 dB during Assist and speech playback. The Android media volume remains the ceiling for both. The activity owns the player, so the built-in screensaver can run but closing HA Panel or Android suspending the app can interrupt playback. No background service or HA integration update is required. PCM uses more bandwidth than compressed audio.

## Rebuilding

From tools/sendspin with Node 24, run `npm ci --ignore-scripts` then `npm run build` and `npm test`. The checked-in bundle lets Android builds run without Node. The build inserts a local gain stage in the official SDK's Web Audio output. Review this adapter on SDK upgrades. Licenses are bundled alongside the player.

## Device checks before release

- Android 7: no Sendspin controls or player. On 8+, verify default off and no discovery until enabled.
- Test discovery and manual address separately, confirm pairing and saved identity after relaunch.
- Play a sync group. Check drift, screen saver playback and reconnect after a network interruption.
- Trigger Assist during music, change volume while ducked and check restoration to the new level.
- Disable while playing and verify immediate stop without changing other players.

## Isolated hardware test

A separate test activity hosting the player on a Shelly Wall Display X2i (Android 11, WebView 131) paired with a local aiosendspin 14.0.0 server over a manual URL and played 48 kHz stereo PCM. A second run with a Web Audio analyser after the music fader measured a tenfold reduction in peak amplitude and recovery when the duck command was toggled programmatically. This does not verify physical speaker output, actual Assist events, discovery, or group timing in the full app.
