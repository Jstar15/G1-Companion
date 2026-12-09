"""
L1 — solver labels: measure the optimal knob vector per clip instead of hand-authoring it.

Today `train_v3_multiknob_policy.py` supervises the policy with a human-written regime table
("cafe -> dereverb 0.80"). That is an opinion. This script measures it: for each clip, run a small
grid of device-legal knob combinations through the real decode path and keep the ones that actually
score best.

Grid is the device's own quantised bands (see `kotlin_quantize`), so every combination is one the
phone can actually produce — no point labelling values the app will never apply.

Labels: top-k mean of the near-optimal set, weighted by CER. Never argmax — CER is a step function of
the decoder's discrete output, and dozens of combinations tie at the same integer error count.

Usage:
    python solve_knob_labels.py                 # all clips, cache-aware
    python solve_knob_labels.py --jobs 4        # parallel (each worker loads Zipformer ~150 MB)
    python solve_knob_labels.py --limit 5

Outputs:
    logs/knob_solver/results_<label>.jsonl     every (clip, knobs, score) measured — cache, append-only
    logs/knob_solver/labels_<label>.jsonl      one row per clip: per-knob optimum + top-k set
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

DATA_DIR = ROOT / "data"
OUT_DIR = ROOT / "logs" / "knob_solver"
OUT_DIR.mkdir(parents=True, exist_ok=True)

# Device-legal bands only, now including the full-suppression end (0.6 / 1.0): measured +21.1 on
# hard_cafe_voodoo and +27.7 on heavy_thai_street_khaosan, at the cost of -12..-22 elsewhere.
DF = (0.0, 0.24, 0.36, 0.6, 1.0)
DR = (0.45, 0.80)
EQ = (0.0, 0.55)

_ENG = None


def _init_worker(threads: int) -> None:
    global _ENG
    from suite_engine import SuiteEngine

    _ENG = SuiteEngine(num_threads=threads, quantize_df=True, segment=True, device_filters=False)


def _score(item: tuple[dict, dict]) -> dict:
    clip, knobs = item
    r = _ENG.score_with_knobs(clip, knobs)
    return {
        "clip": clip["name"],
        "suite": clip["suite"],
        "df": knobs["df"],
        "dr": knobs["dr"],
        "eq": knobs["eq"],
        "acc": round(r["acc"], 2),
        "S": r["S"],
        "D": r["D"],
        "I": r["I"],
        "ref": r["ref_len"],
    }


def key_of(row: dict) -> str:
    return f"{row['clip']}|{row['df']:.2f}|{row['dr']:.2f}|{row['eq']:.2f}"


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--label", default="v1")
    ap.add_argument("--jobs", type=int, default=1)
    ap.add_argument("--threads", type=int, default=2)
    ap.add_argument("--limit", type=int, default=None)
    ap.add_argument("--top-k", type=int, default=3)
    args = ap.parse_args()

    import full_suite as fs

    clips = fs.build_clips("full")
    if args.limit:
        clips = clips[: args.limit]

    results_path = OUT_DIR / f"results_{args.label}.jsonl"
    done = set()
    if results_path.exists():
        for line in results_path.read_text(encoding="utf-8").splitlines():
            if line.strip():
                done.add(key_of(json.loads(line)))
    print(f"[SOLVER] {len(clips)} clips, {len(DF) * len(DR) * len(EQ)} combos each, {len(done)} cached")

    todo = []
    for clip in clips:
        for df, dr, eq in itertools.product(DF, DR, EQ):
            knobs = {"df": df, "dr": dr, "eq": eq, "hp": 1.0, "tgt_db": -16.0}
            if key_of({"clip": clip["name"], **knobs}) in done:
                continue
            todo.append((clip, knobs))
    print(f"[SOLVER] {len(todo)} evaluations to run")

    t0 = time.time()
    rows = []
    with results_path.open("a", encoding="utf-8") as out:
        if args.jobs > 1:
            with ProcessPoolExecutor(
                max_workers=args.jobs, initializer=_init_worker, initargs=(args.threads,)
            ) as pool:
                futures = [pool.submit(_score, item) for item in todo]
                for i, fut in enumerate(as_completed(futures), 1):
                    row = fut.result()
                    rows.append(row)
                    out.write(json.dumps(row, ensure_ascii=False) + "\n")
                    out.flush()
                    if i % 25 == 0:
                        print(f"  [{i}/{len(todo)}] {row['clip']:<30s} acc {row['acc']:5.1f}", flush=True)
        else:
            _init_worker(args.threads)
            for i, item in enumerate(todo, 1):
                row = _score(item)
                rows.append(row)
                out.write(json.dumps(row, ensure_ascii=False) + "\n")
                out.flush()
                if i % 10 == 0:
                    print(f"  [{i}/{len(todo)}] {row['clip']:<30s} acc {row['acc']:5.1f}", flush=True)

    # Rebuild the full table from cache + this run, then pick per-clip optima.
    all_rows = [json.loads(l) for l in results_path.read_text(encoding="utf-8").splitlines() if l.strip()]
    by_clip: dict[str, list[dict]] = {}
    for r in all_rows:
        by_clip.setdefault(r["clip"], []).append(r)

    labels_path = OUT_DIR / f"labels_{args.label}.jsonl"
    n = 0
    with labels_path.open("w", encoding="utf-8") as f:
        for clip, rows_c in by_clip.items():
            rows_c.sort(key=lambda r: -r["acc"])
            best = rows_c[0]["acc"]
            near = [r for r in rows_c if best - r["acc"] <= 1.0][: args.top_k]
            # top-k mean over the near-optimal set; ties break toward less processing (sorted last)
            mean = {
                k: sum(r[k] for r in near) / len(near) for k in ("df", "dr", "eq")
            }
            rec = {
                "clip": clip,
                "best_acc": best,
                "n_measured": len(rows_c),
                "distinct_optima": len({(r["df"], r["dr"], r["eq"]) for r in near}),
                "label_df": round(mean["df"], 3),
                "label_dr": round(mean["dr"], 3),
                "label_eq": round(mean["eq"], 3),
                "top": [{"df": r["df"], "dr": r["dr"], "eq": r["eq"], "acc": r["acc"]} for r in near],
            }
            f.write(json.dumps(rec, ensure_ascii=False) + "\n")
            n += 1

    spread = sum(1 for c in by_clip.values() if max(r["acc"] for r in c) - min(r["acc"] for r in c) > 2.0)
    print(f"\n[SOLVER] {n} clips labelled in {time.time() - t0:.0f}s; {spread} clips show >2 points of knob spread")
    print(f"[OUT] {labels_path}")


if __name__ == "__main__":
    main()
