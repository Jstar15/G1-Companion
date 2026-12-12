"""
Trains the `v3` Multi-Knob Causal Adaptive Audio Policy ONNX model (23 -> 48 -> 24 -> 6).

Replaces hardcoded YAMNet if/else thresholds in `NeuralAdaptiveAudioEngine.kt` with a
learned 6-output neural policy:
  Input  (`audio_features`, [1, 23]):
    - 0..19 : Exact 20-D `CausalFeatureExtractorV2` features (matches Kotlin `CausalAudioFeatureExtractor.kt`)
    - 20..22: `[yamnet_speech_prob, yamnet_music_prob, yamnet_noise_prob]` in `[0, 1]`
              (trained with +-0.12 Gaussian jitter + 15% dropout to `[0, 0, 0]`)
  Output (`dsp_policy`, [1, 6], Sigmoid):
    - `[df_strength, hp_prob, target_db_norm, gate_bias, dereverb_strength, vocal_eq_mix]`

Strictly zero leakage from held-out `bt_env`, `hard_scenes`, or `set4_hard_stress_manifest.json`:
trains exclusively on `data/corpus/corpus_manifest.json` clean utterances + real noise beds +
synthetic room reverb (`RT60=0.6..0.9s`).

Saves ONLY to `audio-lab/models/adaptive_audio_policy_v3.onnx` (does NOT touch Android assets).
"""
from __future__ import annotations

import json
import sys
import time
from concurrent.futures import ProcessPoolExecutor, as_completed
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
import torch
import torch.nn as nn
from scipy import signal
from scipy.signal import butter, sosfilt

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

from build_set4_suite import apply_room_reverb
from dsp_core import SR_16K, SileroVadOnnx, compute_rms_db
from eval_offline_thai_asr import load_audio_16k
from pc_sweep_dsp import (
    DeepFilter48kRunner,
    apply_causal_dereverb_48k,
    apply_hpf_48k,
    apply_vocal_eq_48k,
)
from pc_sweep_hard_stress import (
    build_zipformer_champion,
    score_audio,
    to_16k_agc,
)
from train_v2_soda_policy import (
    CausalFeatureExtractorV2,
    loop_slice,
    read_wav_16k,
    scale_to_db,
    target_db_to_norm,
)

ROOT = Path(__file__).resolve().parent
DATA_DIR = ROOT / "data"
CORPUS_DIR = DATA_DIR / "corpus"
MODELS_DIR = ROOT / "models"
LOGS_DIR = ROOT / "logs"
LOGS_DIR.mkdir(parents=True, exist_ok=True)

FEATURE_DIM = 23
OUTPUT_DIM = 6
ONNX_OUT_PATH = MODELS_DIR / "adaptive_audio_policy_v3.onnx"


def norm_to_target_db(norm: float) -> float:
    return float(-26.0 + np.clip(norm, 0.0, 1.0) * 12.0)


class MultiKnobPolicyNetV3(nn.Module):
    def __init__(self):
        super().__init__()
        self.net = nn.Sequential(
            nn.Linear(FEATURE_DIM, 48),
            nn.LayerNorm(48),
            nn.ReLU(),
            nn.Linear(48, 24),
            nn.ReLU(),
            nn.Linear(24, OUTPUT_DIM),
            nn.Sigmoid(),
        )

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        return self.net(x)


def build_dataset(manifest_path: Path | None = None) -> tuple[np.ndarray, np.ndarray]:
    resolved_manifest = manifest_path or (CORPUS_DIR / "corpus_manifest.json")
    manifest = json.loads(resolved_manifest.read_text(encoding="utf-8"))
    utts = manifest["utterances"]
    street = read_wav_16k(Path(manifest["noise_beds"]["street"]))
    cafe = read_wav_16k(Path(manifest["noise_beds"]["cafe"]))
    music = read_wav_16k(Path(manifest["noise_beds"]["music"]))
    vad = SileroVadOnnx(MODELS_DIR / "silero_vad.onnx")
    sos_lp = butter(4, 220.0, btype="lowpass", fs=SR_16K, output="sos")
    rng = np.random.default_rng(202607)

    # Tuple format:
    # (name, sp_db, bed_type, snr_db, reverb_cfg, yamnet_prior(sp, mu, ns), targets(df, hp, tgt_db, dr, eq))
    regimes = [
        # 1. Clean quiet room: df=0.00, hp=1.0, tgt=-16dB, dr=0.00, eq=0.00
        ("clean_close",       -22.0, "none",    35.0, None,         (0.75, 0.04, 0.06), (0.00, 1.0, -16.0, 0.00, 0.00)),
        ("clean_room_1",      -34.0, "room",    22.0, None,         (0.75, 0.04, 0.06), (0.00, 1.0, -16.0, 0.00, 0.00)),
        ("clean_room_2",      -40.0, "room",    20.0, None,         (0.75, 0.04, 0.06), (0.00, 1.0, -16.0, 0.00, 0.00)),
        # 2. Quiet distant / mild hiss: df=0.14, hp=1.0, tgt=-15dB, dr=0.35, eq=0.00
        ("quiet_distant_1",   -45.0, "none",    12.0, (0.35, 0.25), (0.65, 0.04, 0.14), (0.14, 1.0, -15.0, 0.35, 0.00)),
        ("quiet_distant_2",   -49.0, "none",    10.0, None,         (0.65, 0.04, 0.16), (0.14, 1.0, -15.0, 0.35, 0.00)),
        # 3. Distant reverb (RT60=0.6..0.9s): df=0.24, hp=1.0, tgt=-15.5dB, dr=0.45, eq=0.00 (no VocalEQ LPF on distant speech!)
        ("distant_reverb_1",  -44.0, "none",    12.0, (0.65, 0.50), (0.50, 0.05, 0.25), (0.24, 1.0, -15.5, 0.45, 0.00)),
        ("distant_reverb_2",  -49.0, "none",    11.0, (0.88, 0.62), (0.50, 0.05, 0.25), (0.24, 1.0, -15.5, 0.45, 0.00)),
        ("distant_reverb_3",  -38.0, "room",    14.0, (0.75, 0.55), (0.50, 0.05, 0.25), (0.24, 1.0, -15.5, 0.45, 0.00)),
        # 4. Street / traffic / rumble: df=0.24, hp=1.0, tgt=-16dB, dr=0.50, eq=0.60
        ("street_loud",       -24.0, "street",   2.0, None,         (0.45, 0.05, 0.55), (0.24, 1.0, -16.0, 0.50, 0.60)),
        ("street_heavy",      -38.0, "transit",  0.0, None,         (0.45, 0.05, 0.55), (0.24, 1.0, -16.0, 0.50, 0.60)),
        ("street_distant",    -42.0, "street",   4.0, None,         (0.45, 0.05, 0.55), (0.24, 1.0, -16.0, 0.50, 0.60)),
        # 5. Cafe chatter + babble: df=0.18, hp=1.0, tgt=-16dB, dr=0.80, eq=0.55 (dr=0.80 required by SODA to carve cafe chatter!)
        ("cafe_crowd",        -26.0, "cafe",     2.0, None,         (0.60, 0.12, 0.38), (0.18, 1.0, -16.0, 0.80, 0.55)),
        ("cafe_chatter_hvy",  -38.0, "cafe_mu",  1.0, None,         (0.60, 0.12, 0.38), (0.18, 1.0, -16.0, 0.80, 0.55)),
        ("cafe_distant",      -40.0, "cafe",     4.0, None,         (0.60, 0.12, 0.38), (0.18, 1.0, -16.0, 0.80, 0.55)),
        # 6. Loud music / drama BGM: df=0.36, hp=1.0, tgt=-16dB, dr=0.30, eq=0.45
        ("music_loud",        -24.0, "music",    0.0, None,         (0.45, 0.55, 0.18), (0.36, 1.0, -16.0, 0.30, 0.45)),
        ("music_bar",         -38.0, "music",    0.0, None,         (0.45, 0.55, 0.18), (0.36, 1.0, -16.0, 0.30, 0.45)),
        ("music_med",         -38.0, "music",    4.0, None,         (0.45, 0.55, 0.18), (0.36, 1.0, -16.0, 0.30, 0.45)),
    ]

    mic_choices = ("phone", "phone", "phone", "bluetooth", "g1")
    X_list: list[np.ndarray] = []
    Y_list: list[list[float]] = []
    frame_len = int(0.1 * SR_16K)

    for u_idx, u in enumerate(utts):
        clean = read_wav_16k(Path(u["wav"]))
        pad = np.zeros(int(0.5 * SR_16K), dtype=np.float32)
        clean_p = np.concatenate([pad, clean, pad])
        n = len(clean_p)

        for r_idx, (rname, sp_db, bed_type, snr_db, rev_cfg, y_prior, targets) in enumerate(regimes):
            sp_src = clean_p
            if rev_cfg is not None:
                rt60, wet = rev_cfg
                sp_src = apply_room_reverb(sp_src, rt60=rt60, wet=wet, seed=1000 + u_idx * 37 + r_idx)

            sp = scale_to_db(sp_src, sp_db)
            off = (u_idx * 19 + r_idx * 37) * SR_16K

            if bed_type == "none":
                noise = rng.normal(0.0, 10.0 ** ((sp_db - snr_db) / 20.0), size=n).astype(np.float32)
            elif bed_type == "room":
                raw_n = sosfilt(sos_lp, rng.normal(0.0, 1.0, size=n)).astype(np.float32)
                noise = scale_to_db(raw_n, sp_db - snr_db) + rng.normal(
                    0.0, 10.0 ** ((sp_db - snr_db - 6.0) / 20.0), size=n
                ).astype(np.float32)
            elif bed_type == "music":
                noise = scale_to_db(loop_slice(music, n, off), sp_db - snr_db)
            elif bed_type == "cafe":
                noise = scale_to_db(loop_slice(cafe, n, off), sp_db - snr_db)
            elif bed_type == "cafe_mu":
                cf = scale_to_db(loop_slice(cafe, n, off), sp_db - snr_db - 1.0)
                mu = scale_to_db(loop_slice(music, n, off + 7 * SR_16K), sp_db - snr_db - 5.0)
                noise = cf + mu
            elif bed_type == "street":
                noise = scale_to_db(loop_slice(street, n, off), sp_db - snr_db)
            else:  # transit (street + heavy <220 Hz rumble)
                st = scale_to_db(loop_slice(street, n, off), sp_db - snr_db - 2.0)
                rm = sosfilt(sos_lp, rng.normal(0.0, 1.0, size=n)).astype(np.float32)
                rm = scale_to_db(rm, sp_db - snr_db - 1.0)
                noise = st + rm

            mix = np.clip(sp + noise, -1.0, 1.0)
            # 33% room-mic acoustic roll-off augmentation
            if (u_idx + r_idx) % 3 == 0:
                sos_room = butter(2, 3200.0, btype="lowpass", fs=SR_16K, output="sos")
                mix = np.clip(sosfilt(sos_room, mix).astype(np.float32), -1.0, 1.0)

            mix_db = compute_rms_db(mix)
            pre_g = float(np.clip(10.0 ** ((-22.0 - mix_db) / 20.0), 1.0, 18.0)) if -68.0 < mix_db < -24.0 else 1.0
            silero_probs = vad.probs_100ms(np.clip(mix * pre_g, -1.0, 1.0))

            mic = mic_choices[(u_idx + r_idx) % len(mic_choices)]
            ext = CausalFeatureExtractorV2(mic=mic)
            n_frames = n // frame_len

            t_df, t_hp, t_db, t_dr, t_eq = targets
            t_norm = target_db_to_norm(t_db)
            y_base = np.array(y_prior, dtype=np.float32)

            for i in range(n_frames):
                rf = mix[i * frame_len : (i + 1) * frame_len]
                sp_p = float(silero_probs[i]) if i < len(silero_probs) else 0.0

                # Guardrail: randomize prev_df / prev_gain_norm / prev_gate to block autoregressive shortcuts
                ext.prev_df = float(rng.uniform(0.0, 0.5))
                ext.prev_gain_norm = float(rng.uniform(0.3, 0.9))
                ext.prev_gate = float(rng.uniform(0.0, 1.0))
                sim_post = compute_rms_db(rf) - float(rng.uniform(0.0, 3.0))
                feat20 = ext.extract_frame(rf, sim_post, 0.0, sp_p)

                # Simulate realistic noisy YAMNet probabilities + 15% dropout to [0, 0, 0]
                if rng.random() < 0.15:
                    yam = np.zeros(3, dtype=np.float32)
                else:
                    yam = np.clip(y_base + rng.normal(0.0, 0.12, size=3).astype(np.float32), 0.0, 1.0)

                feat23 = np.concatenate([feat20, yam]).astype(np.float32)
                X_list.append(feat23)
                Y_list.append([t_df, t_hp, t_norm, sp_p, t_dr, t_eq])

    X = np.asarray(X_list, dtype=np.float32)
    Y = np.asarray(Y_list, dtype=np.float32)
    print(f"[DATA] Built v3 multi-knob dataset: X={X.shape}, Y={Y.shape}", flush=True)
    return X, Y


def train_and_export(X: np.ndarray, Y: np.ndarray) -> tuple[Path, dict]:
    torch.manual_seed(42)
    rng = np.random.default_rng(42)
    idx = rng.permutation(len(X))
    split = int(0.85 * len(X))
    tr, va = idx[:split], idx[split:]

    X_tr, Y_tr = torch.from_numpy(X[tr]), torch.from_numpy(Y[tr])
    X_va, Y_va = torch.from_numpy(X[va]), torch.from_numpy(Y[va])

    model = MultiKnobPolicyNetV3()
    opt = torch.optim.AdamW(model.parameters(), lr=3e-3, weight_decay=1e-4)
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(opt, T_max=60, eta_min=3e-4)
    huber = nn.SmoothL1Loss()
    bce = nn.BCELoss()

    best_loss = 1e9
    best_state = None
    best_metrics: dict = {}
    bs = 512

    def compute_loss(pred: torch.Tensor, target: torch.Tensor) -> torch.Tensor:
        return (
            2.0 * huber(pred[:, 0], target[:, 0])  # df_strength
            + 0.4 * bce(pred[:, 1], target[:, 1])  # hp_prob
            + 1.0 * huber(pred[:, 2], target[:, 2])  # target_db_norm
            + 0.3 * huber(pred[:, 3], target[:, 3])  # gate_bias
            + 1.8 * huber(pred[:, 4], target[:, 4])  # dereverb_strength
            + 1.8 * huber(pred[:, 5], target[:, 5])  # vocal_eq_mix
        )

    for epoch in range(1, 61):
        model.train()
        perm = torch.randperm(len(X_tr))
        for i in range(0, len(X_tr), bs):
            b = perm[i : i + bs]
            pred = model(X_tr[b])
            loss = compute_loss(pred, Y_tr[b])
            opt.zero_grad()
            loss.backward()
            opt.step()
        scheduler.step()

        model.eval()
        with torch.no_grad():
            vp = model(X_va)
            vloss = float(compute_loss(vp, Y_va))
            df_mae = float(torch.mean(torch.abs(vp[:, 0] - Y_va[:, 0])))
            dr_mae = float(torch.mean(torch.abs(vp[:, 4] - Y_va[:, 4])))
            eq_mae = float(torch.mean(torch.abs(vp[:, 5] - Y_va[:, 5])))
            if vloss < best_loss:
                best_loss = vloss
                best_state = {k: v.clone() for k, v in model.state_dict().items()}
                best_metrics = {
                    "epoch": epoch,
                    "val_loss": round(vloss, 5),
                    "df_mae": round(df_mae, 4),
                    "dr_mae": round(dr_mae, 4),
                    "eq_mae": round(eq_mae, 4),
                }
        if epoch % 10 == 0 or epoch == 1:
            print(
                f"  Epoch {epoch:02d}/60 | val_loss={vloss:.5f} | df_MAE={df_mae:.3f} | dr_MAE={dr_mae:.3f} | eq_MAE={eq_mae:.3f}",
                flush=True,
            )

    model.load_state_dict(best_state)
    model.eval()

    torch.onnx.export(
        model,
        torch.zeros(1, FEATURE_DIM, dtype=torch.float32),
        str(ONNX_OUT_PATH),
        input_names=["audio_features"],
        output_names=["dsp_policy"],
        dynamic_axes={"audio_features": {0: "batch"}, "dsp_policy": {0: "batch"}},
        opset_version=13,
        dynamo=False,
    )
    onnx.checker.check_model(onnx.load(str(ONNX_OUT_PATH)))
    size_bytes = ONNX_OUT_PATH.stat().st_size
    best_metrics["onnx_path"] = str(ONNX_OUT_PATH)
    best_metrics["onnx_bytes"] = size_bytes
    best_metrics["onnx_kb"] = round(size_bytes / 1024.0, 2)
    print(
        f"[OK] Exported {ONNX_OUT_PATH.name} ({best_metrics['onnx_kb']:.2f} KB, {size_bytes} bytes) "
        f"| best val_loss={best_metrics['val_loss']:.5f}",
        flush=True,
    )
    return ONNX_OUT_PATH, best_metrics


def infer_policy_on_wav(
    wav_16k: np.ndarray,
    sess: ort.InferenceSession,
    vad: SileroVadOnnx,
    yamnet_prior: tuple[float, float, float],
    mic: str = "phone",
) -> dict:
    """Runs causal frame-by-frame ONNX inference matching Android NeuralAdaptiveAudioEngine."""
    frame_len = int(0.1 * SR_16K)
    mix_db = compute_rms_db(wav_16k)
    pre_g = float(np.clip(10.0 ** ((-22.0 - mix_db) / 20.0), 1.0, 18.0)) if -68.0 < mix_db < -24.0 else 1.0
    silero_probs = vad.probs_100ms(np.clip(wav_16k * pre_g, -1.0, 1.0))

    ext = CausalFeatureExtractorV2(mic=mic)
    n_frames = len(wav_16k) // frame_len
    outs = []
    yam = np.array(yamnet_prior, dtype=np.float32)

    for i in range(n_frames):
        rf = wav_16k[i * frame_len : (i + 1) * frame_len]
        sp_p = float(silero_probs[i]) if i < len(silero_probs) else 0.0
        post_db = compute_rms_db(rf) - 1.5
        feat20 = ext.extract_frame(rf, post_db, 0.0, sp_p)
        feat23 = np.concatenate([feat20, yam]).astype(np.float32)[None, :]
        pred = sess.run(["dsp_policy"], {"audio_features": feat23})[0][0]
        assert np.all(np.isfinite(pred)), f"Non-finite ONNX output at frame {i}: {pred}"
        outs.append(pred)
        # Update autoregressive state as on Android
        ext.prev_df = float(pred[0])
        ext.prev_gain_norm = float(pred[2])
        ext.prev_gate = float(pred[3])

    arr = np.asarray(outs, dtype=np.float32)
    # Skip first 5 warmup frames (0.5s) for steady-state summary
    steady = arr[5:] if len(arr) > 10 else arr
    mean_p = np.mean(steady, axis=0)
    return {
        "df": float(mean_p[0]),
        "hp": float(mean_p[1]),
        "tgt_norm": float(mean_p[2]),
        "tgt_db": norm_to_target_db(float(mean_p[2])),
        "gate": float(mean_p[3]),
        "dr": float(mean_p[4]),
        "eq": float(mean_p[5]),
        "frames": int(len(arr)),
        "all_finite": bool(np.all(np.isfinite(arr))),
    }


def _eval_env_worker(env_name: str, wav_rel: str, ref_text: str, yamnet_prior: tuple[float, float, float]) -> dict:
    raw_16k, _ = load_audio_16k(DATA_DIR / wav_rel)
    raw_48k = signal.resample_poly(raw_16k, 3, 1).astype(np.float32)

    sess = ort.InferenceSession(str(ONNX_OUT_PATH), providers=["CPUExecutionProvider"])
    vad = SileroVadOnnx(MODELS_DIR / "silero_vad.onnx")

    pred_yam = infer_policy_on_wav(raw_16k, sess, vad, yamnet_prior)
    pred_zero = infer_policy_on_wav(raw_16k, sess, vad, (0.0, 0.0, 0.0))

    df_runner = DeepFilter48kRunner(num_threads=2)
    transcribe = build_zipformer_champion(num_threads=2)

    # 1. v3.7 DSP baseline (exact mirror of pc_sweep_hard_stress.py lines 240-244)
    hpf80 = apply_hpf_48k(raw_48k, 80.0)
    dr_v37 = apply_causal_dereverb_48k(hpf80, 0.45)
    eq_v37 = apply_vocal_eq_48k(
        dr_v37, mix=0.55, hpf_hz=200.0, lpf_hz=3800.0, peak_hz=2200.0, peak_q=1.0, peak_gain_db=3.5
    )
    v37_48k = df_runner.apply_48k(eq_v37, 0.33, cache_key="v37_eq")
    sc_v37 = score_audio(transcribe, ref_text, to_16k_agc(raw_16k, v37_48k, target_db=-16.0))

    # 2. v3 ONNX (with YAMNet features)
    def run_policy_dsp(pred: dict, key: str) -> dict:
        x = apply_hpf_48k(raw_48k, 80.0) if pred["hp"] >= 0.5 else raw_48k
        x = apply_causal_dereverb_48k(x, pred["dr"])
        x = apply_vocal_eq_48k(
            x, mix=pred["eq"], hpf_hz=200.0, lpf_hz=3800.0, peak_hz=2200.0, peak_q=1.0, peak_gain_db=3.5
        )
        x = df_runner.apply_48k(x, pred["df"], cache_key=key)
        return score_audio(transcribe, ref_text, to_16k_agc(raw_16k, x, target_db=pred["tgt_db"]))

    sc_v3_yam = run_policy_dsp(pred_yam, "v3_yam")
    sc_v3_zero = run_policy_dsp(pred_zero, "v3_zero")

    return {
        "env": env_name,
        "pred_yamnet": pred_yam,
        "pred_zero_yamnet": pred_zero,
        "v37_acc": sc_v37["acc"],
        "v37_ops": (sc_v37["S"], sc_v37["D"], sc_v37["I"], sc_v37["ref_len"]),
        "v3_yam_acc": sc_v3_yam["acc"],
        "v3_yam_ops": (sc_v3_yam["S"], sc_v3_yam["D"], sc_v3_yam["I"], sc_v3_yam["ref_len"]),
        "v3_zero_acc": sc_v3_zero["acc"],
        "v3_zero_ops": (sc_v3_zero["S"], sc_v3_zero["D"], sc_v3_zero["I"], sc_v3_zero["ref_len"]),
    }


def verify_on_hard_stress(train_metrics: dict) -> dict:
    manifest = json.loads((DATA_DIR / "set4_hard_stress_manifest.json").read_text(encoding="utf-8"))
    # Realistic live YAMNet priors per stress environment
    env_yamnet = {
        "stress_noisy_short_phrases": (0.50, 0.08, 0.48),
        "stress_heavy_street":        (0.45, 0.05, 0.55),
        "stress_loud_cafe_chatter":   (0.60, 0.12, 0.38),
        "stress_distant_reverb":      (0.50, 0.05, 0.25),
        "stress_loud_music_bar":      (0.45, 0.55, 0.18),
    }

    results = []
    with ProcessPoolExecutor(max_workers=5) as ex:
        futs = {
            ex.submit(_eval_env_worker, env_name, info["wav"], info["text"], env_yamnet[env_name]): env_name
            for env_name, info in manifest["envs"].items()
        }
        for fut in as_completed(futs):
            results.append(fut.result())

    order = list(manifest["envs"].keys())
    results.sort(key=lambda r: order.index(r["env"]))

    print("\n=== v3 Multi-Knob ONNX Policy Verification on set4_hard_stress_manifest.json ===", flush=True)
    header = f"{'Env':<28s} | {'df':>5s} {'dr':>5s} {'eq':>5s} {'tgt':>6s} | {'v3.7':>6s} | {'v3(YM)':>6s} | {'Delta':>7s} | {'v3(0YM)':>7s}"
    print(header, flush=True)
    print("-" * len(header), flush=True)

    for r in results:
        py = r["pred_yamnet"]
        delta = r["v3_yam_acc"] - r["v37_acc"]
        print(
            f"{r['env']:<28s} | {py['df']:5.2f} {py['dr']:5.2f} {py['eq']:5.2f} {py['tgt_db']:6.1f} | "
            f"{r['v37_acc']:5.2f}% | {r['v3_yam_acc']:5.2f}% | {delta:+6.2f}% | {r['v3_zero_acc']:6.2f}%",
            flush=True,
        )

    avg_v37 = float(np.mean([r["v37_acc"] for r in results]))
    avg_v3_yam = float(np.mean([r["v3_yam_acc"] for r in results]))
    avg_v3_zero = float(np.mean([r["v3_zero_acc"] for r in results]))
    print("-" * len(header), flush=True)
    print(
        f"{'AVERAGE (5 stress envs)':<28s} | {'':>24s} | {avg_v37:5.2f}% | {avg_v3_yam:5.2f}% | "
        f"{avg_v3_yam - avg_v37:+6.2f}% | {avg_v3_zero:6.2f}%",
        flush=True,
    )

    print("\n--- Zero-YAMNet ([0, 0, 0] dropout) Predictions ---", flush=True)
    for r in results:
        pz = r["pred_zero_yamnet"]
        print(
            f"  {r['env']:<28s}: df={pz['df']:.2f}, hp={pz['hp']:.2f}, tgt={pz['tgt_db']:.1f}dB, "
            f"gate={pz['gate']:.2f}, dr={pz['dr']:.2f}, eq={pz['eq']:.2f}",
            flush=True,
        )

    report = {
        "train_metrics": train_metrics,
        "hard_stress_results": results,
        "avg_v37_acc": round(avg_v37, 2),
        "avg_v3_yam_acc": round(avg_v3_yam, 2),
        "avg_v3_zero_acc": round(avg_v3_zero, 2),
        "delta_yam_vs_v37": round(avg_v3_yam - avg_v37, 2),
        "delta_zero_vs_v37": round(avg_v3_zero - avg_v37, 2),
    }
    out_json = LOGS_DIR / "v3_multiknob_eval.json"
    out_json.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n[SAVED] {out_json}", flush=True)
    return report


if __name__ == "__main__":
    import argparse

    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--manifest",
        type=Path,
        default=None,
        help="Optional corpus manifest JSON path (defaults to corpus_manifest.json)",
    )
    parser.add_argument(
        "--bilingual",
        action="store_true",
        help="Train on bilingual_corpus_manifest.json (Thai + English)",
    )
    args = parser.parse_args()
    manifest_arg = (CORPUS_DIR / "bilingual_corpus_manifest.json") if args.bilingual else args.manifest

    t0 = time.time()
    X, Y = build_dataset(manifest_arg)
    _, metrics = train_and_export(X, Y)
    verify_on_hard_stress(metrics)
    print(f"[DONE] v3 multi-knob training + verification finished in {time.time() - t0:.1f}s", flush=True)
