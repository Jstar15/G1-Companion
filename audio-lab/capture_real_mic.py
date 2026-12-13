"""
One-Time Real-World Mic Capture (PC Speaker -> Pixel 7 / BT / G1 Mic).

Triggers `AudioBenchmarkRunner` on the Pixel 7 in `record_mic` mode (raw unprocessed
16 kHz mono PCM, hardware NS & AGC OFF), plays `trimmed_set1_train.wav` (or `set2`)
out of the PC speakers via Windows SoundPlayer, pulls the recorded WAV back to
`audio-lab/data/<out_name>`, and reports its real-world RMS dBFS & noise floor.

Usage:
    python audio-lab/capture_real_mic.py --set set1 --out real_pixel7_mic_set1.wav
"""

from __future__ import annotations

import argparse
import shutil
import subprocess
import sys
import time
import wave
from pathlib import Path
import numpy as np

ROOT = Path(__file__).resolve().parent
DATA_DIR = ROOT / "data"
PKG = "com.jstar.g1companion"
DEVICE_DIR = f"/sdcard/Android/data/{PKG}/files/audio_lab"

SETS = {
    "set1": "trimmed_set1_train.wav",
    "set2": "trimmed_set2_val.wav",
}


def find_adb() -> str:
    found = shutil.which("adb")
    if found:
        return found
    default_win = Path.home() / "AppData/Local/Android/Sdk/platform-tools/adb.exe"
    return str(default_win) if default_win.exists() else "adb"


ADB_BIN = find_adb()


def adb(args: list[str], device: str | None = None, check: bool = True) -> subprocess.CompletedProcess:
    cmd = [ADB_BIN] + (["-s", device] if device else []) + args
    return subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", check=check)


def wav_duration_sec(path: Path) -> float:
    with wave.open(str(path), "rb") as w:
        return w.getnframes() / float(w.getframerate())


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--set", choices=["set1", "set2"], default="set1")
    parser.add_argument("--wav", default=None, help="Optional custom WAV filename inside audio-lab/data/")
    parser.add_argument("--source", choices=["phone", "bluetooth", "glasses"], default="phone")
    parser.add_argument("--out", default="real_pixel7_mic_set1.wav")
    parser.add_argument("--device", default=None)
    args = parser.parse_args()

    src_wav = DATA_DIR / (args.wav if args.wav else SETS[args.set])
    if not src_wav.exists():
        print(f"[ERR] Missing {src_wav}", file=sys.stderr)
        sys.exit(1)

    dur = wav_duration_sec(src_wav)
    rec_sec = int(dur + 4)
    remote_wav = f"{DEVICE_DIR}/{args.out}"

    adb(["shell", "mkdir", "-p", DEVICE_DIR], device=args.device)
    adb(["shell", "rm", "-f", remote_wav], device=args.device, check=False)
    adb(["shell", "input", "keyevent", "KEYCODE_WAKEUP"], device=args.device, check=False)

    print(f"[PIXEL] Starting {rec_sec}s {args.source.upper()} mic recording -> {args.out}...", flush=True)
    adb([
        "shell", "am", "start",
        "-n", f"{PKG}/.MainActivity",
        "--es", "benchmark_wav", args.out,
        "--es", "benchmark_mode", "record_mic",
        "--es", "benchmark_source", args.source,
        "--ei", "benchmark_duration_sec", str(rec_sec),
        "--ez", "benchmark_autostart", "true",
    ], device=args.device)

    time.sleep(2.0)
    print(f"[PC SPEAKER] Playing {src_wav.name} ({dur:.1f}s)...", flush=True)
    ps_cmd = f"$p = New-Object System.Media.SoundPlayer '{src_wav}'; $p.PlaySync()"
    subprocess.run(["powershell", "-NoProfile", "-Command", ps_cmd], check=True)
    print("[PC SPEAKER] Playback finished. Waiting for Pixel to finalize RIFF header...", flush=True)
    time.sleep(5.0)

    local_out = DATA_DIR / args.out
    for _ in range(10):
        adb(["pull", remote_wav, str(local_out)], device=args.device)
        if local_out.exists() and local_out.read_bytes()[:4] == b"RIFF":
            break
        time.sleep(1.5)

    with wave.open(str(local_out), "rb") as w:
        raw = np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32) / 32768.0
    rms_db = 20.0 * np.log10(np.sqrt(np.mean(raw ** 2)) + 1e-12)
    frames = raw[: (len(raw) // 1600) * 1600].reshape(-1, 1600)
    frame_dbs = 20.0 * np.log10(np.sqrt(np.mean(frames ** 2, axis=1)) + 1e-12)
    noise_floor = float(np.percentile(frame_dbs, 15))
    speech_p90 = float(np.percentile(frame_dbs, 90))
    print(f"\n[OK] Saved {local_out} ({local_out.stat().st_size / 1e6:.2f} MB)")
    print(f"     Overall RMS : {rms_db:.1f} dBFS")
    print(f"     Noise Floor : {noise_floor:.1f} dBFS (p15)")
    print(f"     Speech Peak : {speech_p90:.1f} dBFS (p90)")
    print(f"     Est. SNR    : {speech_p90 - noise_floor:.1f} dB")


if __name__ == "__main__":
    main()
