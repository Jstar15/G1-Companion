import json
import re
import time
import wave
from pathlib import Path
import numpy as np
import onnx
import onnxruntime as ort
import torch
import torch.nn as nn
from faster_whisper import WhisperModel

from dsp_core import (
    FEATURE_DIM,
    OUTPUT_DIM,
    SR_16K,
    CausalFeatureExtractor,
    DeepFilterV3Onnx,
    apply_agc_and_soft_limit,
    apply_highpass_16k,
    apply_speech_gate_with_preroll,
    compute_rms_db,
    simulate_mic_profile,
)

BASE_DIR = Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\data")
MODELS_DIR = Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\models")
LOG_DIR = Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\logs")
MODELS_DIR.mkdir(parents=True, exist_ok=True)
LOG_DIR.mkdir(parents=True, exist_ok=True)
RUN_START_TS = time.time()


def write_status(phase: str, state: str, done: int = 0, total: int = 0, message: str = "", **extra):
    payload = {
        "phase": phase,
        "state": state,
        "done": done,
        "total": total,
        "percent": (100.0 * done / total) if total > 0 else 0.0,
        "elapsed_s": round(time.time() - RUN_START_TS, 1),
        "message": message,
    }
    payload.update(extra)
    (LOG_DIR / "status.json").write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")


def append_run(label: str, cer: float, sent_pct: float = 100.0, note: str = ""):
    with (LOG_DIR / "runs.jsonl").open("a", encoding="utf-8") as f:
        f.write(json.dumps({"label": label, "cer": round(cer, 4), "sent_pct": round(sent_pct, 1), "note": note}, ensure_ascii=False) + "\n")


def read_wav_16k(path: Path) -> np.ndarray:
    with wave.open(str(path), "rb") as wf:
        raw = wf.readframes(wf.getnframes())
    return np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0


def normalize_thai(text: str) -> str:
    """Strip whitespace & punctuation for fair Thai Character Error Rate (CER)."""
    return re.sub(r"[\s\.,!?\-\(\)\[\]\"'“”‘’…]+", "", text).strip().lower()


def thai_cer(ref: str, hyp: str) -> float:
    r = normalize_thai(ref)
    h = normalize_thai(hyp)
    if not r:
        return 0.0 if not h else 1.0
    m, n = len(r), len(h)
    dp = list(range(n + 1))
    for i in range(1, m + 1):
        prev = dp[0]
        dp[0] = i
        rc = r[i - 1]
        for j in range(1, n + 1):
            temp = dp[j]
            cost = 0 if rc == h[j - 1] else 1
            dp[j] = min(dp[j] + 1, dp[j - 1] + 1, prev + cost)
            prev = temp
    return dp[n] / float(m)


def transcribe_array(model: WhisperModel, audio_16k: np.ndarray) -> str:
    segs, _ = model.transcribe(audio_16k, language="th", beam_size=2, vad_filter=False)
    return " ".join(s.text.strip() for s in segs).strip()


class AdaptiveAudioPolicyNet(nn.Module):
    """Tiny causal MLP (16 -> 32 -> 16 -> 5, ~1.2K params, <0.1ms ONNX inference)."""

    def __init__(self):
        super().__init__()
        self.net = nn.Sequential(
            nn.Linear(FEATURE_DIM, 32),
            nn.ReLU(),
            nn.Linear(32, 16),
            nn.ReLU(),
            nn.Linear(16, OUTPUT_DIM),
            nn.Sigmoid(),
        )

    def forward(self, x):
        return self.net(x)


def target_db_to_norm(db: float) -> float:
    # Maps [-20 dBFS .. -10 dBFS] -> [0.0 .. 1.0]
    return float(np.clip((db + 20.0) / 10.0, 0.0, 1.0))


def norm_to_target_db(norm: float) -> float:
    return float(-20.0 + np.clip(norm, 0.0, 1.0) * 10.0)


def oracle_search_on_train(df: DeepFilterV3Onnx, asr_oracle: WhisperModel):
    """Find empirical best DSP config per utterance on Set 1 (across phone, bluetooth, g1)."""
    cache_path = LOG_DIR / "oracle_cache.npz"
    if cache_path.exists():
        data = np.load(str(cache_path))
        X, Y = data["X"], data["Y"]
        print(f"[CACHE] Loaded cached oracle dataset: X={X.shape}, Y={Y.shape}", flush=True)
        write_status("oracle_search", "cached", len(X), len(X), "Loaded cached oracle dataset")
        return X, Y

    train_wav = read_wav_16k(BASE_DIR / "trimmed_set1_train.wav")
    train_meta = json.loads((BASE_DIR / "trimmed_set1_train.json").read_text(encoding="utf-8"))
    utterances = train_meta["utterances"]

    # Candidate DSP grid: (high_pass, df_strength, target_speech_db)
    candidates = [
        (False, 0.00, -16.0),
        (False, 0.25, -16.0),
        (False, 0.50, -16.0),
        (True,  0.30, -16.0),
        (True,  0.55, -14.0),
        (True,  0.80, -14.0),
        (True,  0.95, -12.0),
    ]

    rng = np.random.default_rng(42)
    X_list = []
    Y_list = []

    print(f"\n=== Oracle Search on Set 1 ({len(utterances)} utterances x 3 mics) ===", flush=True)
    for u_idx, u in enumerate(utterances):
        s_idx = int(round(u["start"] * SR_16K))
        e_idx = int(round(u["end"] * SR_16K))
        base_chunk = train_wav[s_idx:e_idx]
        ref_text = u["text"]
        env = u["environment"]

        # Pre-compute DF once for phone (and apply per mic)
        for mic in ("phone", "bluetooth", "g1"):
            mic_audio = simulate_mic_profile(base_chunk, mic, rng=rng)
            hp_audio = apply_highpass_16k(mic_audio)
            df_raw = df.enhance_16k(mic_audio)
            df_hp = df.enhance_16k(hp_audio)

            best_score = 999.0
            best_cfg = candidates[1]
            best_cer = 1.0

            for hp_on, df_s, tgt_db in candidates:
                src = hp_audio if hp_on else mic_audio
                enh = df_hp if hp_on else df_raw
                blended = (1.0 - df_s) * src + df_s * enh
                out_audio, _ = apply_agc_and_soft_limit(mic_audio, blended, target_speech_db=tgt_db, mic=mic)
                hyp = transcribe_array(asr_oracle, out_audio)
                cer = thai_cer(ref_text, hyp)
                # Tiny tie-breaker preferring lighter filtering when CER is equal
                score = cer + 0.015 * df_s + (0.005 if hp_on else 0.0)
                if score < best_score:
                    best_score = score
                    best_cfg = (hp_on, df_s, tgt_db)
                    best_cer = cer

            hp_on, df_s, tgt_db = best_cfg
            clarity = float(np.clip(1.0 - best_cer, 0.0, 1.0))

            if mic == "phone":
                print(
                    f"  [{u_idx+1:02d}/{len(utterances)}] {env:14s} | best: hp={int(hp_on)} df={df_s:.2f} tgt={tgt_db:.0f}dB | CER={best_cer*100:.1f}%",
                    flush=True,
                )
                write_status(
                    "oracle_search",
                    "running",
                    done=u_idx + 1,
                    total=len(utterances),
                    message=f"{env}: hp={int(hp_on)} df={df_s:.2f} tgt={tgt_db:.0f}dB",
                    best_cer=round(best_cer, 4),
                    best_cfg=f"hp={int(hp_on)} df={df_s:.2f} tgt={tgt_db:.0f}dB",
                )

            # Generate causal 100ms training frames (plus volume-shifted augmentations!)
            for vol_db in (0.0, -9.0, 4.0):
                vol_scale = 10.0 ** (vol_db / 20.0)
                aug_raw = np.clip(mic_audio * vol_scale, -1.0, 1.0)
                aug_src = apply_highpass_16k(aug_raw) if hp_on else aug_raw
                aug_enh = (df_hp if hp_on else df_raw) * vol_scale
                aug_post = np.clip((1.0 - df_s) * aug_src + df_s * aug_enh, -1.0, 1.0)
                _, lim_hits = apply_agc_and_soft_limit(aug_raw, aug_post, target_speech_db=tgt_db, mic=mic)

                extractor = CausalFeatureExtractor(mic=mic)
                frame_len = int(0.1 * SR_16K)
                n_frames = len(aug_raw) // frame_len
                # Active speech region is inside [0.45s .. dur - 0.45s] (since trimmed chunks have 0.45s padding)
                for f_i in range(n_frames):
                    fs = f_i * frame_len
                    fe = fs + frame_len
                    rf = aug_raw[fs:fe]
                    pf = aug_post[fs:fe]
                    p_db = compute_rms_db(pf)
                    lim = lim_hits[f_i] if f_i < len(lim_hits) else 0.0
                    feat = extractor.extract_frame(rf, p_db, lim)

                    t_sec = (f_i + 0.5) * 0.1
                    dur_sec = len(aug_raw) / SR_16K
                    is_speech = 1.0 if (0.35 <= t_sec <= max(0.5, dur_sec - 0.35)) else 0.0

                    target = np.array(
                        [
                            df_s,
                            1.0 if hp_on else 0.0,
                            target_db_to_norm(tgt_db),
                            is_speech,
                            clarity if is_speech > 0.5 else 0.2,
                        ],
                        dtype=np.float32,
                    )
                    X_list.append(feat)
                    Y_list.append(target)

                    # Update causal recurrence state (with slight noise for closed-loop robustness)
                    extractor.prev_df = float(np.clip(df_s + rng.normal(0, 0.05), 0.0, 1.0))
                    extractor.prev_gain_norm = float(np.clip(target_db_to_norm(tgt_db) + rng.normal(0, 0.05), 0.0, 1.0))
                    extractor.prev_gate = is_speech

    # Add negative (pure non-speech / gap / music-only) frames from full baseline Set 1 so speech gate learns clean 0s!
    full_wav = read_wav_16k(BASE_DIR / "baseline_thai_mix_16k.wav")
    full_meta = json.loads((BASE_DIR / "baseline_thai_mix.json").read_text(encoding="utf-8"))
    speech_intervals = [(c["start"] - 0.2, c["end"] + 0.2) for c in full_meta["transcript"]]

    frame_len = int(0.1 * SR_16K)
    for mic in ("phone", "bluetooth", "g1"):
        mic_full = simulate_mic_profile(full_wav, mic, rng=rng)
        extractor = CausalFeatureExtractor(mic=mic)
        n_frames = len(mic_full) // frame_len
        for f_i in range(n_frames):
            t_sec = (f_i + 0.5) * 0.1
            in_speech = any(s <= t_sec <= e for s, e in speech_intervals)
            rf = mic_full[f_i * frame_len : (f_i + 1) * frame_len]
            feat = extractor.extract_frame(rf, compute_rms_db(rf) - 3.0, 0.0)
            if not in_speech:
                # Non-speech frame: gate=0, moderate denoising standby
                target = np.array([0.50, 1.0, target_db_to_norm(-16.0), 0.0, 0.1], dtype=np.float32)
                X_list.append(feat)
                Y_list.append(target)
                extractor.prev_gate = 0.0
            else:
                extractor.prev_gate = 1.0

    X = np.stack(X_list, axis=0)
    Y = np.stack(Y_list, axis=0)
    np.savez_compressed(str(LOG_DIR / "oracle_cache.npz"), X=X, Y=Y)
    print(f"[OK] Built & cached causal training dataset: X={X.shape}, Y={Y.shape}", flush=True)
    return X, Y


def train_and_export_onnx(X: np.ndarray, Y: np.ndarray) -> Path:
    torch.manual_seed(42)
    idx = np.random.default_rng(42).permutation(len(X))
    X, Y = X[idx], Y[idx]

    n_val = max(1, int(0.15 * len(X)))
    X_tr, Y_tr = torch.from_numpy(X[n_val:]), torch.from_numpy(Y[n_val:])
    X_va, Y_va = torch.from_numpy(X[:n_val]), torch.from_numpy(Y[:n_val])

    model = AdaptiveAudioPolicyNet()
    opt = torch.optim.AdamW(model.parameters(), lr=3e-3, weight_decay=1e-4)
    huber = nn.SmoothL1Loss()
    bce = nn.BCELoss()

    batch_size = 128
    best_loss = 999.0
    best_state = None

    for epoch in range(1, 61):
        model.train()
        perm = torch.randperm(len(X_tr))
        for i in range(0, len(X_tr), batch_size):
            b = perm[i : i + batch_size]
            xb, yb = X_tr[b], Y_tr[b]
            pred = model(xb)
            loss = (
                huber(pred[:, 0], yb[:, 0])        # df_strength
                + 0.6 * bce(pred[:, 1], yb[:, 1])  # hp_on
                + huber(pred[:, 2], yb[:, 2])      # target_db_norm
                + 1.5 * bce(pred[:, 3], yb[:, 3])  # speech_gate (weighted higher!)
                + 0.5 * huber(pred[:, 4], yb[:, 4])  # clarity_score
            )
            opt.zero_grad()
            loss.backward()
            opt.step()

        model.eval()
        with torch.no_grad():
            vp = model(X_va)
            vloss = float(
                huber(vp[:, 0], Y_va[:, 0])
                + 0.6 * bce(vp[:, 1], Y_va[:, 1])
                + huber(vp[:, 2], Y_va[:, 2])
                + 1.5 * bce(vp[:, 3], Y_va[:, 3])
                + 0.5 * huber(vp[:, 4], Y_va[:, 4])
            )
            if vloss < best_loss:
                best_loss = vloss
                best_state = {k: v.clone() for k, v in model.state_dict().items()}
        if epoch % 15 == 0:
            gate_acc = float(((vp[:, 3] >= 0.5).float() == Y_va[:, 3]).float().mean())
            print(f"  Epoch {epoch:02d}/60 | val_loss={vloss:.4f} | speech_gate_acc={gate_acc*100:.1f}%", flush=True)

    model.load_state_dict(best_state)
    model.eval()

    onnx_path = MODELS_DIR / "adaptive_audio_policy.onnx"
    dummy = torch.zeros(1, FEATURE_DIM, dtype=torch.float32)
    torch.onnx.export(
        model,
        dummy,
        str(onnx_path),
        input_names=["audio_features"],
        output_names=["dsp_policy"],
        dynamic_axes={"audio_features": {0: "batch"}, "dsp_policy": {0: "batch"}},
        opset_version=13,
    )
    onnx.checker.check_model(onnx.load(str(onnx_path)))
    print(f"[OK] Exported {onnx_path} ({onnx_path.stat().st_size / 1024:.1f} KB)", flush=True)
    return onnx_path


def evaluate_closed_loop_set2(onnx_path: Path, df: DeepFilterV3Onnx, asr_eval: WhisperModel):
    """Closed-loop rollout benchmark on held-out Set 2 (unseen speakers & environments!)."""
    val_wav = read_wav_16k(BASE_DIR / "baseline_thai_mix_2_16k.wav")
    val_meta = json.loads((BASE_DIR / "baseline_thai_mix_2.json").read_text(encoding="utf-8"))
    ref_full = " ".join(c["text"] for c in val_meta["transcript"])

    sess = ort.InferenceSession(str(onnx_path), providers=["CPUExecutionProvider"])

    print("\n=== Closed-Loop Benchmark on HELD-OUT Set 2 (Unseen 4 Clips) ===", flush=True)
    for mic in ("phone", "g1"):
        mic_audio = simulate_mic_profile(val_wav, mic, rng=np.random.default_rng(7))
        hp_audio = apply_highpass_16k(mic_audio)
        df_raw = df.enhance_16k(mic_audio)
        df_hp = df.enhance_16k(hp_audio)

        # 1. Raw unprocessed (100% sent)
        hyp_raw = transcribe_array(asr_eval, mic_audio)
        cer_raw = thai_cer(ref_full, hyp_raw)

        # 2. Current hand-tuned baseline (fixed DF=0.33 + SpeechGatedAGC -16 dBFS, 100% sent)
        base_post = 0.67 * mic_audio + 0.33 * df_raw
        base_out, _ = apply_agc_and_soft_limit(mic_audio, base_post, target_speech_db=-16.0, mic=mic)
        hyp_base = transcribe_array(asr_eval, base_out)
        cer_base = thai_cer(ref_full, hyp_base)

        # 3. Trained ONNX Policy in TRUE CLOSED LOOP (100ms causal frames + 400ms pre-roll gate)
        frame_len = int(0.1 * SR_16K)
        n_frames = len(mic_audio) // frame_len
        extractor = CausalFeatureExtractor(mic=mic)
        policy_post = np.zeros_like(mic_audio)
        gate_probs = np.zeros(n_frames, dtype=np.float32)
        target_dbs = np.full(n_frames, -16.0, dtype=np.float32)

        prev_post_db = -60.0
        prev_lim = 0.0
        t0 = time.perf_counter()
        for f_i in range(n_frames):
            s = f_i * frame_len
            e = s + frame_len
            rf = mic_audio[s:e]
            feat = extractor.extract_frame(rf, prev_post_db, prev_lim)
            out = sess.run(["dsp_policy"], {"audio_features": feat[None, :]})[0][0]
            df_s, hp_p, tgt_norm, gate_p, _ = [float(v) for v in out]

            # Smooth slew-rate limiting (no harsh clicks!)
            smooth_df = 0.45 * df_s + 0.55 * extractor.prev_df
            hp_on = hp_p >= 0.5
            tgt_db = norm_to_target_db(tgt_norm)

            src_f = hp_audio[s:e] if hp_on else rf
            enh_f = df_hp[s:e] if hp_on else df_raw[s:e]
            pf = (1.0 - smooth_df) * src_f + smooth_df * enh_f
            policy_post[s:e] = pf

            prev_post_db = compute_rms_db(pf)
            gate_probs[f_i] = gate_p
            target_dbs[f_i] = tgt_db
            extractor.prev_df = smooth_df
            extractor.prev_gain_norm = tgt_norm
            extractor.prev_gate = gate_p

        infer_ms = (time.perf_counter() - t0) * 1000.0 / max(n_frames, 1)
        avg_tgt_db = float(np.mean(target_dbs))
        policy_agc, _ = apply_agc_and_soft_limit(mic_audio, policy_post, target_speech_db=avg_tgt_db, mic=mic)
        policy_gated, sent_ratio, _ = apply_speech_gate_with_preroll(policy_agc, gate_probs)

        hyp_pol_full = transcribe_array(asr_eval, policy_agc)
        cer_pol_full = thai_cer(ref_full, hyp_pol_full)

        hyp_pol_gated = transcribe_array(asr_eval, policy_gated)
        cer_pol_gated = thai_cer(ref_full, hyp_pol_gated)

        print(f"\n--- Mic Profile: {mic.upper()} (ONNX avg latency: {infer_ms:.3f} ms/frame) ---")
        print(f"  1. Raw Unprocessed       : Thai CER = {cer_raw*100:5.1f}% | Audio Sent = 100.0%")
        print(f"  2. Hand-Tuned Baseline   : Thai CER = {cer_base*100:5.1f}% | Audio Sent = 100.0%")
        print(f"  3. ONNX Policy (Full)    : Thai CER = {cer_pol_full*100:5.1f}% | Audio Sent = 100.0%")
        print(f"  4. ONNX Policy + PreRoll : Thai CER = {cer_pol_gated*100:5.1f}% | Audio Sent = {sent_ratio*100:5.1f}%")
        append_run(f"set2_{mic}_raw", cer_raw, 100.0, "unprocessed")
        append_run(f"set2_{mic}_baseline", cer_base, 100.0, "hand-tuned DF=0.33")
        append_run(f"set2_{mic}_onnx_full", cer_pol_full, 100.0, f"{infer_ms:.3f}ms/f")
        append_run(f"set2_{mic}_onnx_gated", cer_pol_gated, sent_ratio * 100.0, f"{infer_ms:.3f}ms/f")
    write_status("done", "completed", 1, 1, "Set 2 closed-loop evaluation finished")


def main():
    df = DeepFilterV3Onnx()
    print("Loading faster-whisper 'base' (oracle search) & 'small' (held-out eval)...", flush=True)
    asr_oracle = WhisperModel("base", device="cpu", compute_type="int8")
    X, Y = oracle_search_on_train(df, asr_oracle)
    onnx_path = train_and_export_onnx(X, Y)

    asr_eval = WhisperModel("small", device="cpu", compute_type="int8")
    evaluate_closed_loop_set2(onnx_path, df, asr_eval)


if __name__ == "__main__":
    main()
