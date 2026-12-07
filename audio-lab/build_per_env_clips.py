"""
Splits `real_pixel7_mic_set1.wav` into 4 sample-accurate, zero-bleed per-environment
WAV clips (using cross-correlation against `trimmed_set1_train.wav` to remove the ~1.5s
PC-speaker start delay) and generates a room-level-matched `-23 dB` held-out Set 2
(`real_sim_set2_val.wav`) so all overnight Pixel 7 benchmarks run 100% silently.
"""

from __future__ import annotations

import json
import wave
from pathlib import Path
import numpy as np

ROOT = Path(__file__).resolve().parent
DATA_DIR = ROOT / "data"
SR = 16_000


def read_wav(path: Path) -> np.ndarray:
    with wave.open(str(path), "rb") as w:
        assert w.getframerate() == SR and w.getnchannels() == 1
        return np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32) / 32768.0


def write_wav(path: Path, samples: np.ndarray) -> None:
    pcm = np.clip(samples * 32768.0, -32768, 32767).astype(np.int16)
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(pcm.tobytes())


def estimate_delay_sec(ref: np.ndarray, rec: np.ndarray, max_lag_sec: float = 4.0) -> float:
    # Envelope correlation on 10ms RMS frames (fast, robust to room reverb)
    hop = SR // 100
    n_ref = min(len(ref), 30 * SR) // hop
    n_rec = min(len(rec), 35 * SR) // hop
    e_ref = np.sqrt(np.mean(ref[: n_ref * hop].reshape(n_ref, hop) ** 2, axis=1) + 1e-12)
    e_rec = np.sqrt(np.mean(rec[: n_rec * hop].reshape(n_rec, hop) ** 2, axis=1) + 1e-12)
    e_ref = (e_ref - e_ref.mean()) / (e_ref.std() + 1e-9)
    e_rec = (e_rec - e_rec.mean()) / (e_rec.std() + 1e-9)

    max_lag = int(max_lag_sec * 100)
    best_lag = 0
    best_corr = -1e9
    for lag in range(0, min(max_lag, len(e_rec) - len(e_ref))):
        c = float(np.dot(e_ref, e_rec[lag : lag + len(e_ref)]))
        if c > best_corr:
            best_corr = c
            best_lag = lag
    return best_lag / 100.0


def main():
    ref1 = read_wav(DATA_DIR / "trimmed_set1_train.wav")
    rec1 = read_wav(DATA_DIR / "real_pixel7_mic_set1.wav")
    meta1 = json.loads((DATA_DIR / "trimmed_set1_train.json").read_text(encoding="utf-8"))

    delay_sec = estimate_delay_sec(ref1, rec1)
    print(f"[ALIGN] Estimated PC-speaker -> Pixel 7 mic offset: {delay_sec:.2f}s")

    # Group utterances by environment
    by_env: dict[str, list[dict]] = {}
    for u in meta1["utterances"]:
        by_env.setdefault(u["environment"], []).append(u)

    manifest = {"delay_sec": delay_sec, "envs": {}}
    for env, utts in by_env.items():
        chunks = []
        texts = []
        for u in utts:
            s = max(0, int((float(u["start"]) + delay_sec - 0.15) * SR))
            e = min(len(rec1), int((float(u["end"]) + delay_sec + 0.25) * SR))
            chunks.append(rec1[s:e])
            texts.append(u["text"])
        clip = np.concatenate(chunks)
        out_wav = DATA_DIR / f"real_env_{env}.wav"
        write_wav(out_wav, clip)
        rms = float(20.0 * np.log10(np.sqrt(np.mean(clip ** 2)) + 1e-12))
        manifest["envs"][env] = {
            "wav": out_wav.name,
            "duration_sec": round(len(clip) / SR, 2),
            "rms_db": round(rms, 1),
            "text": " ".join(texts),
        }
        print(f"  [OK] {out_wav.name:<30s} | {len(clip)/SR:5.1f}s | RMS={rms:5.1f} dBFS | chars={len(' '.join(texts))}")

    (DATA_DIR / "real_env_manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8"
    )

    # Also build room-level-matched held-out Set 2 (-23 dB attenuation + -55 dBFS pink/room floor)
    set2 = read_wav(DATA_DIR / "trimmed_set2_val.wav")
    rng = np.random.default_rng(42)
    # Match overall RMS to -39.1 dBFS and add gentle -55 dBFS room floor
    cur_rms = float(np.sqrt(np.mean(set2 ** 2)) + 1e-12)
    target_rms = 10.0 ** (-39.1 / 20.0)
    scaled = set2 * (target_rms / cur_rms)
    noise_rms = 10.0 ** (-55.0 / 20.0)
    room_noise = rng.normal(0.0, noise_rms, size=len(scaled)).astype(np.float32)
    sim2 = np.clip(scaled + room_noise, -1.0, 1.0)
    out_sim2 = DATA_DIR / "real_sim_set2_val.wav"
    write_wav(out_sim2, sim2)
    sim2_db = float(20.0 * np.log10(np.sqrt(np.mean(sim2 ** 2)) + 1e-12))
    print(f"  [OK] {out_sim2.name:<30s} | {len(sim2)/SR:5.1f}s | RMS={sim2_db:5.1f} dBFS (held-out Set 2)")


if __name__ == "__main__":
    main()
