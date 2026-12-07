import argparse
import json
import time
import wave
from pathlib import Path
import numpy as np
import onnxruntime as ort
from faster_whisper import WhisperModel

from dsp_core import (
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
from train_silero_policy import norm_to_target_db, normalize_thai

DATA_DIR = Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\data")
MODELS_DIR = Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\models")
LOG_DIR = Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\logs")
LOG_DIR.mkdir(parents=True, exist_ok=True)


def read_wav_16k(path: Path) -> np.ndarray:
    with wave.open(str(path), "rb") as wf:
        raw = wf.readframes(wf.getnframes())
    return np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0


def thai_edit_ops(ref: str, hyp: str) -> dict:
    """Returns exact Thai character substitutions, deletions, insertions, and CER."""
    r = normalize_thai(ref)
    h = normalize_thai(hyp)
    m, n = len(r), len(h)
    if m == 0:
        return {"cer": 0.0 if n == 0 else 1.0, "sub": 0, "del": 0, "ins": n, "ref_len": 0}

    dp = np.zeros((m + 1, n + 1), dtype=np.int32)
    op = np.zeros((m + 1, n + 1), dtype=np.int8)  # 0=match, 1=sub, 2=del, 3=ins
    for i in range(1, m + 1):
        dp[i, 0] = i
        op[i, 0] = 2
    for j in range(1, n + 1):
        dp[0, j] = j
        op[0, j] = 3

    for i in range(1, m + 1):
        rc = r[i - 1]
        for j in range(1, n + 1):
            if rc == h[j - 1]:
                dp[i, j] = dp[i - 1, j - 1]
                op[i, j] = 0
            else:
                sub_c = dp[i - 1, j - 1] + 1
                del_c = dp[i - 1, j] + 1
                ins_c = dp[i, j - 1] + 1
                best = min(sub_c, del_c, ins_c)
                dp[i, j] = best
                op[i, j] = 1 if best == sub_c else (2 if best == del_c else 3)

    i, j = m, n
    sub_n = del_n = ins_n = 0
    while i > 0 or j > 0:
        code = op[i, j]
        if code == 0:
            i -= 1
            j -= 1
        elif code == 1:
            sub_n += 1
            i -= 1
            j -= 1
        elif code == 2:
            del_n += 1
            i -= 1
        else:
            ins_n += 1
            j -= 1

    return {
        "cer": round((sub_n + del_n + ins_n) / float(m), 4),
        "sub": sub_n,
        "del": del_n,
        "ins": ins_n,
        "ref_len": m,
    }


def transcribe(model: WhisperModel, audio_16k: np.ndarray) -> str:
    segs, _ = model.transcribe(audio_16k, language="th", beam_size=2, vad_filter=False)
    return " ".join(s.text.strip() for s in segs).strip()


def env_bucket(env_name: str) -> str:
    if env_name.startswith("quiet"):
        return "quiet"
    if env_name.startswith("drama"):
        return "drama_music"
    if env_name.startswith("busy"):
        return "busy_street"
    return "cafe_chatter"


def run_policy_on_clip(
    clip_16k: np.ndarray,
    mic: str,
    df: DeepFilterV3Onnx,
    vad: SileroVadOnnx,
    sess: ort.InferenceSession,
    open_thresh: float = 0.45,
    close_thresh: float = 0.25,
):
    hp_audio = apply_highpass_16k(clip_16k)
    df_raw = df.enhance_16k(clip_16k)
    df_hp = df.enhance_16k(hp_audio)
    silero_probs = vad.probs_100ms(clip_16k)

    frame_len = int(0.1 * SR_16K)
    n_frames = len(clip_16k) // frame_len
    extractor = CausalFeatureExtractor(mic=mic)
    policy_post = np.zeros_like(clip_16k)
    dfs, hps, tgts = [], [], []
    prev_post_db = -60.0

    t0 = time.perf_counter()
    for f_i in range(n_frames):
        s, e = f_i * frame_len, (f_i + 1) * frame_len
        rf = clip_16k[s:e]
        sp = float(silero_probs[f_i]) if f_i < len(silero_probs) else 0.0
        feat = extractor.extract_frame(rf, prev_post_db, 0.0, silero_speech_prob=sp)
        df_s, hp_p, tgt_norm, _ = [float(v) for v in sess.run(["dsp_policy"], {"audio_features": feat[None, :]})[0][0]]

        smooth_df = 0.45 * df_s + 0.55 * extractor.prev_df
        hp_on = hp_p >= 0.5
        tgt_db = norm_to_target_db(tgt_norm)

        src_f = hp_audio[s:e] if hp_on else rf
        enh_f = df_hp[s:e] if hp_on else df_raw[s:e]
        pf = (1.0 - smooth_df) * src_f + smooth_df * enh_f
        policy_post[s:e] = pf

        prev_post_db = compute_rms_db(pf)
        dfs.append(smooth_df)
        hps.append(1.0 if hp_on else 0.0)
        tgts.append(tgt_db)
        extractor.prev_df = smooth_df
        extractor.prev_gain_norm = tgt_norm
        extractor.prev_gate = sp

    infer_ms = (time.perf_counter() - t0) * 1000.0 / max(n_frames, 1)
    avg_tgt = float(np.mean(tgts)) if tgts else -16.0
    agc_out, lim_hits = apply_agc_and_soft_limit(clip_16k, policy_post, target_speech_db=avg_tgt, mic=mic)
    gated_out, sent_ratio, _ = apply_speech_gate_with_preroll(
        agc_out, silero_probs, open_thresh=open_thresh, close_thresh=close_thresh, preroll_frames=4, hangover_frames=5
    )

    stats = {
        "avg_df": round(float(np.mean(dfs)) if dfs else 0.0, 3),
        "std_df": round(float(np.std(dfs)) if dfs else 0.0, 3),
        "hp_pct": round(100.0 * float(np.mean(hps)) if hps else 0.0, 1),
        "avg_tgt_db": round(avg_tgt, 1),
        "sent_pct": round(sent_ratio * 100.0, 1),
        "limiter_pct": round(100.0 * float(np.mean(lim_hits)) if lim_hits else 0.0, 2),
        "infer_ms": round(infer_ms, 3),
    }
    return agc_out, gated_out, stats


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run-id", default="v1-silero")
    parser.add_argument("--hypothesis", default="baseline Silero VAD v5 + 17-feat causal MLP")
    parser.add_argument("--mic", default="phone", choices=["phone", "bluetooth", "g1"])
    parser.add_argument("--model", default=str(MODELS_DIR / "adaptive_audio_policy.onnx"))
    args = parser.parse_args()

    df = DeepFilterV3Onnx()
    vad = SileroVadOnnx()
    sess = ort.InferenceSession(args.model, providers=["CPUExecutionProvider"])
    asr = WhisperModel("small", device="cpu", compute_type="int8")

    per_env = {}
    segment_reports = []

    for set_name in ("baseline_thai_mix", "baseline_thai_mix_2"):
        wav = read_wav_16k(DATA_DIR / f"{set_name}_16k.wav")
        meta = json.loads((DATA_DIR / f"{set_name}.json").read_text(encoding="utf-8"))
        mic_wav = simulate_mic_profile(wav, args.mic, rng=np.random.default_rng(7))

        for seg in meta["segments"]:
            cues = [c for c in meta["transcript"] if c["environment"] == seg["environment"]]
            if not cues:
                continue
            ref_txt = " ".join(c["text"] for c in cues).strip()
            s_idx = int(round(seg["start_sec"] * SR_16K))
            e_idx = int(round(seg["end_sec"] * SR_16K))
            clip = mic_wav[s_idx:e_idx]

            # Baseline hand-tuned DF=0.33
            df_only = df.enhance_16k(clip)
            base_out, _ = apply_agc_and_soft_limit(clip, 0.67 * clip + 0.33 * df_only, target_speech_db=-16.0, mic=args.mic)
            base_ops = thai_edit_ops(ref_txt, transcribe(asr, base_out))

            # ONNX Policy + Silero Pre-Roll
            _, gated_out, stats = run_policy_on_clip(clip, args.mic, df, vad, sess)
            hyp_pol = transcribe(asr, gated_out)
            pol_ops = thai_edit_ops(ref_txt, hyp_pol)

            bucket = env_bucket(seg["environment"])
            per_env.setdefault(bucket, []).append((base_ops["cer"], pol_ops["cer"], stats["sent_pct"], stats["avg_df"]))
            segment_reports.append({
                "set": set_name,
                "env": bucket,
                "base_cer": base_ops["cer"],
                "policy_cer": pol_ops["cer"],
                "delta_cer": round(pol_ops["cer"] - base_ops["cer"], 4),
                "ops": {"sub": pol_ops["sub"], "del": pol_ops["del"], "ins": pol_ops["ins"]},
                "stats": stats,
                "ref_preview": ref_txt[:90],
                "hyp_preview": hyp_pol[:90],
            })

    env_summary = {
        env: {
            "base_cer": round(float(np.mean([x[0] for x in vals])), 4),
            "policy_cer": round(float(np.mean([x[1] for x in vals])), 4),
            "sent_pct": round(float(np.mean([x[2] for x in vals])), 1),
            "avg_df": round(float(np.mean([x[3] for x in vals])), 3),
        }
        for env, vals in per_env.items()
    }

    set2_segs = [r for r in segment_reports if r["set"] == "baseline_thai_mix_2"]
    set2_base_cer = round(float(np.mean([r["base_cer"] for r in set2_segs])), 4) if set2_segs else 0.0
    set2_pol_cer = round(float(np.mean([r["policy_cer"] for r in set2_segs])), 4) if set2_segs else 0.0
    set2_sent = round(float(np.mean([r["stats"]["sent_pct"] for r in set2_segs])), 1) if set2_segs else 100.0

    worst = sorted(segment_reports, key=lambda r: r["policy_cer"], reverse=True)[:5]

    diag = {
        "run_id": args.run_id,
        "mic": args.mic,
        "hypothesis": args.hypothesis,
        "set2_summary": {
            "base_cer": set2_base_cer,
            "policy_cer": set2_pol_cer,
            "delta_cer": round(set2_pol_cer - set2_base_cer, 4),
            "sent_pct": set2_sent,
        },
        "cer_by_env": env_summary,
        "worst_segments": worst,
    }
    diag_path = LOG_DIR / "diagnostics.json"
    diag_path.write_text(json.dumps(diag, ensure_ascii=False, indent=2), encoding="utf-8")

    with (LOG_DIR / "experiments.jsonl").open("a", encoding="utf-8") as f:
        f.write(json.dumps({
            "id": args.run_id,
            "mic": args.mic,
            "hypothesis": args.hypothesis,
            "set2_base_cer": set2_base_cer,
            "set2_cer": set2_pol_cer,
            "delta_cer": round(set2_pol_cer - set2_base_cer, 4),
            "sent_pct": set2_sent,
            "cer_by_env": {k: v["policy_cer"] for k, v in env_summary.items()},
        }, ensure_ascii=False) + "\n")

    print(json.dumps(diag["set2_summary"], indent=2))
    print("PER ENV:", json.dumps(env_summary, indent=2))


if __name__ == "__main__":
    main()
