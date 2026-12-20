#!/usr/bin/env python3
"""Generate the iOS icon assets from Android's QsIcons.kt (one icon set for both apps).

Writes ios/QualitySpend/Resources/Assets.xcassets/Icons/<Name>.imageset/<Name>.svg as template images
(24x24, 1.75 stroke, round caps/joins). Run after changing QsIcons.kt: python3 ios/dev/export-icons.py
Only the icon sets it generates are rewritten: hand-added ones (Bolt, Tv and the other card icons) are kept.
"""
import json, os, re, shutil, sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SRC = os.path.join(ROOT, "android/app/src/main/java/com/qualityspend/app/ui/designsystem/icons/QsIcons.kt")
OUT = os.path.join(ROOT, "ios/QualitySpend/Resources/Assets.xcassets/Icons")

def fmt(v):
    s = ("%f" % v).rstrip("0").rstrip(".")
    return s if s not in ("", "-0") else "0"

def rect(x, y, w, h, r):
    return (f"M{fmt(x + r)} {fmt(y)}h{fmt(w - 2*r)}a{fmt(r)} {fmt(r)} 0 0 1 {fmt(r)} {fmt(r)}v{fmt(h - 2*r)}"
            f"a{fmt(r)} {fmt(r)} 0 0 1 -{fmt(r)} {fmt(r)}h-{fmt(w - 2*r)}a{fmt(r)} {fmt(r)} 0 0 1 -{fmt(r)} -{fmt(r)}"
            f"v-{fmt(h - 2*r)}a{fmt(r)} {fmt(r)} 0 0 1 {fmt(r)} -{fmt(r)}z")

def circle(cx, cy, r):
    return f"M{fmt(cx - r)} {fmt(cy)}a{fmt(r)} {fmt(r)} 0 1 0 {fmt(2*r)} 0a{fmt(r)} {fmt(r)} 0 1 0 -{fmt(2*r)} 0z"

def nums(s):
    return [float(n.rstrip("f")) for n in s.split(",")]

def parse_args(body):
    out, i = [], 0
    for m in re.finditer(r'"([^"]*)"|rect\(([^)]*)\)|circle\(([^)]*)\)', body):
        if m.group(1) is not None: out.append(m.group(1))
        elif m.group(2) is not None: out.append(rect(*nums(m.group(2))))
        else: out.append(circle(*nums(m.group(3))))
    return out

src = open(SRC).read()
src = src[: src.index("private fun icon(")]
icons = {}
for m in re.finditer(r'val (\w+) = icon\(\s*"(\w+)",(.*?)\)\s*\n', src, re.S):
    icons[m.group(1)] = parse_args(m.group(3))
if len(icons) < 40:
    sys.exit(f"parsed only {len(icons)} icons; check the regex against QsIcons.kt")

os.makedirs(OUT, exist_ok=True)
json.dump({"info": {"author": "xcode", "version": 1}, "properties": {"provides-namespace": True}},
          open(os.path.join(OUT, "Contents.json"), "w"), indent=2)
for name, paths in icons.items():
    d = os.path.join(OUT, f"{name}.imageset")
    shutil.rmtree(d, ignore_errors=True)
    os.makedirs(d)
    body = "".join(f'<path d="{p}"/>' for p in paths)
    svg = ('<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24" fill="none" '
           'stroke="#000" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round">' + body + "</svg>\n")
    open(os.path.join(d, f"{name}.svg"), "w").write(svg)
    json.dump({"images": [{"filename": f"{name}.svg", "idiom": "universal"}],
               "info": {"author": "xcode", "version": 1},
               "properties": {"preserves-vector-representation": True, "template-rendering-intent": "template"}},
              open(os.path.join(d, "Contents.json"), "w"), indent=2)
print(f"{len(icons)} icons → {os.path.relpath(OUT, ROOT)}")
print("NAMES:" + ",".join(icons))
