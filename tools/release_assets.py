"""Release-Dateien aus einem fertigen Build erzeugen (ab 2.26, wie hapanel-build.sh + hapanel-dist.sh auf Jarvis).

Aufruf: python3 tools/release_assets.py <apk-Ordner> <changes.json> <build.gradle.kts> <Zielordner>
Ergebnis im Zielordner: hapanel.apk (universell), hapanel-<abi>.apk, hapanel.json (version, version_code, sha256,
abis, summary, notes, built) – gleiche Namen wie unter http://<jarvis>:8790/dist, damit die Integration
GitHub-Releases (…/releases/latest/download) als Quelle nutzen kann.
"""
import hashlib
import json
import os
import re
import shutil
import sys
from datetime import datetime, timezone

out, changes, gradle, dest = sys.argv[1:5]
g = open(gradle, encoding="utf-8").read()
name = re.search(r'versionName = "([^"]+)"', g).group(1)
code = int(re.search(r"versionCode = (\d+)", g).group(1))
os.makedirs(dest, exist_ok=True)


def sha(p: str) -> str:
    return hashlib.sha256(open(p, "rb").read()).hexdigest()


# ab 2.35b10: release-Build (Ordner …/apk/release); Debug-Namen bleiben als Rückfall
variant = "release" if os.path.isfile(os.path.join(out, "app-universal-release.apk")) or os.path.isfile(os.path.join(out, "app-release.apk")) else "debug"
uni = os.path.join(out, f"app-universal-{variant}.apk")
if not os.path.isfile(uni):
    uni = os.path.join(out, f"app-{variant}.apk")
shutil.copyfile(uni, os.path.join(dest, "hapanel.apk"))
abis = {}
for abi in ("armeabi-v7a", "arm64-v8a"):
    src = os.path.join(out, f"app-{abi}-{variant}.apk")
    if os.path.isfile(src):
        shutil.copyfile(src, os.path.join(dest, f"hapanel-{abi}.apk"))
        abis[abi] = sha(src)
info = {"version": name, "version_code": code, "sha256": sha(os.path.join(dest, "hapanel.apk"))}
if abis:
    info["abis"] = abis
items = [c for c in json.load(open(changes, encoding="utf-8"))["changes"] if c.get("version") == name]
info["summary"] = "; ".join(f"{c['type']}: {c['text'].split(';')[0].split('(')[0].strip()}" for c in items)[:250] or None
info["notes"] = "\n".join(f"- **{c['type']}** ({c['kind']}): {c['text']}" for c in items) or None
info["built"] = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
json.dump(info, open(os.path.join(dest, "hapanel.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
open(os.path.join(dest, "notes.md"), "w", encoding="utf-8").write(info["notes"] or f"HA Panel {name}")
print(f"{name} ({code}) {info['sha256'][:12]} abis={list(abis)}")
