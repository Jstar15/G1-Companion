"""
Utterance trust gate — train and validate (E10, step 3).

Problem: 29% of decoded segments are hallucinated (café music, background vlog, next table). Silero
says "speech" (peak ~1.0) and the energy matches real speech, so VAD and loudness cannot separate
them. This trains a small classifier on segment features.

The validation detail that matters: the device ALREADY drops `silero_peak < 0.60`. Scoring AUC over
all segments therefore flatters the gate by rediscovering an existing filter. The honest number is
AUC **on the admitted set** (peak >= 0.60) — that is what the gate actually adds.

Validation is leave-one-clip-out: segments from one clip share room, speaker and music bed, so a
random split leaks and reports an AUC that will not survive contact with the device.

Selection metric is not accuracy but **character-level net error delta**:
    drop(chars) = hallucinated chars removed  -  useful chars lost
because the scorer counts characters, and one dropped useful segment costs exactly what one dropped
hallucinated segment saves.

Usage:
    python train_utterance_gate.py
    python train_utterance_gate.py --label v1 --l2 1e-2
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parent
SEG_DIR = ROOT / "logs" / "segments"
MODEL_DIR = ROOT / "models"

FEATURES = [
    "dur_s", "rms_db", "crest_db", "zcr", "low_ratio", "speech_ratio",
    "high_ratio", "flatness", "silero_peak", "silero_mean", "silero_active_ms",
]
ADMITTED_PEAK = 0.60  # device's MIN_PEAK_SILERO


def auc(scores: np.ndarray, labels: np.ndarray) -> float:
    pos = scores[labels == 1]
    neg = scores[labels == 0]
    if len(pos) == 0 or len(neg) == 0:
        return float("nan")
    allv = np.concatenate([pos, neg])
    ranks = np.empty(len(allv), dtype=np.float64)
    ranks[np.argsort(allv)] = np.arange(1, len(allv) + 1)
    return float((ranks[: len(pos)].sum() - len(pos) * (len(pos) + 1) / 2) / (len(pos) * len(neg)))


def fit_logreg(X: np.ndarray, y: np.ndarray, l2: float = 1e-2) -> np.ndarray:
    """L2 logistic regression via Newton/IRLS-free gradient descent; small and deterministic."""
    n, d = X.shape
    Xb = np.hstack([np.ones((n, 1)), X])
    w = np.zeros(d + 1)
    for _ in range(400):
        z = Xb @ w
        p = 1.0 / (1.0 + np.exp(-np.clip(z, -30, 30)))
        g = Xb.T @ (p - y) / n
        g[1:] += l2 * w[1:]
        w -= 0.5 * g
    return w


def predict_logreg(w: np.ndarray, X: np.ndarray) -> np.ndarray:
    Xb = np.hstack([np.ones((X.shape[0], 1)), X])
    z = Xb @ w
    return 1.0 / (1.0 + np.exp(-np.clip(z, -30, 30)))


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--label", default="v1")
    ap.add_argument("--l2", type=float, default=1e-2)
    ap.add_argument(
        "--features",
        default=None,
        help="Comma list to restrict features (Kotlin port needs no FFT with the time+silero set)",
    )
    args = ap.parse_args()

    global FEATURES
    if args.features:
        FEATURES = [f.strip() for f in args.features.split(",") if f.strip()]

    rows = [json.loads(l) for l in (SEG_DIR / f"segments_{args.label}.jsonl").read_text(encoding="utf-8").splitlines() if l.strip()]
    X = np.array([[float(r[f]) for f in FEATURES] for r in rows], dtype=float)
    y = np.array([int(r["useful"]) for r in rows], dtype=float)
    chars = np.array([len(r.get("text", "")) for r in rows], dtype=float)
    clips = np.array([r["clip"] for r in rows])
    peak = X[:, FEATURES.index("silero_peak")]

    mu, sd = X.mean(0), X.std(0) + 1e-9
    Xs = (X - mu) / sd

    # --- leave-one-clip-out ---
    oof = np.zeros(len(rows))
    for clip in np.unique(clips):
        tr, te = clips != clip, clips == clip
        w = fit_logreg(Xs[tr], y[tr], args.l2)
        oof[te] = predict_logreg(w, Xs[te])

    admitted = peak >= ADMITTED_PEAK
    print(f"[DATA] {len(rows)} segments / {len(np.unique(clips))} clips | hallucinated {int((y == 0).sum())} ({100*(y==0).mean():.0f}%)")
    print(f"[AUC ] all segments           {auc(oof, y):.3f}")
    print(f"[AUC ] admitted (peak>={ADMITTED_PEAK}) {auc(oof[admitted], y[admitted]):.3f}   n={admitted.sum()}")
    print(f"[AUC ] single silero_peak, admitted {auc(peak[admitted], y[admitted]):.3f}")

    # --- threshold sweep on char-level net error delta (admitted set only) ---
    def sweep(score: np.ndarray, admitted_mask: np.ndarray) -> dict:
        best = None
        for t in np.arange(0.05, 0.96, 0.01):
            drop = admitted_mask & (score < t)
            saved = chars[drop & (y == 0)].sum()
            lost = chars[drop & (y == 1)].sum()
            net = saved - lost
            if best is None or net > best["net_chars"]:
                best = {"thr": round(float(t), 2), "net_chars": float(net),
                        "dropped": int(drop.sum()), "saved_chars": float(saved), "lost_chars": float(lost)}
        return best

    best = sweep(oof, admitted)
    best_peak = sweep(peak, admitted)

    total_chars = chars.sum()
    print(f"\n[BEST logreg] threshold {best['thr']}: drops {best['dropped']} segments, "
          f"saves {best['saved_chars']:.0f} hallucinated chars, loses {best['lost_chars']:.0f} useful chars "
          f"-> net {best['net_chars']:+.0f} chars of {total_chars:.0f} ({100*best['net_chars']/total_chars:+.1f}% CER)")
    print(f"[BEST silero_peak] threshold {best_peak['thr']}: drops {best_peak['dropped']} segments, "
          f"saves {best_peak['saved_chars']:.0f}, loses {best_peak['lost_chars']:.0f} "
          f"-> net {best_peak['net_chars']:+.0f} chars ({100*best_peak['net_chars']/total_chars:+.1f}% CER)")

    w_full = fit_logreg(Xs, y, args.l2)
    MODEL_DIR.mkdir(parents=True, exist_ok=True)
    model = {
        "version": f"gate_{args.label}",
        "features": FEATURES,
        "mean": mu.round(6).tolist(),
        "std": sd.round(6).tolist(),
        "weights": w_full.round(6).tolist(),
        "threshold": best["thr"],
        "admitted_peak": ADMITTED_PEAK,
        "oof_auc_all": round(auc(oof, y), 4),
        "oof_auc_admitted": round(auc(oof[admitted], y[admitted]), 4),
    }
    out = MODEL_DIR / "utterance_gate.json"
    out.write_text(json.dumps(model, indent=2), encoding="utf-8")
    print(f"[OUT] {out}")

    named = sorted(zip(FEATURES, w_full[1:]), key=lambda kv: -abs(kv[1]))
    print("[W] " + "  ".join(f"{k}={v:+.2f}" for k, v in named))


if __name__ == "__main__":
    main()
