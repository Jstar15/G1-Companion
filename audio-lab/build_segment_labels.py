"""
Segment-level labels for the utterance trust gate (E10).

Every decode the device makes is a *segment*. Some segments are the speaker we care about; others are
café music, a background vlog, or a neighbouring table — and the decoder renders those as perfectly
plausible Thai. Measured 2026-12-08: five clips score 0.00% for both the hand rules and the net, with
100+ insertions and zero deletions. Silero confidence is 1.00 on those segments and their energy is
identical to the real speech, so no VAD or energy rule can separate them.

This script produces the supervised dataset for whatever comes next (a 9th ONNX head, or a standalone
4 KB classifier): one row per segment, with acoustic features and a label derived from whether the
segment's transcript actually matches the reference text.

Label: `useful = 1` when at least USEFUL_OVERLAP of the decoded 4-grams appear in the normalised
reference. That is a precision measure — "how much of what this segment said is real" — which is
exactly the decision the gate has to make. It is deliberately independent of the audio policy, so the
labels stay valid when the policy changes: DSP uses the fixed v3.7 anchor knobs.

Usage:
    python build_segment_labels.py                      # all manifest suites
    python build_segment_labels.py --limit 5
    python build_segment_labels.py --suite hard,set3

Output:
    logs/segments/segments_<label>.jsonl     one row per segment
    logs/segments/summary_<label>.json       counts, per-clip table, per-feature AUC
"""

from __future__ import annotations

import argparse
import json
import sys
import time
from pathlib import Path

import numpy as np
from scipy import signal

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))

DATA_DIR = ROOT / "data"
OUT_DIR = ROOT / "logs" / "segments"
OUT_DIR.mkdir(parents=True, exist_ok=True)

USEFUL_OVERLAP = 0.10  # fraction of decoded 4-grams found in the reference


def norm_thai(s: str) -> str:
    from run_phone_benchmark import norm_thai as _n

    return _n(s)


def overlap(hyp: str, ref: str) -> float:
    h = norm_thai(hyp)
    if not h:
        return 0.0
    grams = [h[i : i + 4] for i in range(max(1, len(h) - 3))]
    if not grams:
        return 0.0
    return sum(1 for g in grams if g in ref) / len(grams)


def feat_row(utt: np.ndarray, dur: float, silero_probs: np.ndarray) -> dict:
    x = utt.astype(np.float64)
    rms = float(np.sqrt(np.mean(x**2))) + 1e-12
    peak = float(np.max(np.abs(x))) + 1e-12
    zcr = float(np.mean(np.abs(np.diff(np.sign(x)))) / 2.0) if len(x) > 1 else 0.0
    f, P = signal.welch(x, fs=16000, nperseg=min(1024, len(x)))
    tot = float(P.sum()) + 1e-18
    low = float(P[f < 300].sum() / tot)
    sp = float(P[(f >= 300) & (f <= 3400)].sum() / tot)
    hi = float(P[f > 3400].sum() / tot)
    flat = float(np.exp(np.mean(np.log(P + 1e-18))) / (np.mean(P) + 1e-18))
    probs = silero_probs if len(silero_probs) else np.zeros(1, dtype=np.float32)
    return {
        "dur_s": round(dur, 2),
        "rms_db": round(float(20 * np.log10(rms)), 2),
        "crest_db": round(float(20 * np.log10(peak / rms)), 2),
        "zcr": round(zcr, 4),
        "low_ratio": round(low, 4),
        "speech_ratio": round(sp, 4),
        "high_ratio": round(hi, 4),
        "flatness": round(flat, 5),
        "silero_peak": round(float(np.max(probs)), 3),
        "silero_mean": round(float(np.mean(probs)), 3),
        "silero_active_ms": int(sum(1 for p in probs if p >= 0.45)) * 100,
    }


def auc(pos: np.ndarray, neg: np.ndarray) -> float:
    """Rank-based AUC of a single feature; 0.5 = no separation."""
    if len(pos) == 0 or len(neg) == 0:
        return float("nan")
    allv = np.concatenate([pos, neg])
    order = allv.argsort()
    ranks = np.empty_like(order, dtype=np.float64)
    ranks[order] = np.arange(1, len(allv) + 1)
    rp = ranks[: len(pos)].sum()
    return float((rp - len(pos) * (len(pos) + 1) / 2) / (len(pos) * len(neg)))


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--label", default="v1")
    ap.add_argument("--limit", type=int, default=None)
    ap.add_argument("--suite", default=None, help="Comma list of suite prefixes to include")
    args = ap.parse_args()

    import full_suite as fs
    from suite_engine import ANCHOR_KNOBS, SuiteEngine
    from eval_offline_thai_asr import load_audio_16k

    # No quantisation / filters needed: labels come from the fixed anchor DSP.
    eng = SuiteEngine(quantize_df=False, segment=True, device_filters=False)
    clips = fs.build_clips("full")
    if args.suite:
        keep = tuple(s.strip() for s in args.suite.split(","))
        clips = [c for c in clips if c["suite"] in keep]
    if args.limit:
        clips = clips[: args.limit]

    out_path = OUT_DIR / f"segments_{args.label}.jsonl"
    rows: list[dict] = []
    per_clip: list[dict] = []
    t0 = time.time()

    with out_path.open("w", encoding="utf-8") as f:
        for i, c in enumerate(clips, 1):
            raw, _ = load_audio_16k(DATA_DIR / c["wav"])
            raw48 = signal.resample_poly(raw, 3, 1).astype(np.float32)
            post = eng._pipeline(raw, raw48, ANCHOR_KNOBS, cache_key=f"{c['name']}:labels")
            ref = norm_thai(c["text"])
            segs = eng._segment(post)
            n_use = 0
            for (st, en, utt) in segs:
                try:
                    txt, lp = eng._decode(utt)
                except Exception:
                    continue
                ovl = overlap(txt, ref)
                useful = int(ovl >= USEFUL_OVERLAP)
                n_use += useful
                probs = eng._vad().probs_100ms(utt)
                row = {
                    "clip": c["name"],
                    "suite": c["suite"],
                    "t0": round(float(st), 2),
                    "overlap": round(float(ovl), 3),
                    "useful": useful,
                    "text": txt[:80],
                    "prior": list(c["prior"]),
                    "logprob": round(float(lp), 4),
                    **feat_row(utt, en - st, probs),
                }
                rows.append(row)
                f.write(json.dumps(row, ensure_ascii=False) + "\n")
            per_clip.append({"clip": c["name"], "segs": len(segs), "useful": n_use})
            print(f"  [{i:2d}/{len(clips)}] {c['name']:<34s} segs={len(segs):2d} useful={n_use:2d}", flush=True)

    # Per-feature separation
    feats = ["dur_s", "rms_db", "crest_db", "zcr", "low_ratio", "speech_ratio", "high_ratio",
             "flatness", "silero_peak", "silero_mean", "silero_active_ms"]
    pos = [r for r in rows if r["useful"] == 1]
    neg = [r for r in rows if r["useful"] == 0]
    aucs = {}
    for f in feats:
        p = np.array([r[f] for r in pos], dtype=float)
        n = np.array([r[f] for r in neg], dtype=float)
        a = auc(p, n)
        aucs[f] = round(max(a, 1 - a), 3)  # direction-free separability

    summary = {
        "label": args.label,
        "clips": len(clips),
        "segments": len(rows),
        "useful": len(pos),
        "hallucinated": len(neg),
        "elapsed_sec": round(time.time() - t0, 1),
        "auc_by_feature": aucs,
        "per_clip": per_clip,
    }
    (OUT_DIR / f"summary_{args.label}.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8"
    )

    print(f"\n=== {len(rows)} segments from {len(clips)} clips ({time.time() - t0:.0f}s)")
    print(f"useful {len(pos)} | hallucinated {len(neg)} ({100 * len(neg) / max(1, len(rows)):.0f}%)\n")
    print("Single-feature separability (AUC, 0.5 = useless):")
    for f, a in sorted(aucs.items(), key=lambda kv: -kv[1]):
        print(f"  {f:<18s} {a:.3f}")
    print(f"\n[OUT] {out_path}")


if __name__ == "__main__":
    main()
