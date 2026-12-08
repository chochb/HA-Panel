#!/usr/bin/env python3
"""Generate the wiki page "Supported cards" from the card specs in the app source.

Usage: python3 tools/cards_wiki.py [out.md]   (default: stdout)
Reads every `"type" to \"\"\"{json}\"\"\"` spec under app/src/main/java (features excluded)
plus the JSON card packages in cards/. Run it on every release.
"""
import json, pathlib, re, subprocess, sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/io/github/chochb/hapanel"
SPEC = re.compile(r'"([^"\s]+)"\s+to\s+(?:"""(.*?)"""|([A-Z_][A-Z0-9_]*)\b)', re.S)
CONST_RAW = re.compile(r'(?:const\s+)?val\s+([A-Z_][A-Z0-9_]*)\s*=\s*"""(.*?)"""', re.S)
CONST_STR = re.compile(r'(?:const\s+)?val\s+([A-Z_][A-Z0-9_]*)\s*=\s*"((?:[^"\\]|\\.)*)"')


def consts(files):
    out = {}
    for f in files:
        t = f.read_text()
        for n, v in CONST_RAW.findall(t):
            out[n] = v
        for n, v in CONST_STR.findall(t):
            out.setdefault(n, bytes(v, "utf-8").decode("unicode_escape"))
    return out


def resolve(s, c):
    for _ in range(3):
        s = re.sub(r"\$\{(?:[A-Za-z0-9_]+\.)?([A-Z_][A-Z0-9_]*)\}", lambda m: c.get(m.group(1), "null"), s)
        s = re.sub(r"\$([A-Z_][A-Z0-9_]*)", lambda m: c.get(m.group(1), "null"), s)
    return s


def group(path):
    p = str(path)
    if "/hacs/m3/" in p:
        return "M3 Cards"
    if "/hacs/" in p or "Grafit" in path.name:
        return "Custom cards (HACS)"
    return "Home Assistant cards"


def note(v):
    if isinstance(v, dict):
        return v.get("en") or next(iter(v.values()), "")
    return str(v)


def cell(items):
    return ", ".join(f"`{i}`" for i in items) if items else "–"


def vkey(v):
    m = re.match(r"(\d+)\.(\d+)(?:\.(\d+))?(?:b(\d+))?", v or "")
    if not m:
        return (0, 0, 0, 0)
    a, b, c, beta = m.groups()
    return (int(a), int(b), int(c or 0), int(beta) if beta else 10**6)


def history():
    """First app version per card type (changes.json) and the latest stable version (CHANGELOG)."""
    since = {}
    try:
        for e in json.loads((ROOT / "changes.json").read_text())["changes"]:
            t, v = e.get("type"), e.get("version")
            if t and v and (t not in since or vkey(v) < vkey(since[t])):
                since[t] = v
    except (OSError, ValueError, KeyError):
        pass
    stable = "0"
    for m in re.finditer(r"^## (\d+\.\d+(?:\.\d+)?) \(", (ROOT / "CHANGELOG.md").read_text(), re.M):
        stable = m.group(1)
        break
    return since, stable


def in_tag(tag, t):
    """True/False whether the type string occurs in the app source of tag; None if git or the tag is missing."""
    needle = t.split("/")[0]
    try:
        r = subprocess.run(["git", "-C", str(ROOT), "grep", "-q", "-F", f'"{needle}"', tag, "--", "app/src/main"],
                           capture_output=True, text=True)
    except OSError:
        return None
    return {0: True, 1: False}.get(r.returncode)


def main():
    since, stable = history()
    files = [f for f in SRC.rglob("*.kt") if "/features/" not in str(f)]
    c = consts(files)
    groups, errors = {}, []
    for f in sorted(files):
        for t, raw, ref in SPEC.findall(f.read_text()):
            if ref:
                if ref not in c:
                    continue
                raw = c[ref]
            if t.startswith(("dashboard", "view", "section")):
                continue
            try:
                spec = json.loads(resolve(raw, c))
            except ValueError as e:
                errors.append(f"{f.name}:{t}: {e}")
                continue
            if not isinstance(spec, dict) or "keys" not in spec:
                continue
            groups.setdefault(group(f), {})[t] = spec
        text = f.read_text()
        for m in re.finditer(r"override val types\s*=\s*setOf\((.*?)\)", text, re.S):
            declared = re.findall(r'"([^"]+)"', m.group(1))
            a = re.search(r"override val specs\s*=\s*types\.associateWith\s*\{\s*([A-Z_][A-Z0-9_]*)\s*\}", text)
            for t in declared:
                if any(t in g for g in groups.values()):
                    continue
                spec = None
                if a and a.group(1) in c:
                    try:
                        spec = json.loads(resolve(c[a.group(1)], c))
                    except ValueError:
                        spec = None
                m2 = re.search(r'"' + re.escape(t) + r'"\s+to\s+listOf\((.*?)\)', text, re.S)
                if spec is None and m2:
                    spec = {"keys": re.findall(r'"([^"]+)"', m2.group(1))}
                groups.setdefault(group(f), {})[t] = spec or {"keys": []}
    base = json.loads((ROOT / "app/src/main/assets/capabilities-base.json").read_text())
    for sub, spec in (base.get("bubble") or {}).items():
        if isinstance(spec, dict) and "keys" in spec:
            groups.setdefault("Custom cards (HACS)", {})[f"custom:bubble-card/{sub}"] = spec
    groups.get("Custom cards (HACS)", {}).pop("custom:bubble-card", None)
    for pf in sorted((ROOT / "cards").glob("*.json")):
        if pf.name == "index.json":
            continue
        d = json.loads(pf.read_text())
        for t, card in (d.get("cards") or {}).items():
            keys = list((card.get("defaults") or {}).keys())
            keys += re.findall(r"\$\{([A-Za-z0-9_.-]+)\}", json.dumps(card.get("template")))
            groups.setdefault("Card packages", {})[t] = {"keys": list(dict.fromkeys(keys)), "package": pf.name}
    if errors:
        sys.stderr.write("\n".join(errors) + "\n")
    order = ["Home Assistant cards", "Custom cards (HACS)", "M3 Cards", "Card packages"]
    total = sum(len(g) for g in groups.values())
    lines = [
        "<!-- Generated by tools/cards_wiki.py in chochb/HA-Panel – do not edit by hand. -->",
        f"HA Panel draws **{total} card types** natively (Bubble Card counted per `card_type`). This page lists every card type the app knows, "
        "the options it reads, options it supports only in part, and options it ignores on purpose.",
        "",
        "Options not listed here are reported as findings on the HA Panel integration's diagnostics page, "
        "so you can see on each display what a dashboard uses that the app does not draw.",
        "",
        f"Generated from the app source; latest stable app version: **{stable}**. Cards marked *(beta)* are only in the beta channel so far.",
        "",
        "- **Since:** first app version with a recorded change for this card (older cards: earlier than the change log).",
        "- **Options:** keys the app reads.",
        "- **Partly:** supported with a limitation (see note).",
        "- **Ignored:** keys that make no sense on a wall display (for example browser-only styling); "
        "they do not cause a finding.",
        "",
    ]
    lines += ["**Groups:** " + " · ".join(f"[{g} ({len(groups[g])})](#{re.sub(r'[^a-z0-9 -]', '', f'{g} ({len(groups[g])})'.lower()).replace(' ', '-')})"
                                       for g in order if groups.get(g)), ""]
    for g in order:
        cards = groups.get(g)
        if not cards:
            continue
        lines += [f"## {g} ({len(cards)})", ""]
        for t in sorted(cards):
            s = cards[t]
            part = s.get("partial") or {}
            if isinstance(part, list):
                part = {k: "" for k in part}
            lines.append(f"### `{t}`")
            lines.append("")
            v = since.get(t) or since.get(t.split("/")[0])
            beta = (not s.get("package") and in_tag(f"v{stable}", t) is False) or (v is not None and vkey(v)[:3] > vkey(stable)[:3])
            if v or beta:
                lines.append(f"- **Since:** " + (f"app {v}" if v else "next release") + (" (beta)" if beta else ""))
            lines.append(f"- **Options:** {cell(s.get('keys')) if s.get('keys') else 'all options of the original card'}")
            if part:
                notes = "; ".join(f"`{k}`" + (f" – {note(v)}" if note(v) else "") for k, v in part.items())
                lines.append(f"- **Partly:** {notes}")
            vals = s.get("values") or {}
            for k, v in vals.items():
                if isinstance(v, dict) and v.get("allowed"):
                    lines.append(f"- **`{k}` values:** {cell(v['allowed'])}")
            if s.get("superfluous"):
                lines.append(f"- **Ignored:** {cell(s['superfluous'])}")
            if s.get("package"):
                lines.append(f"- **Package:** `{s['package']}`")
            lines.append("")
    text = "\n".join(lines).rstrip() + "\n"
    if len(sys.argv) > 1:
        pathlib.Path(sys.argv[1]).write_text(text)
    else:
        sys.stdout.write(text)


if __name__ == "__main__":
    main()
