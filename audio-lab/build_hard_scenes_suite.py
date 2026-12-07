"""
Builds `hard_scenes_manifest.json` — 4 brand-new real-world Thai drama-music &
cafe-chatter clips downloaded from YouTube, normalized to realistic BT-earbud
conversation level (-34 dBFS), and gold-transcribed with faster-whisper `small`.
"""

from __future__ import annotations

import json
import subprocess
import wave
from pathlib import Path
import numpy as np
from faster_whisper import WhisperModel

ROOT = Path(__file__).resolve().parent
DATA_DIR = ROOT / "data"
RAW_DIR = DATA_DIR / "hard_raw"
RAW_DIR.mkdir(parents=True, exist_ok=True)
SR = 16_000

CLIPS = [
    ("hard_drama_ch3",       "HVY5TyZcARA", "00:25", 30),
    ("hard_drama_scene2",    "x4N2Yc7nce8", "01:10", 30),
    ("hard_drama_scene3",    "x4N2Yc7nce8", "04:15", 30),
    ("hard_drama_matilda",   "2rxu0yZCfNc", "01:30", 30),
    ("hard_cafe_goodhaus",   "JDMYl1iXXPY", "01:20", 30),
    ("hard_cafe_bkk_vlog",   "HKJ_Ph00RBs", "02:30", 30),
    ("hard_cafe_afterrain",  "hcreDunyME4", "00:35", 30),
    ("hard_cafe_voodoo",     "t7MAlrHON30", "01:00", 30),
]


def download_clip(name: str, vid: str, start: str, dur: int) -> Path | None:
    out_wav = DATA_DIR / f"{name}.wav"
    if out_wav.exists() and out_wav.stat().st_size > 100_000:
        return out_wav
    tmp_m4a = RAW_DIR / f"{name}.m4a"
    if not tmp_m4a.exists():
        cmd = [
            "yt-dlp", "--js-runtimes", "node",
            "-f", "bestaudio[ext=m4a]/bestaudio",
            "-o", str(tmp_m4a),
            f"https://www.youtube.com/watch?v={vid}",
        ]
        res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
        if res.returncode != 0 or not tmp_m4a.exists():
            print(f"[SKIP] {name} ({vid}): download failed", flush=True)
            return None

    tmp_raw = RAW_DIR / f"{name}_raw.wav"
    subprocess.run([
        "ffmpeg", "-y", "-ss", start, "-t", str(dur),
        "-i", str(tmp_m4a), "-ac", "1", "-ar", str(SR), "-sample_fmt", "s16",
        str(tmp_raw),
    ], capture_output=True, check=True)

    # Scale to realistic -34 dBFS (matches real Bluetooth earbud mic level)
    with wave.open(str(tmp_raw), "rb") as w:
        x = np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32) / 32768.0
    rms = float(np.sqrt(np.mean(x ** 2)) + 1e-12)
    x_scaled = np.clip(x * (10.0 ** (-34.0 / 20.0) / rms), -1.0, 1.0)
    pcm = (x_scaled * 32768.0).clip(-32768, 32767).astype(np.int16)
    with wave.open(str(out_wav), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(pcm.tobytes())
    return out_wav


def main():
    model = WhisperModel("small", device="cpu", compute_type="int8")
    manifest = {"envs": {}}
    for name, vid, start, dur in CLIPS:
        wav_path = download_clip(name, vid, start, dur)
        if wav_path is None:
            continue
        # Transcribe from the full-loudness raw clip for cleanest gold reference
        raw_path = RAW_DIR / f"{name}_raw.wav"
        src_for_gold = str(raw_path if raw_path.exists() else wav_path)
        segs, _ = model.transcribe(src_for_gold, language="th", vad_filter=True)
        text = " ".join(s.text.strip() for s in segs if s.text.strip()).strip()
        thai_only_len = sum(1 for ch in text if "\u0e00" <= ch <= "\u0e7f")
        if thai_only_len < 40:
            print(f"[SKIP] {name}: too little pure Thai speech ({thai_only_len} Thai chars)", flush=True)
            continue
        manifest["envs"][name] = {
            "wav": wav_path.name,
            "duration_sec": dur,
            "rms_db": -34.0,
            "text": text,
        }
        print(f"  [OK] {name:<22s} | {dur}s | chars={len(text):3d} | {text[:60]}", flush=True)

    (DATA_DIR / "hard_scenes_manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    print(f"[OK] Saved hard_scenes_manifest.json ({len(manifest['envs'])} clips)", flush=True)


if __name__ == "__main__":
    main()
