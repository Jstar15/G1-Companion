"""
Segmentation sweep — hangover, VAD threshold, pre-roll.

The gate experiment showed boundary decisions are worth +/-20 points on individual clips, yet the
segmenter has never been grid-searched end-to-end on the clean benchmark. These three constants are
shared with the device, so a win here is a device change.

Scored on the fast tier (~70 s per combo) before promoting a winner to the full suite.

Usage:
    python sweep_segmentation.py
    python sweep_segmentation.py --hangovers 250,350,550 --thresholds 0.35,0.45,0.55
"""

from __future__ import annotations

import argparse
import itertools
import json
import sys
import time
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))
OUT = ROOT / "logs" / "seg_sweep"
OUT.mkdir(parents=True, exist_ok=True)

_ENG = None


def _init(hang: int, thr: float, preroll: int, quantize: bool) -> None:
    global _ENG
    from suite_engine import SuiteEngine

    _ENG = SuiteEngine(quantize_df=quantize, segment=True, device_filters=False,
                       hangover_ms=hang, vad_threshold=thr, pre_roll_ms=preroll)


def _one(clip: dict) -> dict:
    from pathlib import Path as P

    r = _ENG.score(clip, P("models/adaptive_audio_policy_v3.onnx").resolve(), mode="candidate")
    return {"clip": clip["name"], "acc": r["candidate"]["acc"],
            "D": r["candidate"]["D"], "I": r["candidate"]["I"]}


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--tier", choices=["fast", "full"], default="fast")
    ap.add_argument("--jobs", type=int, default=4)
    ap.add_argument("--hangovers", default="250,350,550")
    ap.add_argument("--thresholds", default="0.35,0.45,0.55")
    args = ap.parse_args()

    import full_suite as fs

    clips = fs.build_clips(args.tier)
    hangs = [int(x) for x in args.hangovers.split(",")]
    thrs = [float(x) for x in args.thresholds.split(",")]
    print(f"[SEG] {len(hangs)*len(thrs)} combos x {len(clips)} clips\n")
    print(f"{'hang':>5s} {'thr':>5s} {'mean':>7s} {'D':>5s} {'I':>5s} {'secs':>5s}")

    rows = []
    for hang, thr in itertools.product(hangs, thrs):
        t0 = time.time()
        with ProcessPoolExecutor(max_workers=args.jobs, initializer=_init,
                                 initargs=(hang, thr, 250, True)) as pool:
            res = [f.result() for f in [pool.submit(_one, c) for c in clips]]
        mean = sum(r["acc"] for r in res) / len(res)
        rows.append({"hangover_ms": hang, "vad_threshold": thr, "mean": round(mean, 2),
                     "D": sum(r["D"] for r in res), "I": sum(r["I"] for r in res), "clips": res})
        print(f"{hang:5d} {thr:5.2f} {mean:7.2f} {sum(r['D'] for r in res):5d} "
              f"{sum(r['I'] for r in res):5d} {time.time()-t0:5.0f}")

    best = max(rows, key=lambda r: r["mean"])
    print(f"\n[BEST] hangover={best['hangover_ms']}ms threshold={best['vad_threshold']} mean={best['mean']:.2f}%")
    (OUT / f"seg_{args.tier}.json").write_text(json.dumps(rows, ensure_ascii=False, indent=2), encoding="utf-8")


if __name__ == "__main__":
    main()
