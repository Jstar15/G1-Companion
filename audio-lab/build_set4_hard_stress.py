"""
Builds Hard Edge-Case Stress Suite (`audio-lab/data/set4_hard_stress_manifest.json`)
designed to expose genuine real-world weak points where RAW scores ~25-55%:
  1. stress_noisy_short_phrases : 12 soft 0.4-1.2s Thai phrases (-40 dBFS) INSIDE real street+cafe noise (+2 dB SNR)
  2. stress_heavy_street        : Thai speech (-38 dBFS) + loud Bangkok street (0 dB SNR) + heavy <200 Hz rumble
  3. stress_loud_cafe_chatter   : Thai speech (-38 dBFS) + loud cafe chatter + BGM (+0.5 dB SNR)
  4. stress_distant_reverb      : Distant quiet Thai speech (-49 dBFS) + strong tiled-room reverb (RT60=0.90s, wet=0.62)
  5. stress_loud_music_bar      : Thai speech (-38 dBFS) + loud bar/drama music (0 dB SNR)
"""
from __future__ import annotations

import json
import subprocess
import sys
import tempfile
from pathlib import Path

import numpy as np
from scipy.signal import butter, sosfilt

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

from build_set4_suite import (
    CORPUS,
    DATA_DIR,
    SR,
    apply_room_reverb,
    extract_clean_windows,
    loop_slice,
    read_wav,
    rms_val,
    scale_to_db,
    trim_silence,
    write_wav,
)
from run_phone_benchmark import norm_thai

NOISY_SHORT_PHRASES = [
    ("สวัสดีครับ", "th-TH-NiwatNeural"),
    ("ขอเมนูหน่อยค่ะ", "th-TH-PremwadeeNeural"),
    ("เอาอันนี้ครับ", "th-TH-NiwatNeural"),
    ("ไม่เผ็ดนะคะ", "th-TH-PremwadeeNeural"),
    ("คิดเงินด้วยครับ", "th-TH-NiwatNeural"),
    ("ห้องน้ำอยู่ไหนคะ", "th-TH-PremwadeeNeural"),
    ("เลี้ยวซ้ายครับ", "th-TH-NiwatNeural"),
    ("เดินตรงไปค่ะ", "th-TH-PremwadeeNeural"),
    ("ลงตรงนี้ครับ", "th-TH-NiwatNeural"),
    ("ขอบคุณนะคะ", "th-TH-PremwadeeNeural"),
    ("ไม่เป็นไรครับ", "th-TH-NiwatNeural"),
    ("เข้าใจแล้วค่ะ", "th-TH-PremwadeeNeural"),
]


def build_noisy_short_phrases(street: np.ndarray, cafe: np.ndarray, rng: np.random.Generator) -> dict:
    # Reuse the 12 crisp Edge-TTS short phrases already built in set4_short_phrases.wav (0 network calls, 100% exact GT)
    set4 = json.loads((DATA_DIR / "set4_fresh_manifest.json").read_text(encoding="utf-8"))
    sp_info = set4["envs"]["short_phrases"]
    clean_sp = read_wav(DATA_DIR / sp_info["wav"])
    # Re-level every individual phrase cleanly to -40 dBFS so all 12 are soft spoken phrases inside noise
    speech = np.zeros_like(clean_sp)
    for ph in sp_info["phrases"]:
        a = max(0, int((ph["start_sec"] - 0.05) * SR))
        b = min(len(clean_sp), int((ph["start_sec"] + ph["duration_sec"] + 0.05) * SR))
        speech[a:b] = scale_to_db(clean_sp[a:b], -40.0)
    n = len(speech)
    # Mix real Bangkok street + cafe chatter at combined -41.5 dBFS (+1.5 dB SNR vs active speech!)
    st = scale_to_db(loop_slice(street, n, offset=SR * 7), -44.5)
    cf = scale_to_db(loop_slice(cafe, n, offset=SR * 11), -44.5)
    mix = np.clip(speech + st + cf, -1.0, 1.0)
    wav_name = "stress_noisy_short_phrases.wav"
    write_wav(DATA_DIR / wav_name, mix)
    full_text = sp_info["text"]
    mix_db = float(20.0 * np.log10(rms_val(mix)))
    print(f"  [OK] {wav_name:<30s} | {n/SR:5.1f}s | RMS={mix_db:5.1f} dBFS | phrases={len(sp_info['phrases'])} | chars={len(norm_thai(full_text))}")
    return {
        "wav": wav_name,
        "duration_sec": round(n / SR, 2),
        "rms_db": round(mix_db, 1),
        "text": full_text,
        "phrases": sp_info["phrases"],
    }


def main():
    rng = np.random.default_rng(202699)
    corpus_manifest = json.loads((CORPUS / "corpus_manifest.json").read_text(encoding="utf-8"))
    street = read_wav(Path(corpus_manifest["noise_beds"]["street"]))
    cafe = read_wav(Path(corpus_manifest["noise_beds"]["cafe"]))
    music = read_wav(Path(corpus_manifest["noise_beds"]["music"]))

    windows = extract_clean_windows()
    sos_lp = butter(4, 200.0, btype="lowpass", fs=SR, output="sos")

    out_manifest = {"envs": {}}
    out_manifest["envs"]["stress_noisy_short_phrases"] = build_noisy_short_phrases(street, cafe, rng)

    stress_map = [
        ("stress_heavy_street", "busy_street"),
        ("stress_loud_cafe_chatter", "cafe_music"),
        ("stress_distant_reverb", "quiet_convo"),
        ("stress_loud_music_bar", "reverb_drama"),
    ]

    for env_name, src_key in stress_map:
        speech, text = windows[src_key]
        n = len(speech)
        if env_name == "stress_heavy_street":
            sp = scale_to_db(speech, -38.0)
            st = scale_to_db(loop_slice(street, n, offset=SR * 33), -38.0)  # 0 dB SNR
            rumble = scale_to_db(sosfilt(sos_lp, rng.normal(0.0, 1.0, size=n)).astype(np.float32), -39.0)
            mix = sp + st + rumble
        elif env_name == "stress_loud_cafe_chatter":
            sp = scale_to_db(speech, -38.0)
            cf = scale_to_db(loop_slice(cafe, n, offset=SR * 42), -39.0)
            mu = scale_to_db(loop_slice(music, n, offset=SR * 22), -43.0)
            mix = sp + cf + mu
        elif env_name == "stress_distant_reverb":
            rev = apply_room_reverb(speech, rt60=0.90, wet=0.62, seed=777)
            sp = scale_to_db(rev, -49.0)
            hiss = rng.normal(0.0, 10.0 ** (-60.0 / 20.0), size=n).astype(np.float32)
            mix = sp + hiss
        elif env_name == "stress_loud_music_bar":
            sp = scale_to_db(speech, -38.0)
            mu = scale_to_db(loop_slice(music, n, offset=SR * 5), -38.0)  # 0 dB SNR
            mix = sp + mu
        else:
            mix = speech

        mix = np.clip(mix, -1.0, 1.0)
        wav_name = f"{env_name}.wav"
        write_wav(DATA_DIR / wav_name, mix)
        mix_db = float(20.0 * np.log10(rms_val(mix)))
        out_manifest["envs"][env_name] = {
            "wav": wav_name,
            "duration_sec": round(n / SR, 2),
            "rms_db": round(mix_db, 1),
            "text": text,
        }
        print(f"  [OK] {wav_name:<30s} | {n/SR:5.1f}s | RMS={mix_db:5.1f} dBFS | chars={len(norm_thai(text))}")

    manifest_path = DATA_DIR / "set4_hard_stress_manifest.json"
    manifest_path.write_text(json.dumps(out_manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n[DONE] Saved {manifest_path}")


if __name__ == "__main__":
    main()
