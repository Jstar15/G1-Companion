"""
Decoder sweep — beam width and blank penalty.

The champion has run `modified_beam_search, max_active_paths=4, blank_penalty=0.5` since before the
scorer was device-accurate, and neither value has ever been tested against the 47-clip benchmark.
Both directly trade deletions against insertions, so they are worth more on this corpus than another
front-end tweak.

Scored on the fast tier only (10 clips) to keep the sweep to minutes; the winner then goes to the
full suite.

Usage:
    python sweep_decoder.py
    python sweep_decoder.py --tier full --jobs 4      # parallel, slower
"""

from __future__ import annotations

import argparse
import itertools
import json
import sys
import time
from concurrent.futures import ProcessPoolExecutor, as_completed
from pathlib import Path

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))
OUT = ROOT / "logs" / "decoder_sweep"
OUT.mkdir(parents=True, exist_ok=True)

_ENG = None
_CLIPS = None


def _init(paths: int, blank: float, quantize: bool, clips: list[dict]) -> None:
    global _ENG, _CLIPS
    from suite_engine import SuiteEngine

    _ENG = SuiteEngine(quantize_df=quantize, segment=True, device_filters=False,
                       max_active_paths=paths, blank_penalty=blank)
    _CLIPS = clips


def _run_one(clip: dict) -> dict:
    from pathlib import Path as P

    r = _ENG.score(clip, P("models/adaptive_audio_policy_v3.onnx").resolve(), mode="candidate")
    return {"clip": clip["name"], "acc": r["candidate"]["acc"],
            "S": r["candidate"]["S"], "D": r["candidate"]["D"], "I": r["candidate"]["I"]}


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--tier", choices=["fast", "full"], default="fast")
    ap.add_argument("--jobs", type=int, default=4)
    ap.add_argument("--paths", default="2,4,8")
    ap.add_argument("--blank", default="0.0,0.5,1.0")
    args = ap.parse_args()

    import full_suite as fs

    clips = fs.build_clips(args.tier)
    combos = list(itertools.product(
        [int(x) for x in args.paths.split(",")], [float(x) for x in args.blank.split(",")]
    ))
    print(f"[SWEEP] {len(combos)} combos x {len(clips)} clips on {args.jobs} workers\n")
    print(f"{'paths':>5s} {'blank':>6s} {'mean':>7s} {'S':>5s} {'D':>5s} {'I':>5s} {'secs':>5s}")

    rows = []
    for paths, blank in combos:
        t0 = time.time()
        with ProcessPoolExecutor(
            max_workers=args.jobs, initializer=_init, initargs=(paths, blank, True, clips)
        ) as pool:
            res = [f.result() for f in [pool.submit(_run_one, c) for c in clips]]
        mean = sum(r["acc"] for r in res) / len(res)
        S = sum(r["S"] for r in res); D = sum(r["D"] for r in res); I = sum(r["I"] for r in res)
        rows.append({"paths": paths, "blank": blank, "mean": round(mean, 2),
                     "S": S, "D": D, "I": I, "clips": res})
        print(f"{paths:5d} {blank:6.1f} {mean:7.2f} {S:5d} {D:5d} {I:5d} {time.time()-t0:5.0f}")

    best = max(rows, key=lambda r: r["mean"])
    print(f"\n[BEST] paths={best['paths']} blank={best['blank']} mean={best['mean']:.2f}%")
    (OUT / f"sweep_{args.tier}.json").write_text(json.dumps(rows, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"[OUT] {OUT / f'sweep_{args.tier}.json'}")


if __name__ == "__main__":
    main()
