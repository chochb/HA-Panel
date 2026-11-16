#!/usr/bin/env python3
"""HA-Standard-Theme (hell/dunkel) aus dem gebauten HA-Frontend auslesen.

Aufruf: extract_theme_defaults.py <app.*.js aus /frontend_latest/> <ziel.json>

Das Frontend legt die Variablen als CSS-Bloecke `html{--name:wert;...}` ab.
Hell = alle Bloecke ohne Dunkel-Kennung, Dunkel = die Bloecke, die HA bei
darkMode zusaetzlich anwendet (beginnen mit --primary-background-color:#111
bzw. --ha-color-text-primary:var(--white-color)). Ergebnis ohne fuehrende "--".
"""
import json
import re
import sys

src = open(sys.argv[1], encoding="utf-8").read()
blocks = []
for m in re.finditer(r"`html\{([^`]*)\}`", src):
    body = m.group(1)
    if body.count("--") < 8:
        continue
    blocks.append(body)


def parse(body):
    out = {}
    for decl in re.split(r";(?![^(]*\))", body):
        if ":" not in decl or not decl.strip().startswith("--"):
            continue
        k, v = decl.split(":", 1)
        out[k.strip()[2:]] = v.strip()
    return out


DARK_MARKERS = ("--primary-background-color:#111", "--ha-color-text-primary:var(--white-color)")
light, dark = {}, {}
for b in blocks:
    target = dark if b.lstrip().startswith(DARK_MARKERS) else light
    target.update(parse(b))

if not dark or "primary-text-color" not in light:
    sys.exit("Bloecke nicht gefunden – Frontend-Aufbau geaendert?")
json.dump({"light": light, "dark": dark}, open(sys.argv[2], "w"), indent=0, sort_keys=True)
print(f"hell {len(light)}, dunkel {len(dark)} Variablen")
