#!/bin/bash
# HA Panel bauen. Aufruf: nohup /mnt/ssd/build/hapanel-build.sh >/dev/null 2>&1 &
# Ergebnis: app/build/outputs/apk/debug/app-debug.apk und daneben hapanel.json (Version, sha256) für den
# Update-Eintrag der Integration (beides nach /config/hapanel/ als hapanel.apk und hapanel.json).
B=/mnt/ssd/build; S=$B/hapanel  # Pfade auf Jarvis
docker run --rm -v $S:/src -v $B/gradle-cache:/root/.gradle -v $B/android-home:/root/.android -w /src \
  ghcr.io/cirruslabs/android-sdk:36 ./gradlew --no-daemon assembleDebug > $B/hapanel-build.log 2>&1
RC=$?
if [ $RC -eq 0 ]; then
  OUT=$S/app/build/outputs/apk/debug
  NAME=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' $S/app/build.gradle.kts)
  CODE=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' $S/app/build.gradle.kts)
  SUM=$(sha256sum $OUT/app-debug.apk | cut -d' ' -f1)
  printf '{"version": "%s", "version_code": %s, "sha256": "%s", "built": "%s"}\n' "$NAME" "$CODE" "$SUM" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > $OUT/hapanel.json
  cat $OUT/hapanel.json >> $B/hapanel-build.log
fi
echo "EXIT $RC" >> $B/hapanel-build.log
