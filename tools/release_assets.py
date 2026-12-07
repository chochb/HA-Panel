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
# ab 2.43: Notizen aus dem CHANGELOG-Abschnitt dieser Version (Stable-Versionen haben in changes.json keine eigenen
# Einträge, nur ihre Betas → Update in HA stand ohne Changelog); Rückfall changes.json (bei Stable inkl. ihrer Betas)
def changelog_section(path: str, version: str) -> str | None:
    if not os.path.isfile(path):
        return None
    lines, body, hit = open(path, encoding="utf-8").read().splitlines(), [], False
    for ln in lines:
        if ln.startswith("## "):
            if hit:
                break
            hit = re.match(r"## " + re.escape(version) + r"(\s|$)", ln) is not None
            continue
        if hit:
            body.append(ln)
    text = "\n".join(body).strip()
    return text or None


def plain(md: str) -> str:
    return re.sub(r"[*`_]|\[([^\]]*)\]\([^)]*\)", lambda m: m.group(1) or "", md)


beta = re.search(r"(a|b|rc)\d+$", name) is not None
items = [c for c in json.load(open(changes, encoding="utf-8"))["changes"]
         if c.get("version") == name or (not beta and re.fullmatch(re.escape(name) + r"(a|b|rc)\d+", str(c.get("version"))))]
section = changelog_section(os.path.join(os.path.dirname(os.path.abspath(changes)), "CHANGELOG.md"), name)
if section:
    info["notes"] = section
    first = [plain(l.lstrip("- ").strip()) for l in section.splitlines() if l.strip() and not l.startswith("#")]
    info["summary"] = " ".join(first)[:250].rsplit(" ", 1)[0] if len(" ".join(first)) > 250 else " ".join(first) or None
else:
    info["summary"] = "; ".join(f"{c['type']}: {c['text'].split(';')[0].split('(')[0].strip()}" for c in items)[:250] or None
    info["notes"] = "\n".join(f"- **{c['type']}** ({c['kind']}): {c['text']}" for c in items) or None
info["built"] = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
json.dump(info, open(os.path.join(dest, "hapanel.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
open(os.path.join(dest, "notes.md"), "w", encoding="utf-8").write(info["notes"] or f"HA Panel {name}")
print(f"{name} ({code}) {info['sha256'][:12]} abis={list(abis)}")
