"""Probe the Even G1 app (by eye) and record every screen for the clone spec.

Usage:
  python audio-lab/ui_probe.py dump <name>          # screenshot + element dump
  python audio-lab/ui_probe.py tap "<desc or text>" # tap first match
  python audio-lab/ui_probe.py back
Artifacts: docs/ui-reference/probe/<name>.png and <name>.txt (elements with bounds)
"""
import json
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ADB = Path(os.environ["USERPROFILE"]) / r"AppData\Local\Android\Sdk\platform-tools\adb.exe"
ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "docs" / "ui-reference" / "probe"


def adb(*args: str, capture: bool = True) -> str:
    r = subprocess.run([str(ADB), *args], capture_output=capture, text=True)
    return (r.stdout or "") if capture else ""


def dump_ui() -> str:
    adb("shell", "uiautomator dump /sdcard/_ui.xml >/dev/null 2>&1; cat /sdcard/_ui.xml")
    return adb("shell", "cat /sdcard/_ui.xml")


def elements(xml: str):
    out = []
    try:
        root = ET.fromstring(xml[xml.find("<hierarchy"):])
    except ET.ParseError:
        return out
    for n in root.iter("node"):
        text = n.get("text", "").replace("\n", " / ")
        desc = n.get("content-desc", "").replace("\n", " / ")
        b = n.get("bounds", "")
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", b)
        if not m:
            continue
        x = (int(m.group(1)) + int(m.group(3))) // 2
        y = (int(m.group(2)) + int(m.group(4))) // 2
        label = desc or text
        if label or n.get("clickable") == "true":
            out.append({
                "label": label,
                "text": text,
                "desc": desc,
                "clickable": n.get("clickable"),
                "class": n.get("class", "").split(".")[-1],
                "center": [x, y],
                "bounds": b,
            })
    return out


def capture(name: str) -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    xml = dump_ui()
    els = elements(xml)
    (OUT / f"{name}.txt").write_text(
        "\n".join(f"{e['label'][:60]:60s} click={e['clickable']:5s} {e['bounds']:22s} {e['class']}"
                  for e in els), encoding="utf-8")
    adb("shell", f"screencap -p /sdcard/{name}.png")
    adb("pull", f"/sdcard/{name}.png", str(OUT / f"{name}.png"))
    print(f"[captured] {name}: {len(els)} elements")


def tap(label: str) -> bool:
    xml = dump_ui()
    want = label.lower()
    match = None
    for e in elements(xml):
        if want in (e["desc"] or "").lower() or want in (e["text"] or "").lower():
            match = e
            break
    if not match:
        print(f"[miss] '{label}'")
        return False
    x, y = match["center"]
    adb("shell", f"input tap {x} {y}")
    print(f"[tap] '{label}' at {x},{y}")
    return True


def main() -> None:
    cmd = sys.argv[1] if len(sys.argv) > 1 else "dump"
    if cmd == "capture":
        capture(sys.argv[2])
    elif cmd == "tap":
        tap(sys.argv[2])
    elif cmd == "tapcap":
        tap(sys.argv[2])
        import time
        time.sleep(2.5)
        capture(sys.argv[3])
    elif cmd == "back":
        adb("shell", "input keyevent KEYCODE_BACK")
    elif cmd == "launch":
        adb("shell", "monkey -p com.even.g1 -c android.intent.category.LAUNCHER 1")
    else:
        capture(cmd)


if __name__ == "__main__":
    main()
