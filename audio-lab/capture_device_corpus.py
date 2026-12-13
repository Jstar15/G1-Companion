"""
Capture the device pipeline for a set of clips (the "train on the phone" step).

The trust gate failed on device because it was trained on features from the PC mirror. This captures
what the phone actually feeds Zipformer — exact 16 kHz PCM plus the per-chunk Silero prob — for a
representative mix of clean and noisy clips, so the gate can be trained on device audio.

Requires the APK with the DUMP hook installed (marker file = <external files>/audio_lab/DUMP).

Usage:
    python capture_device_corpus.py                 # default clip set
    python capture_device_corpus.py --clips set3/cafe_crowd,bt/busy_street

Output:
    logs/device_corpus/<clip-safe-name>.raw     int16 LE, 16 kHz mono
    logs/device_corpus/<clip-safe-name>.txt     reference text
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
import wave
from pathlib import Path

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))

DATA_DIR = ROOT / "data"
OUT_DIR = ROOT / "logs" / "device_corpus"
OUT_DIR.mkdir(parents=True, exist_ok=True)

ADB = str(Path.home() / "AppData/Local/Android/Sdk/platform-tools/adb.exe")
DEVICE_DIR = "/sdcard/Android/data/com.jstar.g1companion/files/audio_lab"

# Mix of clean and noisy, spread across suites.
DEFAULT_CLIPS = [
    "heavy-dialogue/heavy_thai_news_anchor",
    "set3/cafe_crowd",
    "set5/set5_overlapping_restaurant",
    "bt/busy_street",
    "set4-fresh/cafe_music",
    "hard/hard_cafe_goodhaus",
    "short/m24",
    "ladder/m12",
]


def safe(name: str) -> str:
    return name.replace("/", "__")


def adb(*args: str) -> None:
    subprocess.run([ADB, *args], check=False, capture_output=True, text=True, encoding="utf-8", errors="replace")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--clips", default=",".join(DEFAULT_CLIPS))
    ap.add_argument("--force", action="store_true")
    args = ap.parse_args()

    import full_suite as fs

    clips = {c["name"]: c for c in fs.build_clips("full")}
    wanted = [c.strip() for c in args.clips.split(",") if c.strip()]

    for name in wanted:
        clip = clips.get(name)
        if clip is None:
            print(f"[SKIP] unknown clip {name}")
            continue
        stem = Path(clip["wav"]).with_suffix("").name
        out_raw = OUT_DIR / f"{safe(name)}.raw"
        if out_raw.exists() and not args.force:
            print(f"[CACHED] {name}")
            continue

        # meta json: one utterance spanning the clip
        with wave.open(str(DATA_DIR / clip["wav"]), "rb") as w:
            dur = w.getnframes() / w.getframerate()
        meta_name = f"{stem}.json"
        (DATA_DIR / meta_name).write_text(
            json.dumps(
                {"source": name, "utterances": [{"text": clip["text"], "start": 0.0, "end": round(dur, 2)}]},
                ensure_ascii=False,
            ),
            encoding="utf-8",
        )

        adb("shell", f"rm -f {DEVICE_DIR}/zipformer_in_16k.raw {DEVICE_DIR}/zipformer_probs.csv")
        adb("shell", f"touch {DEVICE_DIR}/DUMP")
        print(f"[RUN] {name} ({dur:.1f}s) ...", flush=True)
        r = subprocess.run(
            [sys.executable, "run_phone_benchmark.py", "--set", "set1", "--wav", clip["wav"],
             "--meta", meta_name, "--modes", "zipformer_onnx", "--run-id", f"cap-{safe(name)}"],
            cwd=ROOT, capture_output=True, text=True, encoding="utf-8", errors="replace",
        )
        adb("shell", f"rm {DEVICE_DIR}/DUMP")
        adb("pull", f"{DEVICE_DIR}/zipformer_in_16k.raw", str(out_raw))
        if not out_raw.exists():
            print(f"[FAIL] {name}: no dump (run id cap-{safe(name)})")
            print(r.stdout[-300:])
            continue
        (OUT_DIR / f"{safe(name)}.txt").write_text(clip["text"], encoding="utf-8")
        size = out_raw.stat().st_size
        print(f"[OK] {name} -> {out_raw.name} ({size/2/16000:.1f}s)")

    print(f"\n{len(list(OUT_DIR.glob('*.raw')))} captures in {OUT_DIR}")


if __name__ == "__main__":
    main()
