"""
Train the utterance trust gate on **device** audio (the "train on the phone" step).

The PC-trained gate scored +4.05 on the PC suite and -13.5 on the device, because the features came
from a mirror of the audio chain rather than the chain itself. This trains on `capture_device_corpus.py`
dumps: the exact PCM the phone hands to Zipformer, segmented and labelled identically.

Features are deliberately the same seven the Kotlin port can compute in a few hundred microseconds —
dur, rms, crest, zcr, silero peak/mean/active — so the model transfers without an FFT.

Validation is leave-one-clip-out: segments from one clip share the room and the music bed.

Usage:
    python train_gate_on_device.py
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))

CORPUS = ROOT / "logs" / "device_corpus"
OUT = ROOT / "models" / "utterance_gate_device.json"

FEATURES = [
    "dur_s", "rms_db", "crest_db", "zcr", "silero_peak", "silero_mean", "silero_active_ms",
]
USEFUL_OVERLAP = 0.10


def auc(scores: np.ndarray, labels: np.ndarray) -> float:
    pos, neg = scores[labels == 1], scores[labels == 0]
    if len(pos) == 0 or len(neg) == 0:
        return float("nan")
    allv = np.concatenate([pos, neg])
    ranks = np.empty(len(allv)); ranks[np.argsort(allv)] = np.arange(1, len(allv) + 1)
    return float((ranks[: len(pos)].sum() - len(pos) * (len(pos) + 1) / 2) / (len(pos) * len(neg)))


def fit_logreg(X, y, l2=1e-2):
    n, d = X.shape
    Xb = np.hstack([np.ones((n, 1)), X]); w = np.zeros(d + 1)
    for _ in range(400):
        p = 1 / (1 + np.exp(-np.clip(Xb @ w, -30, 30)))
        g = Xb.T @ (p - y) / n; g[1:] += l2 * w[1:]
        w -= 0.5 * g
    return w


def predict(w, X):
    Xb = np.hstack([np.ones((X.shape[0], 1)), X])
    return 1 / (1 + np.exp(-np.clip(Xb @ w, -30, 30)))


def main() -> None:
    from build_segment_labels import feat_row, overlap
    from suite_engine import SuiteEngine
    from run_phone_benchmark import norm_thai

    dumps = sorted(CORPUS.glob("*.raw"))
    if not dumps:
        raise SystemExit("no captures — run capture_device_corpus.py first")

    eng = SuiteEngine(quantize_df=False, segment=True, device_filters=False)
    rows = []
    print(f"{'clip':<44s} {'segs':>4s} {'useful':>6s}")
    for raw_path in dumps:
        txt_path = raw_path.with_suffix(".txt")
        if not txt_path.exists():
            continue
        ref = norm_thai(txt_path.read_text(encoding="utf-8"))
        audio = np.fromfile(raw_path, dtype="<i2").astype(np.float32) / 32768.0
        segs = eng._segment(audio)
        n_use = 0
        for (st, en, utt) in segs:
            try:
                text, lp = eng._decode(utt)
            except Exception:
                continue
            ov = overlap(text, ref)
            useful = int(ov >= USEFUL_OVERLAP)
            n_use += useful
            probs = eng._vad().probs_100ms(utt)
            f = feat_row(utt, en - st, probs)
            rows.append({"clip": raw_path.stem, "useful": useful, "logprob": lp, **f})
        print(f"{raw_path.stem:<44s} {len(segs):4d} {n_use:6d}")

    X = np.array([[r[f] for f in FEATURES] for r in rows], float)
    y = np.array([r["useful"] for r in rows], float)
    chars = np.array([1.0 for _ in rows])  # char counts unavailable per segment here; weight equally
    clips = np.array([r["clip"] for r in rows])
    mu, sd = X.mean(0), X.std(0) + 1e-9
    Xs = (X - mu) / sd

    oof = np.zeros(len(rows))
    for c in np.unique(clips):
        tr, te = clips != c, clips == c
        oof[te] = predict(fit_logreg(Xs[tr], y[tr]), Xs[te])

    print(f"\n[DEVICE] {len(rows)} segments / {len(np.unique(clips))} clips | hallucinated {int((y==0).sum())}")
    print(f"[AUC] device-trained gate: {auc(oof, y):.3f}")

    best = None
    for t in np.arange(0.05, 0.96, 0.01):
        drop = oof < t
        net = float((drop & (y == 0)).sum() - (drop & (y == 1)).sum())
        if best is None or net > best[1]:
            best = (float(t), net, int(drop.sum()))
    print(f"[BEST] threshold {best[0]:.2f}: drops {best[2]} segments, net {best[1]:+.0f} segments")

    w = fit_logreg(Xs, y)
    OUT.write_text(json.dumps({
        "version": "gate_device_v1",
        "features": FEATURES,
        "mean": mu.round(6).tolist(), "std": sd.round(6).tolist(),
        "weights": w.round(6).tolist(), "threshold": round(best[0], 2),
        "oof_auc": round(auc(oof, y), 4),
        "trained_on": "device pipeline captures",
    }, indent=2), encoding="utf-8")
    print(f"[OUT] {OUT}")
    print("[W] " + "  ".join(f"{k}={v:+.2f}" for k, v in zip(FEATURES, w[1:])))


if __name__ == "__main__":
    main()
