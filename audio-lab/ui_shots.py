"""Capture the preview UI screen-by-screen and build a review contact sheet.

Uses the debug-only `ui_route` intent extra so screenshots do not depend on tap coordinates:

    python audio-lab/ui_shots.py                 # capture every route, then the sheet
    python audio-lab/ui_shots.py --only ui_home  # capture a single route

Outputs:
    docs/ui-shots/<route>.png        raw device screenshots (1080x2400)
    docs/ui-shots/contact-sheet.png  labelled grid, one tile per screen
"""

from __future__ import annotations

import argparse
import subprocess
import sys
import time
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ADB = r"C:\Users\Jordan\AppData\Local\Android\Sdk\platform-tools\adb.exe"
PKG = "com.jstar.g1companion"
ACTIVITY = f"{PKG}/.MainActivity"

# Routes in the order a reviewer should walk them.
ROUTES: list[tuple[str, str]] = [
    ("ui_splash", "Splash"),
    ("ui_onboarding", "Onboarding"),
    ("ui_connect", "Connect guide"),
    ("ui_home", "Home"),
    ("ui_my_g1", "My G1"),
    ("ui_device_info", "Device Info"),
    ("ui_brightness", "Brightness"),
    ("ui_navigate", "Navigate"),
    ("ui_display", "Display"),
    ("ui_reset", "Reset Options"),
    ("ui_quick_note", "Quick Note"),
    ("ui_note_detail", "Note"),
    ("ui_text_translate", "Text Translate"),
    ("ui_event_log", "Event Log"),
    ("ui_translate", "Translate"),
    ("ui_transcribe", "Transcribe"),
    ("ui_assistant", "AI history"),
    ("ui_assistant_chat", "AI chat"),
    ("ui_teleprompt", "Teleprompt"),
    ("ui_touchbar", "TouchBar"),
    ("ui_settings", "Settings"),
    ("ui_headup", "HeadUp"),
    ("ui_theme", "Theme"),
    ("ui_notification", "Notification"),
    ("ui_companion", "Companion settings"),
    ("ui_gallery", "Style guide"),
]


def run(cmd: list[str], timeout: int = 60) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)


def wait_for_foreground(timeout: float = 8.0) -> None:
    """Polls until the app owns the focused window, so captures never catch the splash."""
    deadline = time.time() + timeout
    while time.time() < deadline:
        out = run([ADB, "shell", "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'"]).stdout
        if PKG in out:
            return
        time.sleep(0.25)


def capture(route: str, out_dir: Path, settle: float) -> Path:
    run([ADB, "shell", "am", "force-stop", PKG])
    run([ADB, "shell", "am", "start", "-n", ACTIVITY, "--es", "ui_route", route])
    wait_for_foreground()
    time.sleep(settle)
    remote = f"/sdcard/shot_{route}.png"
    run([ADB, "shell", f"screencap -p {remote}"])
    local = out_dir / f"{route}.png"
    run([ADB, "pull", remote, str(local)])
    run([ADB, "shell", f"rm -f {remote}"])
    return local


def contact_sheet(images: list[tuple[str, Path]], out_path: Path, cols: int = 4) -> None:
    if not images:
        return
    tile_w, label_h, pad = 420, 34, 14
    sample = Image.open(images[0][1])
    tile_h = int(sample.height * tile_w / sample.width)
    rows = (len(images) + cols - 1) // cols
    sheet = Image.new(
        "RGB",
        (cols * (tile_w + pad) + pad, rows * (tile_h + label_h + pad) + pad),
        (24, 24, 24),
    )
    draw = ImageDraw.Draw(sheet)
    try:
        font = ImageFont.truetype("segoeui.ttf", 20)
    except OSError:
        font = ImageFont.load_default()

    for index, (label, path) in enumerate(images):
        row, col = divmod(index, cols)
        x = pad + col * (tile_w + pad)
        y = pad + row * (tile_h + label_h + pad)
        with Image.open(path) as img:
            sheet.paste(img.convert("RGB").resize((tile_w, tile_h)), (x, y))
        draw.text((x + 4, y + tile_h + 6), label, fill=(220, 220, 220), font=font)

    if out_path.suffix.lower() in {".jpg", ".jpeg"}:
        sheet.convert("RGB").save(out_path, quality=82, optimize=True)
    else:
        sheet.save(out_path)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--only", action="append", default=None, help="capture just these routes")
    parser.add_argument("--settle", type=float, default=2.2, help="seconds to wait per screen")
    parser.add_argument(
        "--out",
        type=Path,
        default=Path(__file__).resolve().parent.parent / "docs" / "ui-shots",
    )
    args = parser.parse_args()

    if not Path(ADB).exists():
        print(f"adb not found at {ADB}", file=sys.stderr)
        return 1

    out_dir: Path = args.out
    out_dir.mkdir(parents=True, exist_ok=True)

    wanted = [(r, label) for r, label in ROUTES if not args.only or r in args.only]
    captured: list[tuple[str, Path]] = []
    for route, label in wanted:
        path = capture(route, out_dir, args.settle)
        size = path.stat().st_size if path.exists() else 0
        print(f"{route:22} {size // 1024:5d} KB  {label}")
        if size > 0:
            captured.append((label, path))

    sheet = out_dir / "contact-sheet.jpg"
    contact_sheet(captured, sheet)
    print(f"\ncontact sheet: {sheet}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
