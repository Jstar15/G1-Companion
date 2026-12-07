"""
Builds `Set 3` (`set3_env_manifest.json`) — 4 brand-new dense Thai test environments
at realistic Pixel 7 real-mic loudness (~-39..-44 dBFS) so we can measure exact
zero-bleed per-category Accuracy % across:
  1. distant_soft    (-44 dBFS soft speaker + room noise floor)
  2. music_dialogue  (dense Thai speech over real music bed at +3 dB SNR, -38 dBFS)
  3. cafe_crowd      (dense Thai speech over real cafe chatter at +4 dB SNR, -38 dBFS)
  4. transit_rumble  (dense Thai speech over Bangkok street + <220 Hz cabin rumble, -39 dBFS)
"""

from __future__ import annotations

import json
import wave
from pathlib import Path
import numpy as np
from scipy.signal import butter, sosfilt

ROOT = Path(__file__).resolve().parent
DATA_DIR = ROOT / "data"
CORPUS = DATA_DIR / "corpus"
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


def rms_val(x: np.ndarray) -> float:
    return float(np.sqrt(np.mean(x ** 2)) + 1e-12)


def scale_to_db(x: np.ndarray, target_db: float) -> np.ndarray:
    return x * (10.0 ** (target_db / 20.0) / rms_val(x))


def loop_slice(bed: np.ndarray, length: int, offset: int = 0) -> np.ndarray:
    start = offset % max(len(bed), 1)
    tiled = np.tile(np.roll(bed, -start), (length // max(len(bed), 1)) + 2)
    return tiled[:length].astype(np.float32)


def concat_utts(utts: list[dict], pad_sec: float = 0.6) -> tuple[np.ndarray, str]:
    pad = np.zeros(int(pad_sec * SR), dtype=np.float32)
    parts = [pad]
    texts = []
    for u in utts:
        parts.append(read_wav(Path(u["wav"])))
        parts.append(pad)
        texts.append(u["text"])
    return np.concatenate(parts), " ".join(texts)


def main():
    manifest = json.loads((CORPUS / "corpus_manifest.json").read_text(encoding="utf-8"))
    utts = manifest["utterances"]
    street = read_wav(Path(manifest["noise_beds"]["street"]))
    cafe = read_wav(Path(manifest["noise_beds"]["cafe"]))
    music = read_wav(Path(manifest["noise_beds"]["music"]))
    rng = np.random.default_rng(2026)

    # 4 disjoint groups of clean Thai utterances
    groups = {
        "distant_soft": utts[0:3],      # sp2_male_sec_00..02 (~19s)
        "music_dialogue": utts[3:6],    # sp2_male_sec_03..04 + sp3_fem_bestie_00 (~19s)
        "cafe_crowd": utts[6:9],        # sp3_fem_bestie_01 + sp4_mixed_woody_00..01 (~26s)
        "transit_rumble": utts[10:14],  # sp4_mixed_woody_03..06 (~24s)
    }

    out_manifest = {"envs": {}}
    sos_lp = butter(4, 220.0, btype="lowpass", fs=SR, output="sos")

    for env_name, group in groups.items():
        speech, text = concat_utts(group)
        n = len(speech)
        if env_name == "distant_soft":
            sp = scale_to_db(speech, -44.0)
            noise = rng.normal(0.0, 10.0 ** (-56.0 / 20.0), size=n).astype(np.float32)
            mix = sp + noise
        elif env_name == "music_dialogue":
            sp = scale_to_db(speech, -38.0)
            bed = scale_to_db(loop_slice(music, n, offset=SR * 25), -41.0)  # +3 dB SNR
            mix = sp + bed
        elif env_name == "cafe_crowd":
            sp = scale_to_db(speech, -38.0)
            bed = scale_to_db(loop_slice(cafe, n, offset=SR * 30), -42.0)  # +4 dB SNR
            mix = sp + bed
        elif env_name == "transit_rumble":
            sp = scale_to_db(speech, -39.0)
            st = scale_to_db(loop_slice(street, n, offset=SR * 40), -44.0)
            rumble_raw = sosfilt(sos_lp, rng.normal(0.0, 1.0, size=n)).astype(np.float32)
            rumble = scale_to_db(rumble_raw, -41.0)  # strong <220Hz cabin rumble
            mix = sp + st + rumble
        else:
            mix = speech

        mix = np.clip(mix, -1.0, 1.0)
        wav_name = f"set3_{env_name}.wav"
        write_wav(DATA_DIR / wav_name, mix)
        mix_db = float(20.0 * np.log10(rms_val(mix)))
        out_manifest["envs"][env_name] = {
            "wav": wav_name,
            "duration_sec": round(n / SR, 2),
            "rms_db": round(mix_db, 1),
            "text": text,
        }
        print(f"  [OK] {wav_name:<26s} | {n/SR:5.1f}s | RMS={mix_db:5.1f} dBFS | chars={len(text)}")

    (DATA_DIR / "set3_env_manifest.json").write_text(
        json.dumps(out_manifest, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    print("[OK] Wrote audio-lab/data/set3_env_manifest.json")


if __name__ == "__main__":
    main()
