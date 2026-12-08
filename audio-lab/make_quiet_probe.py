"""
Build a quiet short-phrase probe for gain-staging (onset / re-acquisition) validation.

Set 1's utterances are 24-36 s long, so the old slow AGC ramp still reaches the target
eventually and any level defect is masked. This probe uses `set4_short_phrases` (12 phrases of
0.5-1.0 s separated by 1.5-2 s gaps) so every phrase re-triggers gain acquisition - exactly the
"quiet speaker is not picked up" real-world symptom.

It writes both the attenuated WAV and a set1-compatible metadata JSON so the existing
`run_phone_benchmark.py` harness can score Thai CER with no other changes.

Usage:
    python audio-lab/make_quiet_probe.py --level 18
    python audio-lab/make_quiet_probe.py --level 18 --env short_phrases
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path

import build_quiet_ladder as ladder

ROOT = Path(__file__).resolve().parent
DATA_DIR = ROOT / "data"

MANIFESTS = {
    "set4": "set4_fresh_manifest.json",
    "set5": "set5_extreme_manifest.json",
}


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--set", default="set4", choices=sorted(MANIFESTS))
    ap.add_argument("--env", default="short_phrases", help="Environment key inside the manifest")
    ap.add_argument("--level", type=float, default=18.0, help="Attenuation in dB (positive value)")
    args = ap.parse_args()

    manifest = json.loads((DATA_DIR / MANIFESTS[args.set]).read_text(encoding="utf-8"))
    envs = manifest["envs"]
    if args.env not in envs:
        raise SystemExit(f"unknown env '{args.env}'; available: {sorted(envs)}")
    spec = envs[args.env]
    src = DATA_DIR / spec["wav"]
    if not src.exists():
        raise SystemExit(f"missing source WAV: {src}")

    samples, sr = ladder.read_wav16(src)
    name = f"quiet_{args.env}_m{int(args.level):02d}"
    out_wav = DATA_DIR / f"{name}.wav"
    out_meta = DATA_DIR / f"{name}.json"

    rng = __import__("numpy").random.default_rng(20261208)
    ladder.write_wav16(out_wav, ladder.attenuate(samples, args.level, rng), sr)
    check, _ = ladder.read_wav16(out_wav)

    utterances = []
    for i, ph in enumerate(spec["phrases"]):
        start = float(ph["start_sec"])
        dur = float(ph["duration_sec"])
        utterances.append(
            {
                "id": f"{name}_{i:02d}",
                "environment": args.env,
                "start": round(start, 3),
                "end": round(start + dur, 3),
                "duration": round(dur, 3),
                "text": ph["text"],
            }
        )

    meta = {
        "source_manifest": MANIFESTS[args.set],
        "source_env": args.env,
        "source_wav": spec["wav"],
        "attenuation_db": -int(args.level),
        "source_rms_dbfs": spec.get("rms_db"),
        "speech_active_dbfs": round(ladder.speech_active_db(check, sr), 2),
        "rms_dbfs": round(ladder.rms_db(check), 2),
        "utterances": utterances,
    }
    out_meta.write_text(json.dumps(meta, ensure_ascii=False, indent=2), encoding="utf-8")

    print(f"[PROBE] {out_wav.name}  ({len(check) / sr:.2f}s)")
    print(f"[PROBE] speech-active p90 {meta['speech_active_dbfs']:.2f} dBFS | RMS {meta['rms_dbfs']:.2f} dBFS")
    print(f"[PROBE] {len(utterances)} utterances -> {out_meta.name}")
    print(
        "[RUN]   python audio-lab/run_phone_benchmark.py "
        f"--set set1 --wav {out_wav.name} --meta {out_meta.name} --modes raw onnx --run-id {name}"
    )


if __name__ == "__main__":
    main()
