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
    SileroVadOnnx,
    apply_agc_and_soft_limit,
    apply_highpass_16k,
    apply_speech_gate_with_preroll,
    compute_rms_db,
    simulate_mic_profile,
)

DATA_DIR = Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\data")
CORPUS_DIR = DATA_DIR / "corpus"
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


def mix_at_snr(clean: np.ndarray, noise_bed: np.ndarray, snr_db: float, rng: np.random.Generator) -> np.ndarray:
    if len(noise_bed) < len(clean):
        reps = (len(clean) // len(noise_bed)) + 2
        noise_bed = np.tile(noise_bed, reps)
    start = int(rng.integers(0, len(noise_bed) - len(clean)))
    n_seg = noise_bed[start : start + len(clean)]
    c_rms = float(np.sqrt(np.mean(clean ** 2))) + 1e-8
    n_rms = float(np.sqrt(np.mean(n_seg ** 2))) + 1e-8
    target_n_rms = c_rms / (10.0 ** (snr_db / 20.0))
    mixed = clean + n_seg * (target_n_rms / n_rms)
    return np.clip(mixed, -0.98, 0.98).astype(np.float32)


def target_db_to_norm(db: float) -> float:
    return float(np.clip((db + 20.0) / 10.0, 0.0, 1.0))


def norm_to_target_db(norm: float) -> float:
    return float(-20.0 + np.clip(norm, 0.0, 1.0) * 10.0)


class AdaptiveAudioPolicyNet(nn.Module):
    """Tiny causal MLP (17 -> 32 -> 16 -> 4, ~1.2K params, <0.1ms ONNX inference)."""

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


def build_synthetic_oracle_dataset(df: DeepFilterV3Onnx, vad: SileroVadOnnx, asr_oracle: WhisperModel):
    cache_path = LOG_DIR / "silero_oracle_cache.npz"
    if cache_path.exists():
        d = np.load(str(cache_path))
        print(f"[CACHE] Loaded {cache_path.name}: X={d['X'].shape}, Y={d['Y'].shape}", flush=True)
        return d["X"], d["Y"]

    manifest = json.loads((CORPUS_DIR / "corpus_manifest.json").read_text(encoding="utf-8"))
    utterances = manifest["utterances"]
    noise_beds = {k: read_wav_16k(Path(p)) for k, p in manifest["noise_beds"].items()}

    # Diverse synthetic conditions: (env_type, snr_db)
    conditions = [
        ("quiet", 35.0),
        ("street", 10.0),
        ("street", 2.0),
        ("cafe", 8.0),
        ("cafe", 1.0),
        ("music", 8.0),
        ("music", 0.0),
    ]
    candidates = [
        (False, 0.00, -16.0),
        (False, 0.25, -16.0),
        (False, 0.50, -16.0),
        (True,  0.35, -14.0),
        (True,  0.65, -14.0),
        (True,  0.90, -12.0),
    ]

    rng = np.random.default_rng(42)
    # Sample up to 12 diverse utterances across speakers for fast oracle labeling (~5-7 mins total)
    step = max(1, len(utterances) // 12)
    selected_utts = utterances[::step][:12]
    total_jobs = len(selected_utts) * len(conditions)

    X_list, Y_list = [], []
    job_i = 0

    print(f"\n=== Synthetic SNR Oracle Search ({len(selected_utts)} utterances x {len(conditions)} conditions) ===", flush=True)
    for u in selected_utts:
        clean = read_wav_16k(Path(u["wav"]))
        ref_text = u["text"]

        for env_type, snr_db in conditions:
            job_i += 1
            mixed = clean.copy() if env_type == "quiet" else mix_at_snr(clean, noise_beds[env_type], snr_db, rng)

            # Evaluate oracle on phone (primary) then generalize features across phone + bluetooth + g1
            hp_audio = apply_highpass_16k(mixed)
            df_raw = df.enhance_16k(mixed)
            df_hp = df.enhance_16k(hp_audio)

            best_score = 999.0
            best_cfg = candidates[1]
            best_cer = 1.0

            for hp_on, df_s, tgt_db in candidates:
                src = hp_audio if hp_on else mixed
                enh = df_hp if hp_on else df_raw
                blended = (1.0 - df_s) * src + df_s * enh
                out_audio, _ = apply_agc_and_soft_limit(mixed, blended, target_speech_db=tgt_db, mic="phone")
                hyp = transcribe_array(asr_oracle, out_audio)
                cer = thai_cer(ref_text, hyp)
                score = cer + 0.015 * df_s + (0.005 if hp_on else 0.0)
                if score < best_score:
                    best_score = score
                    best_cfg = (hp_on, df_s, tgt_db)
                    best_cer = cer

            hp_on, df_s, tgt_db = best_cfg
            clarity = float(np.clip(1.0 - best_cer, 0.0, 1.0))

            write_status(
                "synthetic_oracle",
                "running",
                done=job_i,
                total=total_jobs,
                message=f"{u['id']} {env_type}@{snr_db:.0f}dB -> hp={int(hp_on)} df={df_s:.2f} tgt={tgt_db:.0f}dB",
                best_cer=round(best_cer, 4),
                best_cfg=f"hp={int(hp_on)} df={df_s:.2f} tgt={tgt_db:.0f}dB",
            )
            if job_i % 7 == 0 or job_i == 1:
                print(
                    f"  [{job_i:02d}/{total_jobs}] {u['id']} {env_type:6s} SNR={snr_db:4.0f}dB | hp={int(hp_on)} df={df_s:.2f} tgt={tgt_db:.0f}dB | CER={best_cer*100:.1f}%",
                    flush=True,
                )

            # Extract causal 100ms training frames across all 3 mics + volume shifts!
            for mic in ("phone", "bluetooth", "g1"):
                mic_sig = simulate_mic_profile(mixed, mic, rng=rng)
                for vol_db in (0.0, -10.0, 4.0):
                    scale = 10.0 ** (vol_db / 20.0)
                    aug_raw = np.clip(mic_sig * scale, -1.0, 1.0)
                    silero_probs = vad.probs_100ms(aug_raw)

                    aug_src = apply_highpass_16k(aug_raw) if hp_on else aug_raw
                    # Scale df estimate smoothly for fast feature extraction
                    aug_post = np.clip((1.0 - df_s) * aug_src + df_s * (aug_src * 0.85), -1.0, 1.0)
                    _, lim_hits = apply_agc_and_soft_limit(aug_raw, aug_post, target_speech_db=tgt_db, mic=mic)

                    extractor = CausalFeatureExtractor(mic=mic)
                    frame_len = int(0.1 * SR_16K)
                    n_frames = len(aug_raw) // frame_len
                    for f_i in range(n_frames):
                        rf = aug_raw[f_i * frame_len : (f_i + 1) * frame_len]
                        pf = aug_post[f_i * frame_len : (f_i + 1) * frame_len]
                        sp = float(silero_probs[f_i]) if f_i < len(silero_probs) else 0.0
                        lim = lim_hits[f_i] if f_i < len(lim_hits) else 0.0
                        feat = extractor.extract_frame(rf, compute_rms_db(pf), lim, silero_speech_prob=sp)

                        target = np.array(
                            [df_s, 1.0 if hp_on else 0.0, target_db_to_norm(tgt_db), clarity],
                            dtype=np.float32,
                        )
                        X_list.append(feat)
                        Y_list.append(target)

                        extractor.prev_df = float(np.clip(df_s + rng.normal(0, 0.05), 0.0, 1.0))
                        extractor.prev_gain_norm = float(np.clip(target_db_to_norm(tgt_db) + rng.normal(0, 0.05), 0.0, 1.0))
                        extractor.prev_gate = sp

    X = np.stack(X_list, axis=0)
    Y = np.stack(Y_list, axis=0)
    np.savez_compressed(str(cache_path), X=X, Y=Y)
    print(f"[OK] Cached synthetic oracle dataset: X={X.shape}, Y={Y.shape}", flush=True)
    return X, Y


def train_and_export(X: np.ndarray, Y: np.ndarray) -> Path:
    torch.manual_seed(42)
    perm = np.random.default_rng(42).permutation(len(X))
    X, Y = X[perm], Y[perm]
    n_val = max(1, int(0.15 * len(X)))

    X_tr, Y_tr = torch.from_numpy(X[n_val:]), torch.from_numpy(Y[n_val:])
    X_va, Y_va = torch.from_numpy(X[:n_val]), torch.from_numpy(Y[:n_val])

    model = AdaptiveAudioPolicyNet()
    opt = torch.optim.AdamW(model.parameters(), lr=3e-3, weight_decay=1e-4)
    huber = nn.SmoothL1Loss()
    bce = nn.BCELoss()

    best_loss = 999.0
    best_state = None
    for epoch in range(1, 61):
        model.train()
        idx = torch.randperm(len(X_tr))
        for i in range(0, len(X_tr), 256):
            b = idx[i : i + 256]
            p = model(X_tr[b])
            yb = Y_tr[b]
            loss = huber(p[:, 0], yb[:, 0]) + 0.6 * bce(p[:, 1], yb[:, 1]) + huber(p[:, 2], yb[:, 2]) + 0.5 * huber(p[:, 3], yb[:, 3])
            opt.zero_grad()
            loss.backward()
            opt.step()

        model.eval()
        with torch.no_grad():
            vp = model(X_va)
            vloss = float(huber(vp[:, 0], Y_va[:, 0]) + 0.6 * bce(vp[:, 1], Y_va[:, 1]) + huber(vp[:, 2], Y_va[:, 2]) + 0.5 * huber(vp[:, 3], Y_va[:, 3]))
            if vloss < best_loss:
                best_loss = vloss
                best_state = {k: v.clone() for k, v in model.state_dict().items()}
        if epoch % 20 == 0:
            print(f"  Epoch {epoch:02d}/60 | val_loss={vloss:.4f}", flush=True)

    model.load_state_dict(best_state)
    model.eval()

    onnx_path = MODELS_DIR / "adaptive_audio_policy.onnx"
    torch.onnx.export(
        model,
        torch.zeros(1, FEATURE_DIM, dtype=torch.float32),
        str(onnx_path),
        input_names=["audio_features"],
        output_names=["dsp_policy"],
        dynamic_axes={"audio_features": {0: "batch"}, "dsp_policy": {0: "batch"}},
        opset_version=13,
        dynamo=False,
    )
    onnx.checker.check_model(onnx.load(str(onnx_path)))
    print(f"[OK] Exported {onnx_path} ({onnx_path.stat().st_size / 1024:.1f} KB)", flush=True)
    return onnx_path


def evaluate_real_benchmarks(onnx_path: Path, df: DeepFilterV3Onnx, vad: SileroVadOnnx, asr_eval: WhisperModel):
    sess = ort.InferenceSession(str(onnx_path), providers=["CPUExecutionProvider"])

    for set_name in ("baseline_thai_mix", "baseline_thai_mix_2"):
        wav = read_wav_16k(DATA_DIR / f"{set_name}_16k.wav")
        meta = json.loads((DATA_DIR / f"{set_name}.json").read_text(encoding="utf-8"))
        ref_full = " ".join(c["text"] for c in meta["transcript"])

        print(f"\n=== REAL-WORLD CLOSED-LOOP BENCHMARK: {set_name} ===", flush=True)
        for mic in ("phone", "bluetooth"):
            mic_audio = simulate_mic_profile(wav, mic, rng=np.random.default_rng(7))
            hp_audio = apply_highpass_16k(mic_audio)
            df_raw = df.enhance_16k(mic_audio)
            df_hp = df.enhance_16k(hp_audio)
            silero_probs = vad.probs_100ms(mic_audio)

            cer_raw = thai_cer(ref_full, transcribe_array(asr_eval, mic_audio))

            base_post = 0.67 * mic_audio + 0.33 * df_raw
            base_out, _ = apply_agc_and_soft_limit(mic_audio, base_post, target_speech_db=-16.0, mic=mic)
            cer_base = thai_cer(ref_full, transcribe_array(asr_eval, base_out))

            # Closed-loop Causal ONNX Policy + Silero VAD v5 Pre-Roll Gate
            frame_len = int(0.1 * SR_16K)
            n_frames = len(mic_audio) // frame_len
            extractor = CausalFeatureExtractor(mic=mic)
            policy_post = np.zeros_like(mic_audio)
            target_dbs = np.full(n_frames, -16.0, dtype=np.float32)

            prev_post_db = -60.0
            t0 = time.perf_counter()
            for f_i in range(n_frames):
                s, e = f_i * frame_len, (f_i + 1) * frame_len
                rf = mic_audio[s:e]
                sp = float(silero_probs[f_i]) if f_i < len(silero_probs) else 0.0
                feat = extractor.extract_frame(rf, prev_post_db, 0.0, silero_speech_prob=sp)
                df_s, hp_p, tgt_norm, _ = [float(v) for v in sess.run(["dsp_policy"], {"audio_features": feat[None, :]})[0][0]]

                smooth_df = 0.45 * df_s + 0.55 * extractor.prev_df
                hp_on = hp_p >= 0.5
                src_f = hp_audio[s:e] if hp_on else rf
                enh_f = df_hp[s:e] if hp_on else df_raw[s:e]
                pf = (1.0 - smooth_df) * src_f + smooth_df * enh_f
                policy_post[s:e] = pf

                prev_post_db = compute_rms_db(pf)
                target_dbs[f_i] = norm_to_target_db(tgt_norm)
                extractor.prev_df = smooth_df
                extractor.prev_gain_norm = tgt_norm
                extractor.prev_gate = sp

            infer_ms = (time.perf_counter() - t0) * 1000.0 / max(n_frames, 1)
            policy_agc, _ = apply_agc_and_soft_limit(mic_audio, policy_post, target_speech_db=float(np.mean(target_dbs)), mic=mic)
            policy_gated, sent_ratio, _ = apply_speech_gate_with_preroll(
                policy_agc, silero_probs, open_thresh=0.45, close_thresh=0.25, preroll_frames=4, hangover_frames=5
            )

            cer_pol_full = thai_cer(ref_full, transcribe_array(asr_eval, policy_agc))
            cer_pol_gated = thai_cer(ref_full, transcribe_array(asr_eval, policy_gated))

            print(f"  [{mic.upper():9s} | {infer_ms:.3f} ms/frame]")
            print(f"    Raw Unprocessed         : Thai CER = {cer_raw*100:5.1f}% | Sent = 100.0%")
            print(f"    Current Baseline        : Thai CER = {cer_base*100:5.1f}% | Sent = 100.0%")
            print(f"    ONNX Policy (Full)      : Thai CER = {cer_pol_full*100:5.1f}% | Sent = 100.0%")
            print(f"    ONNX + Silero PreRoll   : Thai CER = {cer_pol_gated*100:5.1f}% | Sent = {sent_ratio*100:5.1f}%")
            append_run(f"{set_name}_{mic}_baseline", cer_base, 100.0, "DF=0.33")
            append_run(f"{set_name}_{mic}_onnx_silero", cer_pol_gated, sent_ratio * 100.0, f"{infer_ms:.3f}ms/f")

    write_status("done", "completed", 1, 1, "Silero + Causal ONNX Policy trained and benchmarked on Sets 1 & 2")


def main():
    df = DeepFilterV3Onnx()
    vad = SileroVadOnnx()
    print("Loading faster-whisper 'base' (synthetic oracle) & 'small' (real benchmark)...", flush=True)
    asr_oracle = WhisperModel("base", device="cpu", compute_type="int8")
    X, Y = build_synthetic_oracle_dataset(df, vad, asr_oracle)
    onnx_path = train_and_export(X, Y)

    asr_eval = WhisperModel("small", device="cpu", compute_type="int8")
    evaluate_real_benchmarks(onnx_path, df, vad, asr_eval)


if __name__ == "__main__":
    main()
