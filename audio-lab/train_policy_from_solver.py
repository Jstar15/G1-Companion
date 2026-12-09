"""
Retrain the DSP policy on **measured** solver labels instead of the hand-authored regime table.

`train_v3_multiknob_policy.py` supervises with a human prior ("cafe -> dr 0.80"). The L1 solver
(`solve_knob_labels.py`) measures what actually scores best per clip. This distils those measurements
into the same 23 -> 48 -> 24 -> 6 ONNX contract so it can be swapped in and scored like-for-like.

Targets are the per-clip top-k mean from the solver, not the argmax: CER is a step function of the
decoder, so near-optimal knob vectors tie and argmax teaches noise.

Split is **by clip**, never random frames — frames from one clip share a room, speaker and music bed,
and a random split reports an accuracy that will not survive the device.

Usage:
    python train_policy_from_solver.py --labels v1 --out models/adaptive_audio_policy_solver.onnx
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))

DATA_DIR = ROOT / "data"
SOLVER_DIR = ROOT / "logs" / "knob_solver"

FEATURE_DIM = 23
OUTPUT_DIM = 6


def build_dataset(labels_path: Path, max_frames_per_clip: int = 400):
    """Per 100 ms frame on raw 16 kHz audio — the same features `infer_policy_on_wav` produces."""
    import full_suite as fs
    from dsp_core import SileroVadOnnx
    from eval_offline_thai_asr import load_audio_16k
    from train_v2_soda_policy import CausalFeatureExtractorV2, target_db_to_norm

    clips = {c["name"]: c for c in fs.build_clips("full")}
    labels = [json.loads(l) for l in labels_path.read_text(encoding="utf-8").splitlines() if l.strip()]
    vad = SileroVadOnnx(Path("models/silero_vad.onnx"))

    X, Y, groups = [], [], []
    used = 0
    for rec in labels:
        clip = clips.get(rec["clip"])
        if clip is None:
            continue
        raw, _ = load_audio_16k(DATA_DIR / clip["wav"])
        if raw.size < 1600:
            continue
        mix_db = 20.0 * np.log10(max(1e-9, float(np.sqrt(np.mean(raw.astype(np.float64) ** 2)))))
        pre_g = float(np.clip(10.0 ** ((-22.0 - mix_db) / 20.0), 1.0, 18.0)) if -68.0 < mix_db < -24.0 else 1.0
        probs = vad.probs_100ms(np.clip(raw * pre_g, -1.0, 1.0))

        ext = CausalFeatureExtractorV2(mic="phone")
        yam = np.array(clip["prior"], dtype=np.float32)
        target = np.array(
            [
                rec["label_df"],
                1.0,
                target_db_to_norm(-16.0),
                1.0,
                rec["label_dr"],
                rec["label_eq"],
            ],
            dtype=np.float32,
        )
        n_frames = len(raw) // 1600
        stride = max(1, n_frames // max_frames_per_clip)
        for i in range(0, n_frames, stride):
            rf = raw[i * 1600 : (i + 1) * 1600]
            sp = float(probs[i]) if i < len(probs) else 0.0
            post_db = 20.0 * np.log10(max(1e-9, float(np.sqrt(np.mean(rf.astype(np.float64) ** 2)))))
            feat20 = ext.extract_frame(rf, post_db, 0.0, sp)
            X.append(np.concatenate([feat20, yam]).astype(np.float32))
            Y.append(target)
            groups.append(clip["name"])
            ext.prev_df = float(rec["label_df"])
            ext.prev_gain_norm = float(target_db_to_norm(-16.0))
            ext.prev_gate = sp
        used += 1

    return np.stack(X), np.stack(Y), np.array(groups), used


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--labels", default="v1")
    ap.add_argument("--out", default="models/adaptive_audio_policy_solver.onnx")
    ap.add_argument("--epochs", type=int, default=250)
    ap.add_argument("--val-frac", type=float, default=0.2)
    args = ap.parse_args()

    import torch
    import torch.nn as nn

    labels_path = SOLVER_DIR / f"labels_{args.labels}.jsonl"
    X, Y, groups, n_clips = build_dataset(labels_path)
    print(f"[DATA] X={X.shape} Y={Y.shape} from {n_clips} clips")

    # split by clip
    rng = np.random.default_rng(7)
    uniq = np.unique(groups)
    rng.shuffle(uniq)
    n_val = max(1, int(len(uniq) * args.val_frac))
    val_clips = set(uniq[:n_val].tolist())
    mask_val = np.isin(groups, list(val_clips))
    Xtr, Ytr = torch.from_numpy(X[~mask_val]), torch.from_numpy(Y[~mask_val])
    Xva, Yva = torch.from_numpy(X[mask_val]), torch.from_numpy(Y[mask_val])
    print(f"[SPLIT] train {len(Xtr)} frames / val {len(Xva)} frames ({n_val} held-out clips)")

    model = nn.Sequential(
        nn.Linear(FEATURE_DIM, 48), nn.LayerNorm(48), nn.ReLU(),
        nn.Linear(48, 24), nn.ReLU(),
        nn.Linear(24, OUTPUT_DIM), nn.Sigmoid(),
    )
    opt = torch.optim.AdamW(model.parameters(), lr=3e-3, weight_decay=1e-3)
    loss_fn = nn.SmoothL1Loss()

    best, best_state = 1e9, None
    for epoch in range(1, args.epochs + 1):
        model.train()
        perm = torch.randperm(len(Xtr))
        for i in range(0, len(Xtr), 256):
            b = perm[i : i + 256]
            opt.zero_grad()
            loss = loss_fn(model(Xtr[b]), Ytr[b])
            loss.backward()
            opt.step()
        model.eval()
        with torch.no_grad():
            v = float(loss_fn(model(Xva), Yva))
        if v < best:
            best, best_state = v, {k: t.clone() for k, t in model.state_dict().items()}
        if epoch % 50 == 0:
            print(f"  epoch {epoch:3d} val {v:.5f}")

    model.load_state_dict(best_state)
    model.eval()
    with torch.no_grad():
        p = model(Xva)
        mae = (p - Yva).abs().mean(0)
    names = ["df", "hp", "tgt", "clarity", "dr", "eq"]
    print("[MAE] " + "  ".join(f"{n}={float(m):.3f}" for n, m in zip(names, mae)))

    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    torch.onnx.export(
        model,
        torch.zeros(1, FEATURE_DIM, dtype=torch.float32),
        str(out),
        input_names=["audio_features"],
        output_names=["dsp_policy"],
        dynamic_axes={"audio_features": {0: "batch"}, "dsp_policy": {0: "batch"}},
        opset_version=13,
        dynamo=False,
    )
    print(f"[OUT] {out} ({out.stat().st_size / 1024:.1f} KB) val_loss={best:.5f}")


if __name__ == "__main__":
    main()
