"""Publish original, unmodified native libraries. Fail closed on SDK or APK drift."""
from pathlib import Path
import hashlib
import sys
import time
import tomllib
import urllib.request
import zipfile


def digest(data):
    return hashlib.sha256(data).hexdigest()


def prepare(aar, dest, apks):
    version = tomllib.loads(Path("gradle/libs.versions.toml").read_text())["versions"]["webrtc"]
    pins = dict(line.split("=") for line in Path("app/src/main/assets/webrtc.properties").read_text().splitlines())
    if pins.pop("version") != version or digest(aar.read_bytes()) != pins.pop("aar"):
        raise ValueError("Unexpected WebRTC SDK")
    if set(pins) != {"armeabi-v7a", "arm64-v8a", "x86_64"}:
        raise ValueError("Unexpected ABI list")
    if not apks:
        raise ValueError("No APKs to inspect")
    for apk in apks:
        with zipfile.ZipFile(apk) as z:
            if any(name.endswith("/libjingle_peerconnection_so.so") for name in z.namelist()):
                raise ValueError(f"WebRTC packaged in {apk}")
    dest.mkdir(exist_ok=True, parents=True)
    with zipfile.ZipFile(aar) as z:
        for abi, expected in pins.items():
            data = z.read(f"jni/{abi}/libjingle_peerconnection_so.so")
            if digest(data) != expected:
                raise ValueError(f"Unexpected digest for {abi}")
            name = f"webrtc-{version}-{abi}.so"
            (dest / name).write_bytes(data)
            (dest / (name + ".sha256")).write_text(f"{expected}  {name}\n")


def fetch(version, aar):
    """Prefer the AAR Gradle already resolved (no extra Maven request), else Maven Central with backoff (429)."""
    cache = Path.home() / ".gradle/caches/modules-2/files-2.1/io.github.webrtc-sdk/android" / version
    cached = sorted(cache.glob(f"*/android-{version}.aar"))
    if cached:
        aar.write_bytes(cached[0].read_bytes())
        return
    url = f"https://repo.maven.apache.org/maven2/io/github/webrtc-sdk/android/{version}/android-{version}.aar"
    for attempt in range(5):
        try:
            urllib.request.urlretrieve(url, aar)
            return
        except OSError:
            if attempt == 4:
                raise
            time.sleep(30 * (attempt + 1))


if __name__ == "__main__":
    variant, output = sys.argv[1:]
    version = tomllib.loads(Path("gradle/libs.versions.toml").read_text())["versions"]["webrtc"]
    aar = Path("app/build") / f"webrtc-{version}.aar"
    fetch(version, aar)
    prepare(aar, Path(output), list(Path(f"app/build/outputs/apk/{variant}").glob("*.apk")))
