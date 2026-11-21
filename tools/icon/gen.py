"""Icons für HA Panel erzeugen (Entwurf A, 21.11.2026): App (adaptiv + PNG-Rückfall) und Integration (brand/).

Aufruf (auf Jarvis, aus dem App-Repo):
  docker run --rm -v $PWD:/src -v /mnt/ssd/build/hapanel-integration:/int -w /src python:3.13-slim sh -c \
    "apt-get -qq update >/dev/null && apt-get -qq install -y libcairo2 >/dev/null && pip -q install cairosvg >/dev/null && \
     python tools/icon/gen.py app/src/main/res /int/custom_components/hapanel/brand"
"""
import os, sys
import cairosvg
SVG = '''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 160 160" width="512" height="512">
  <rect x="0" y="0" width="160" height="160" rx="36" fill="#3B3F9E"/>
  <rect x="40" y="22" width="80" height="116" rx="12" fill="none" stroke="#FFFFFF" stroke-width="6"/>
  <rect x="52" y="36" width="25" height="25" rx="5" fill="#FFFFFF"/>
  <rect x="83" y="36" width="25" height="25" rx="5" fill="#9FA8FF"/>
  <rect x="52" y="67" width="25" height="25" rx="5" fill="#9FA8FF"/>
  <rect x="83" y="67" width="25" height="25" rx="5" fill="#FFFFFF"/>
  <rect x="52" y="98" width="56" height="26" rx="5" fill="#FFC857"/>
</svg>
'''
res, brand = sys.argv[1], sys.argv[2]
os.makedirs(brand, exist_ok=True)
for name, size in (("icon.png", 256), ("icon@2x.png", 512)):
    cairosvg.svg2png(bytestring=SVG.encode(), write_to=os.path.join(brand, name), output_width=size, output_height=size)
for d, s in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
    os.makedirs(f"{res}/mipmap-{d}", exist_ok=True)
    cairosvg.svg2png(bytestring=SVG.encode(), write_to=f"{res}/mipmap-{d}/ic_launcher.png", output_width=s, output_height=s)
k = 0.42  # Motiv für das adaptive Icon: Mitte (80,80) -> (54,54), Schutzzone 66 dp
def f(v): return f"{v:.2f}".rstrip("0").rstrip(".")
def rr(x, y, w, h, r):
    return (f"M{f(x+r)},{f(y)}h{f(w-2*r)}a{f(r)},{f(r)} 0 0 1 {f(r)},{f(r)}v{f(h-2*r)}a{f(r)},{f(r)} 0 0 1 -{f(r)},{f(r)}"
            f"h-{f(w-2*r)}a{f(r)},{f(r)} 0 0 1 -{f(r)},-{f(r)}v-{f(h-2*r)}a{f(r)},{f(r)} 0 0 1 {f(r)},-{f(r)}z")
def t(x, y, w, h, r): return (54+(x-80)*k, 54+(y-80)*k, w*k, h*k, r*k)
def p(d, fill=None, stroke=None, sw=None):
    a = f'    <path android:pathData="{d}"'
    if fill: a += f' android:fillColor="{fill}"'
    if stroke: a += f' android:strokeColor="{stroke}" android:strokeWidth="{sw}"'
    return a + " />"
frame = t(40, 22, 80, 116, 12)
tiles = [(t(52,36,25,25,5),"#FFFFFF"), (t(83,36,25,25,5),"#9FA8FF"), (t(52,67,25,25,5),"#9FA8FF"), (t(83,67,25,25,5),"#FFFFFF"), (t(52,98,56,26,5),"#FFC857")]
head = ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Icon HA Panel (Entwurf A, 21.11.2026), erzeugt mit tools/icon/gen.py -->\n'
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n')
os.makedirs(f"{res}/drawable", exist_ok=True); os.makedirs(f"{res}/mipmap-anydpi-v26", exist_ok=True)
for name, mono in (("foreground", False), ("monochrome", True)):
    body = p(rr(*frame), stroke="#FFFFFF", sw=round(6*k, 2)) + "\n" + "\n".join(p(rr(*g), fill="#FFFFFF" if mono else c) for g, c in tiles)
    open(f"{res}/drawable/ic_launcher_{name}.xml", "w").write(head + body + "\n</vector>\n")
open(f"{res}/drawable/ic_launcher_background.xml", "w").write(
    '<?xml version="1.0" encoding="utf-8"?>\n<shape xmlns:android="http://schemas.android.com/apk/res/android">\n    <solid android:color="#3B3F9E" />\n</shape>\n')
open(f"{res}/mipmap-anydpi-v26/ic_launcher.xml", "w").write(
    '<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
    '    <background android:drawable="@drawable/ic_launcher_background" />\n    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n'
    '    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n</adaptive-icon>\n')
print("ok")
