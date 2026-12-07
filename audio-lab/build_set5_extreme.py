"""
Builds Brand-New Set 5 Extreme Suite (`audio-lab/data/set5_extreme_manifest.json`)
using 100% fresh speakers (zero overlap with Sets 1-4) and clean SRT+Zipformer cross-verified Thai GT:
  1. set5_thai_drama_bgm         : Fresh Thai speech (-38 dBFS) + loud emotional orchestral/pop drama BGM (-1.5 dB SNR) + RT60 0.45s reverb
  2. set5_overlapping_restaurant : Fresh Thai speech (-38 dBFS) + competing overlapping Thai speaker + crowded restaurant chatter (-1.5 dB SNR)
  3. set5_street_vendor_scooters : Fresh fast Thai speech (-38 dBFS) + loud Bangkok street (-1 dB SNR) + impulsive scooter/horn transient bursts
  4. set5_distant_whisper_reverb : Very soft distant Thai speech (-52 dBFS) + strong tiled-room reverb (RT60=1.0s, wet=0.68) + faint AC hum
"""
from __future__ import annotations

import json
import re
import sys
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
    loop_slice,
    read_wav,
    rms_val,
    scale_to_db,
    write_wav,
)
from eval_offline_thai_asr import build_zipformer
from run_phone_benchmark import edit_ops, norm_thai

SET5_RAW = DATA_DIR / "set5_raw"


def extract_set5_windows() -> dict[str, tuple[np.ndarray, str]]:
    def to_sec(ts: str) -> float:
        h, m, rest = ts.split(":")
        s, ms = rest.split(",")
        return int(h) * 3600 + int(m) * 60 + int(s) + int(ms) / 1000.0

    def load_cues(srt_path: Path, t_offset: float, t_end: float) -> list[tuple[float, str]]:
        raw = srt_path.read_text(encoding="utf-8", errors="replace")
        blocks = re.split(r"\r?\n\r?\n+", raw.strip())
        cues: list[tuple[float, str]] = []
        for b in blocks:
            lines = [ln.strip() for ln in b.splitlines() if ln.strip()]
            if len(lines) < 3 or "-->" not in lines[1]:
                continue
            s0 = to_sec(lines[1].split("-->")[0].strip())
            if s0 < t_offset or s0 > t_end:
                continue
            txt = re.sub(r"<[^>]+>", "", " ".join(lines[2:])).strip()
            if txt and (not cues or txt != cues[-1][1]):
                cues.append((s0 - t_offset, txt))
        return cues

    zf_transcribe, _ = build_zipformer(int8=True)
    windows: dict[str, tuple[np.ndarray, str]] = {}

    specs = [
        ("pod3.wav", "pod3_auto.th.srt", 180.0, 270.0, [("set5_thai_drama_bgm", 12.0, 35.0), ("set5_distant_whisper_reverb", 42.0, 65.0)]),
        ("pod4.wav", "pod4_auto.th.srt", 240.0, 330.0, [("set5_overlapping_restaurant", 12.0, 35.0), ("set5_street_vendor_scooters", 42.0, 65.0)]),
    ]
    for wav_name, srt_name, t0, t1, ranges in specs:
        audio = read_wav(SET5_RAW / wav_name)
        cues = load_cues(SET5_RAW / srt_name, t0, t1)
        probe_cues = [(t, tx) for t, tx in cues if 18.0 <= t <= 30.0]
        probe_txt = "".join(tx for _, tx in probe_cues)
        t_start_p = probe_cues[0][0]
        t_end_p = probe_cues[-1][0] + 2.2
        best_shift, best_agree = 8.5, -1.0
        for shift in np.arange(0.0, 12.5, 0.5):
            a = int((t_start_p + shift) * SR)
            b = int((t_end_p + shift) * SR)
            if a < 0 or b > len(audio):
                continue
            zf_t = zf_transcribe(audio[a:b], SR)
            s, d, i, n = edit_ops(probe_txt, zf_t)
            ag = max(0.0, 1.0 - (s + d + i) / max(n, 1))
            if ag > best_agree:
                best_agree, best_shift = ag, float(shift)
        print(f"  [{wav_name}] Exact SRT shift = +{best_shift:.1f}s (clean probe agree={best_agree*100:.1f}%)", flush=True)

        for env_name, w0, w1 in ranges:
            wcues = [(t, tx) for t, tx in cues if w0 <= t <= w1]
            text = " ".join(tx for _, tx in wcues)
            a = max(0, int((wcues[0][0] + best_shift - 0.25) * SR))
            b = min(len(audio), int((wcues[-1][0] + best_shift + 2.5) * SR))
            clip = audio[a:b]
            zf_t = zf_transcribe(clip, SR)
            s, d, i, n = edit_ops(text, zf_t)
            ag = max(0.0, 1.0 - (s + d + i) / max(n, 1))
            print(f"    [WIN] {env_name:<28s} ({len(clip)/SR:4.1f}s, clean Zipformer agree={ag*100:.1f}%, chars={len(norm_thai(text))})", flush=True)
            pad = np.zeros(int(0.6 * SR), dtype=np.float32)
            windows[env_name] = (np.concatenate([pad, clip, pad]), text)

    return windows


def synthesize_scooter_horns(n: int, rng: np.random.Generator) -> np.ndarray:
    """Add realistic scooter revving + brief Bangkok horn bursts."""
    out = np.zeros(n, dtype=np.float32)
    t = np.arange(n, dtype=np.float32) / SR
    # 5 impulsive horn/scooter bursts across ~24s
    for sec in [3.2, 7.8, 12.5, 16.9, 21.1]:
        s = int(sec * SR)
        dur = int(rng.uniform(0.35, 0.75) * SR)
        if s + dur >= n:
            continue
        seg_t = np.arange(dur, dtype=np.float32) / SR
        env = np.sin(np.pi * seg_t / (dur / SR)) ** 0.5
        if rng.random() < 0.5:
            # Dual-tone motorbike horn (~420 Hz + 530 Hz + harmonics)
            sig = 0.6 * np.sin(2 * np.pi * 420 * seg_t) + 0.4 * np.sin(2 * np.pi * 530 * seg_t) + 0.2 * np.sin(2 * np.pi * 840 * seg_t)
        else:
            # Scooter engine rev burst (80..260 Hz sawtooth-like buzz)
            f_inst = 90.0 + 140.0 * (seg_t / (dur / SR))
            phase = 2 * np.pi * np.cumsum(f_inst) / SR
            sig = np.sin(phase) + 0.5 * np.sin(2 * phase) + 0.3 * np.sin(3 * phase)
        out[s : s + dur] += (sig * env).astype(np.float32)
    return out


def main():
    rng = np.random.default_rng(202605)
    corpus_manifest = json.loads((CORPUS / "corpus_manifest.json").read_text(encoding="utf-8"))
    street = read_wav(Path(corpus_manifest["noise_beds"]["street"]))
    cafe = read_wav(Path(corpus_manifest["noise_beds"]["cafe"]))
    music = read_wav(Path(corpus_manifest["noise_beds"]["music"]))
    # Competing female Thai speaker from corpus for realistic restaurant voice overlap
    competing_speaker = read_wav(Path(corpus_manifest["utterances"][5]["wav"]))

    windows = extract_set5_windows()
    sos_lp = butter(4, 220.0, btype="lowpass", fs=SR, output="sos")
    sos_ac = butter(2, [60.0, 280.0], btype="bandpass", fs=SR, output="sos")

    out_manifest = {"envs": {}}
    for env_name in [
        "set5_thai_drama_bgm",
        "set5_overlapping_restaurant",
        "set5_street_vendor_scooters",
        "set5_distant_whisper_reverb",
    ]:
        speech, text = windows[env_name]
        n = len(speech)
        if env_name == "set5_thai_drama_bgm":
            rev = apply_room_reverb(speech, rt60=0.45, wet=0.35, seed=501)
            sp = scale_to_db(rev, -38.0)
            mu = scale_to_db(loop_slice(music, n, offset=SR * 15), -36.5)  # -1.5 dB SNR loud emotional BGM!
            mix = sp + mu
        elif env_name == "set5_overlapping_restaurant":
            sp = scale_to_db(speech, -38.0)
            other = scale_to_db(loop_slice(competing_speaker, n, offset=SR * 2), -41.5)  # competing Thai voice!
            cf = scale_to_db(loop_slice(cafe, n, offset=SR * 5), -39.5)
            mix = sp + other + cf
        elif env_name == "set5_street_vendor_scooters":
            sp = scale_to_db(speech, -38.0)
            st = scale_to_db(loop_slice(street, n, offset=SR * 20), -37.5)
            rumble = scale_to_db(sosfilt(sos_lp, rng.normal(0.0, 1.0, size=n)).astype(np.float32), -40.0)
            horns = scale_to_db(synthesize_scooter_horns(n, rng), -36.0)
            mix = sp + st + rumble + horns
        elif env_name == "set5_distant_whisper_reverb":
            rev = apply_room_reverb(speech, rt60=1.00, wet=0.68, seed=504)
            sp = scale_to_db(rev, -52.0)  # Very soft -52 dBFS distant speech!
            ac = scale_to_db(sosfilt(sos_ac, rng.normal(0.0, 1.0, size=n)).astype(np.float32), -61.0)
            mix = sp + ac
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

    manifest_path = DATA_DIR / "set5_extreme_manifest.json"
    manifest_path.write_text(json.dumps(out_manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n[DONE] Saved {manifest_path}")


if __name__ == "__main__":
    main()
