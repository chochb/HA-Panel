#!/usr/bin/env python3
"""Theme-Variablen, die die App auswerten kann, aus den Kotlin-Quellen sammeln -> assets/theme-reads.json.

Aufruf (im Repo-Wurzelverzeichnis): python3 tools/extract_theme_reads.py
Erfasst alle Zeichenketten, die wie CSS-Variablennamen aussehen (auch in var(--…)); dynamisch zusammengesetzte
Namen (z. B. "state-$domain-…") stehen als Muster in PATTERNS. Nach neuen Theme-Lesestellen erneut ausführen.
"""
import glob, json, re, os

SRC = "app/src/main/java/io/github/chochb/hapanel"
OUT = "app/src/main/assets/theme-reads.json"
# dynamisch gebildete Namen (StateColor, Mushroom, Klima, Wettersymbole, Farbnamen der Option color)
PATTERNS = ["state-*-color", "rgb-*", "mush-rgb-*", "weather-icon-*", "ha-font-size-*", "ha-font-weight-*", "ha-space-*", "ha-line-height-*"]
# Farbnamen der Option color (StateColor.NAMED): --<name>-color
NAMED = ["primary", "accent", "disabled", "red", "pink", "purple", "deep-purple", "indigo", "blue", "light-blue", "cyan",
         "teal", "green", "light-green", "lime", "yellow", "amber", "orange", "deep-orange", "brown", "light-grey", "grey",
         "dark-grey", "blue-grey", "black", "white"]

names = set()
for f in glob.glob(os.path.join(SRC, "**", "*.kt"), recursive=True):
    s = open(f, encoding="utf-8").read()
    for m in re.finditer(r'"(?:--)?([a-z][a-z0-9_]*(?:-[a-z0-9_]+)+)"', s):
        names.add(m.group(1))
    for m in re.finditer(r'var\(--([a-z][a-z0-9_]*(?:-[a-z0-9_]+)+)', s):
        names.add(m.group(1))
names |= {n + "-color" for n in NAMED}
json.dump({"names": sorted(names), "patterns": PATTERNS}, open(OUT, "w"), indent=1)
print(f"{len(names)} Namen, {len(PATTERNS)} Muster -> {OUT}")
