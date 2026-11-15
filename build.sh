#!/bin/bash
# HA Panel bauen. Aufruf: nohup /mnt/ssd/build/hapanel-build.sh >/dev/null 2>&1 &
B=/mnt/ssd/build; S=$B/hapanel  # Pfade auf Jarvis
docker run --rm -v $S:/src -v $B/gradle-cache:/root/.gradle -v $B/android-home:/root/.android -w /src \
  ghcr.io/cirruslabs/android-sdk:36 ./gradlew --no-daemon assembleDebug > $B/hapanel-build.log 2>&1
echo "EXIT $?" >> $B/hapanel-build.log
