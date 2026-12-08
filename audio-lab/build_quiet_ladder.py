"""
Build an attenuation ladder from an existing benchmark WAV (data-driven gain-staging probe).

Why: the on-device benchmark harness (`run_phone_benchmark.py` + `AudioBenchmarkRunner`)
mirrors the live `SpeechGatedGainController` chain exactly, so scaling a known-good
benchmark WAV down in level isolates *gain staging* as the only variable between runs.
Same content, same room, same transcript -> any CER delta is caused by level alone.

Usage:
    python audio-lab/build_quiet_ladder.py
    python audio-lab/build_quiet_ladder.py --source data/trimmed_set1_train.wav --name set1
    python audio-lab/build_quiet_ladder.py --levels 0 6 12 18 24 30

Outputs (into audio-lab/data/):
    quiet_<name>_m06.wav ...      16 kHz mono PCM16, exactly -6 dB etc, TPDF-dithered
    quiet_<name>_ladder.json      target dB, actual speech-active dBFS, RMS, peak
"""

from __future__ import annotations

import argparse
import json
import wave
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parent
DATA_DIR = ROOT / "data"

FRAME_MS = 100


def read_wav16(path: Path) -> tuple[np.ndarray, int]:
    with wave.open(str(path), "rb") as w:
        if w.getsampwidth() != 2:
            raise SystemExit(f"{path.name}: expected 16-bit PCM, got {w.getsampwidth() * 8}-bit")
        if w.getnchannels() != 1:
            raise SystemExit(f"{path.name}: expected mono, got {w.getnchannels()} channels")
        sr = w.getframerate()
        raw = w.readframes(w.getnframes())
    return np.frombuffer(raw, dtype="<i2").astype(np.float64) / 32768.0, sr


def write_wav16(path: Path, samples: np.ndarray, sr: int) -> None:
    pcm = np.clip(np.round(samples * 32767.0), -32768, 32767).astype("<i2")
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(sr)
        w.writeframes(pcm.tobytes())


def frame_db(samples: np.ndarray, sr: int, frame_ms: int = FRAME_MS) -> np.ndarray:
    n = max(1, int(sr * frame_ms / 1000))
    usable = (len(samples) // n) * n
    if usable == 0:
        return np.array([-90.0])
    frames = samples[:usable].reshape(-1, n)
    rms = np.sqrt(np.mean(frames ** 2, axis=1))
    with np.errstate(divide="ignore"):
        return np.clip(20.0 * np.log10(np.maximum(rms, 1e-9)), -90.0, 0.0)


def speech_active_db(samples: np.ndarray, sr: int) -> float:
    """p90 of 100 ms frame energy - the level a peak-tracking AGC actually sees on speech."""
    return float(np.percentile(frame_db(samples, sr), 90))


def rms_db(samples: np.ndarray) -> float:
    r = float(np.sqrt(np.mean(samples ** 2))) if samples.size else 0.0
    return float(np.clip(20.0 * np.log10(max(r, 1e-9)), -90.0, 0.0))


def attenuate(samples: np.ndarray, db: float, rng: np.random.Generator) -> np.ndarray:
    if db <= 0.0:
        return samples.copy()
    scaled = samples * (10.0 ** (-db / 20.0))
    # TPDF dither at 1 LSB so deep attenuation never adds correlated quantization artefacts
    # that a denoiser could mistake for signal.
    dither = (rng.random(scaled.shape) - rng.random(scaled.shape)) / 32768.0
    return np.clip(scaled + dither, -1.0, 1.0)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--source", default="data/trimmed_set1_train.wav")
    ap.add_argument("--name", default=None, help="Ladder name used in output filenames")
    ap.add_argument("--levels", nargs="+", type=float, default=[0, 6, 12, 18, 24, 30])
    ap.add_argument("--meta", default=None, help="JSON metadata the harness should score against")
    args = ap.parse_args()

    src = ROOT / args.source if not Path(args.source).is_absolute() else Path(args.source)
    if not src.exists():
        raise SystemExit(f"missing source WAV: {src}")
    name = args.name or src.stem.replace("trimmed_", "").replace("_train", "")
    meta = args.meta or "trimmed_set1_train.json"

    samples, sr = read_wav16(src)
    base_active = speech_active_db(samples, sr)
    base_rms = rms_db(samples)
    print(f"[SRC] {src.name}  {len(samples) / sr:.1f}s @ {sr} Hz")
    print(f"[SRC] speech-active p90 {base_active:6.2f} dBFS | overall RMS {base_rms:6.2f} dBFS")
    print()
    print(f"{'level':>7} | {'speech p90':>10} | {'RMS':>8} | {'peak':>7} | {'file':<26}")
    print("-" * 74)

    rng = np.random.default_rng(20261208)
    rows = []
    for db in args.levels:
        out_samples = attenuate(samples, db, rng)
        tag = f"m{int(db):02d}"
        out_path = DATA_DIR / f"quiet_{name}_{tag}.wav"
        write_wav16(out_path, out_samples, sr)
        # Re-measure from the written file so the table reflects what the phone will actually see.
        check, sr2 = read_wav16(out_path)
        row = {
            "level_db": int(db),
            "file": out_path.name,
            "speech_active_dbfs": round(speech_active_db(check, sr2), 2),
            "rms_dbfs": round(rms_db(check), 2),
            "peak_dbfs": round(float(np.clip(20.0 * np.log10(max(np.max(np.abs(check)), 1e-9)), -90, 0)), 2),
            "sample_rate": sr2,
            "meta": meta,
        }
        rows.append(row)
        print(
            f"{-int(db):>7} | {row['speech_active_dbfs']:>9.2f} | {row['rms_dbfs']:>7.2f} | "
            f"{row['peak_dbfs']:>6.2f} | {out_path.name:<26}"
        )

    manifest = DATA_DIR / f"quiet_{name}_ladder.json"
    manifest.write_text(
        json.dumps(
            {
                "source": src.name,
                "speech_active_dbfs": round(base_active, 2),
                "rms_dbfs": round(base_rms, 2),
                "meta": meta,
                "rungs": rows,
            },
            ensure_ascii=False,
            indent=2,
        ),
        encoding="utf-8",
    )
    print(f"\n[OUT] {manifest}")
    print("[TIP] G1/BT reference floors: G1 LC3 ~ -58 dBFS, BT SC mic ~ -52 dBFS, Pixel7 internal ~ -44 dBFS")


if __name__ == "__main__":
    main()
