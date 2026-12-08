"""
Endpointing diagnostics: why does a clip lose characters?

Classifies every candidate segment from the bit-exact Kotlin segmenter mirror into:
  - DROPPED_SHORT  (len < min_utt_samples)
  - DROPPED_QUIET  (rms < min_utt_rms, i.e. segment never reaches the decoder)
  - DROPPED_HALLU  (rms < HALLUCINATION_GUARD_MIN_RMS, the device-side guard)
  - DECODED        (actually transcribed)

This separates the three hypotheses that all look like "deletions" in a CER report:
audio never contained speech / the segmenter never opened / the decoder refused.

Usage:
    python audio-lab/diag_endpointing.py --env cafe_crowd --hangovers 250 350 550 700
    python audio-lab/diag_endpointing.py --manifest set3_env_manifest.json --env cafe_crowd --verbose
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))

import pc_sweep_zipformer as ps  # noqa: E402
from run_phone_benchmark import edit_ops, norm_thai  # noqa: E402

DATA_DIR = ROOT / "data"

# Mirrors SherpaZipformerThaiTranscriber.kt
KOTLIN_MIN_UTT_RMS = 0.004          # :48  ~-48 dBFS hard segment floor
KOTLIN_HALLUCINATION_RMS = 0.025    # :54  ~-32 dBFS post-AGC decode guard


def rms_db(x: np.ndarray) -> float:
    r = float(np.sqrt(np.mean(x.astype(np.float64) ** 2))) if len(x) else 0.0
    return 20.0 * np.log10(max(r, 1e-10))


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--manifest", default="set3_env_manifest.json")
    ap.add_argument("--env", default="cafe_crowd")
    ap.add_argument("--hangovers", nargs="+", type=int, default=[350])
    ap.add_argument("--min-utt-rms", type=float, default=KOTLIN_MIN_UTT_RMS)
    ap.add_argument("--verbose", action="store_true")
    args = ap.parse_args()

    manifest = json.loads((DATA_DIR / args.manifest).read_text(encoding="utf-8"))
    envs = manifest["envs"]
    if args.env not in envs:
        raise SystemExit(f"unknown env {args.env}; have {sorted(envs)}")
    info = envs[args.env]
    audio = ps.load_wav_16k(DATA_DIR / info["wav"])
    gold = info.get("text", "")
    vad = ps.SileroVadMirror(ps.SILERO_VAD_PATH)
    rec = ps.build_recognizer()

    print(f"[CLIP] {args.env}  {len(audio) / ps.SR:.2f}s  ref={len(norm_thai(gold))} thai chars  rms={rms_db(audio):.2f} dBFS")
    print()
    header = f"{'hang':>5} | {'cand':>5} {'short':>6} {'quiet':>6} {'hallu':>6} {'decoded':>7} | {'cov%':>6} | {'chars':>6} | {'CER%':>6}"
    print(header)
    print("-" * len(header))

    for hang_ms in args.hangovers:
        cfg = ps.SweepConfig(
            name=f"diag_h{hang_ms}",
            hangover_samples=int(ps.SR * hang_ms / 1000),
            min_utt_samples=0,   # keep every candidate so we can classify it
            min_utt_rms=0.0,
            max_utt_samples=160_000,
        )
        cands = ps.segment_audio(audio, vad, cfg)

        dropped_short = dropped_quiet = dropped_hallu = 0
        decoded_texts: list[str] = []
        covered = 0.0
        if args.verbose:
            print(f"  -- hangover {hang_ms} ms: {len(cands)} candidates")
        for (st, en, utt) in cands:
            length_ok = len(utt) >= 7_200
            r = float(np.sqrt(np.mean(utt.astype(np.float64) ** 2)))
            rdb = rms_db(utt)
            if not length_ok:
                dropped_short += 1
                status, text = "SHORT", ""
            elif r < args.min_utt_rms:
                dropped_quiet += 1
                status, text = "QUIET", ""
            else:
                if r < KOTLIN_HALLUCINATION_RMS:
                    dropped_hallu += 1
                stream = rec.create_stream()
                stream.accept_waveform(ps.SR, utt.astype(np.float32))
                rec.decode_stream(stream)
                text = stream.result.text
                decoded_texts.append(text)
                covered += en - st
                status = "HALLU+DEC" if r < KOTLIN_HALLUCINATION_RMS else "DECODED"
            if args.verbose:
                print(f"     [{st:6.2f}..{en:6.2f}] {en - st:5.2f}s {rdb:6.2f} dBFS {status:<9} {len(norm_thai(text)):3d}ch  {text[:60]}")

        hyp = "".join(decoded_texts)
        subs, dels, ins, ref_len = edit_ops(gold, hyp)
        cer = (subs + dels + ins) / max(ref_len, 1) * 100.0
        print(
            f"{hang_ms:>5} | {len(cands):>5} {dropped_short:>6} {dropped_quiet:>6} {dropped_hallu:>6} "
            f"{len(decoded_texts):>7} | {covered / (len(audio) / ps.SR) * 100:>5.1f}% | {len(norm_thai(hyp)):>6} | {cer:>5.1f}%"
        )


if __name__ == "__main__":
    main()
