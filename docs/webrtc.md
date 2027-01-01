# Optional WebRTC module

The Gradle dependency supplies the JVM API. APK packaging excludes the JNI library.
CI checks each APK. Release tags must match v + versionName. The release job
extracts the exact Maven Central AAR, checks its pinned hash and each ABI against
app/src/main/assets/webrtc.properties and publishes .so and .sha256 files.
On SDK changes, review the upstream artifact and update the catalog and pins together.
The app trusts the pins inside the signed APK, never a remote checksum.
It downloads from the release matching its versionName and falls back to the
latest stable release (same file as long as the SDK pin is unchanged), so
alphas and local builds without an own release work too. The release job
takes the AAR from the Gradle cache and only falls back to Maven Central
(with backoff) when it is missing.

For a debug build before release, run the following from the repository root
with a connected test display. Use the **process** ABI, e.g. armeabi-v7a on a
32-bit Android install. The debug package must be debuggable for run-as.

```sh
python3 tools/webrtc_assets.py debug dist
module=webrtc-150.7871.10-armeabi-v7a.so
adb shell run-as io.github.chochb.hapanel mkdir -p no_backup
adb shell -T "run-as io.github.chochb.hapanel sh -c 'cat > no_backup/$module && chmod 400 no_backup/$module'" < "dist/$module"
```

Check default HLS, opt-in through the badge, playback after restart offline from
GitHub, compatibility mode, switching back, lost ICE, and unavailable downloads.
A preseeded module still undergoes digest verification. A fresh install with a
missing release should keep HLS and report a failed installation.
