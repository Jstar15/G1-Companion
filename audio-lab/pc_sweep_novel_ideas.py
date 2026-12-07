"""PC-only Creative ASR Research Sweep: B17, B18, B19 (One-At-A-Time).

Evaluates 3 genuinely orthogonal ideas against the Pixel 7 Champion (`80ee5c7`):
  - `sherpa-onnx-zipformer-thai-2024-06-20` INT8
    (`modified_beam_search`, `max_active_paths=4`, `blank_penalty=0.5`,
     `VAD_THRESHOLD=0.45`, `PRE_ROLL=4000`, `HANGOVER=5600`, `MAX_UTT=112000`)
  - Quantized `v3d` Multi-Knob ONNX Policy (`models/adaptive_audio_policy_v3.onnx`)
    mirroring `NeuralAdaptiveAudioEngine.kt` (`80ee5c7`)
  - AGC (`target_speech_db=-16.0`, `maxRiseDbPerSec=15.0`)

Tested on BOTH:
  1. `data/set4_hard_stress_manifest.json` (Hard Stress Core)
  2. `data/set4_fresh_manifest.json`       (Clean/Moderate Generalization Guard)

Experiments (strictly one variable at a time vs baseline):
  - B17: Energy-Dip / Soft-Pause Smart Utterance Splitting vs fixed 7.0s & 10.0s
  - B18: Beam Width (`[4, 6, 8]`) x Blank Penalty (`[0.25, 0.50, 0.75, 1.00]`) + exact decode RTF/ms
  - B19: Mild Pre-Emphasis (`alpha in [0.15, 0.30, 0.50]`) & Soft Downward Compression (`2:1` above `-24 dBFS`)
"""
from __future__ import annotations

import json
import math
import sys
import time
from concurrent.futures import ProcessPoolExecutor, as_completed
from dataclasses import dataclass
from pathlib import Path
from typing import Callable

import numpy as np
import onnxruntime as ort
from scipy import signal

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

from dsp_core import SR_16K, SileroVadOnnx, compute_rms_db
from eval_offline_thai_asr import load_audio_16k
from pc_sweep_dsp import (
    DeepFilter48kRunner,
    apply_causal_dereverb_48k,
    apply_hpf_48k,
    apply_vocal_eq_48k,
)
from pc_sweep_hard_stress import apply_agc_configurable
from pc_sweep_zipformer import (
    CHUNK_100MS,
    SILERO_VAD_PATH,
    SR,
    SileroVadMirror,
    build_recognizer,
)
from run_phone_benchmark import edit_ops
from train_v2_soda_policy import CausalFeatureExtractorV2

LAB_DIR = Path(__file__).resolve().parent
DATA_DIR = LAB_DIR / "data"
MODELS_DIR = LAB_DIR / "models"
LOGS_DIR = LAB_DIR / "logs"
LOGS_DIR.mkdir(parents=True, exist_ok=True)

V3D_ONNX_PATH = MODELS_DIR / "adaptive_audio_policy_v3.onnx"

HARD_MANIFEST_PATH = DATA_DIR / "set4_hard_stress_manifest.json"
FRESH_MANIFEST_PATH = DATA_DIR / "set4_fresh_manifest.json"

# Realistic live YAMNet priors matching train_v3_multiknob_policy.py
ENV_YAMNET_PRIORS: dict[str, tuple[float, float, float]] = {
    # Hard Stress
    "stress_noisy_short_phrases": (0.50, 0.08, 0.48),
    "stress_heavy_street":        (0.45, 0.05, 0.55),
    "stress_loud_cafe_chatter":   (0.60, 0.12, 0.38),
    "stress_distant_reverb":      (0.50, 0.05, 0.25),
    "stress_loud_music_bar":      (0.45, 0.55, 0.18),
    # Fresh Set 4
    "short_phrases":              (0.75, 0.04, 0.06),
    "quiet_convo":                (0.75, 0.04, 0.06),
    "busy_street":                (0.45, 0.05, 0.55),
    "cafe_music":                 (0.55, 0.25, 0.35),
    "reverb_drama":               (0.45, 0.50, 0.20),
}


def infer_v3d_quantized_policy(
    raw_16k: np.ndarray,
    sess: ort.InferenceSession,
    vad: SileroVadOnnx,
    yamnet_prior: tuple[float, float, float],
    max_df: float = 0.42,
) -> dict:
    """Exact mirror of NeuralAdaptiveAudioEngine.kt (commit 80ee5c7) quantized v3d policy."""
    frame_len = int(0.1 * SR_16K)
    mix_db = compute_rms_db(raw_16k)
    pre_g = float(np.clip(10.0 ** ((-22.0 - mix_db) / 20.0), 1.0, 18.0)) if -68.0 < mix_db < -24.0 else 1.0
    silero_probs = vad.probs_100ms(np.clip(raw_16k * pre_g, -1.0, 1.0))

    ext = CausalFeatureExtractorV2(mic="phone")
    n_frames = len(raw_16k) // frame_len
    yam = np.array(yamnet_prior, dtype=np.float32)

    env_df_ema = 0.24
    env_dr_ema = 0.45
    env_eq_ema = 0.0
    locked_df = 0.24
    locked_dr = 0.45
    locked_eq = 0.0
    hp_votes = 0
    ema_alpha = 0.05

    for i in range(n_frames):
        rf = raw_16k[i * frame_len : (i + 1) * frame_len]
        sp_p = float(silero_probs[i]) if i < len(silero_probs) else 0.0
        post_db = compute_rms_db(rf) - 1.5
        feat20 = ext.extract_frame(rf, post_db, 0.0, sp_p)
        feat23 = np.concatenate([feat20, yam]).astype(np.float32)[None, :]
        out = sess.run(["dsp_policy"], {"audio_features": feat23})[0][0]

        raw_df = float(np.clip(out[0], 0.0, max_df))
        hp_prob = float(np.clip(out[1], 0.0, 1.0))
        tgt_norm = float(np.clip(out[2], 0.0, 1.0))
        raw_dr = float(np.clip(out[4], 0.0, 0.85))
        raw_eq = float(np.clip(out[5], 0.0, 0.75))

        if hp_prob >= 0.5:
            hp_votes += 1

        frame_count = i + 1
        env_df_ema = float(np.clip(ema_alpha * raw_df + (1.0 - ema_alpha) * env_df_ema, 0.0, max_df))
        env_dr_ema = float(np.clip(ema_alpha * raw_dr + (1.0 - ema_alpha) * env_dr_ema, 0.0, 0.85))
        env_eq_ema = float(np.clip(ema_alpha * raw_eq + (1.0 - ema_alpha) * env_eq_ema, 0.0, 0.75))

        is_clean_pred = env_df_ema < 0.08 and env_dr_ema < 0.12
        can_switch = frame_count >= 20 and (sp_p < 0.35 or (is_clean_pred and sp_p < 0.65))
        if can_switch:
            if env_df_ema < 0.08:
                locked_df = 0.0
            elif env_df_ema < 0.19:
                locked_df = min(0.14, max_df)
            elif env_df_ema < 0.30:
                locked_df = min(0.24, max_df)
            else:
                locked_df = min(0.36, max_df)

            if env_dr_ema < 0.12:
                locked_dr = 0.0
            elif env_dr_ema < 0.36:
                locked_dr = 0.30
            elif env_dr_ema < 0.62:
                locked_dr = 0.45
            else:
                locked_dr = 0.80

            if env_eq_ema < 0.18:
                locked_eq = 0.0
            elif env_eq_ema < 0.50:
                locked_eq = 0.45
            else:
                locked_eq = 0.55

        ext.prev_df = locked_df
        ext.prev_gain_norm = tgt_norm
        ext.prev_gate = sp_p

    return {
        "df": locked_df,
        "dr": locked_dr,
        "eq": locked_eq,
        "hp": hp_votes >= max(1, n_frames // 2),
        "ema_df": round(env_df_ema, 3),
        "ema_dr": round(env_dr_ema, 3),
        "ema_eq": round(env_eq_ema, 3),
    }


def _prep_dsp_worker(env_name: str, wav_rel: str) -> tuple[str, np.ndarray, dict]:
    raw_16k, _ = load_audio_16k(DATA_DIR / wav_rel)
    raw_48k = signal.resample_poly(raw_16k, 3, 1).astype(np.float32)

    opts = ort.SessionOptions()
    opts.intra_op_num_threads = 1
    sess = ort.InferenceSession(str(V3D_ONNX_PATH), sess_options=opts, providers=["CPUExecutionProvider"])
    vad = SileroVadOnnx(SILERO_VAD_PATH)
    pol = infer_v3d_quantized_policy(raw_16k, sess, vad, ENV_YAMNET_PRIORS[env_name])

    # Order 1 (Android champion): HPF 80Hz -> Dereverb -> VocalEQ -> DF3 -> AGC (-16 dBFS, rise=15.0 dB/s)
    x = apply_hpf_48k(raw_48k, 80.0) if pol["hp"] else raw_48k
    x = apply_causal_dereverb_48k(x, pol["dr"])
    x = apply_vocal_eq_48k(
        x, mix=pol["eq"], hpf_hz=200.0, lpf_hz=3800.0, peak_hz=2200.0, peak_q=1.0, peak_gain_db=3.5
    )
    if pol["df"] >= 0.05:
        df_runner = DeepFilter48kRunner(num_threads=2)
        x = df_runner.apply_48k(x, pol["df"], cache_key=f"v3d_{env_name}")

    post_16k = signal.resample_poly(x, 1, 3).astype(np.float32)[: len(raw_16k)]
    agc_16k = apply_agc_configurable(
        raw_16k,
        post_16k,
        target_speech_db=-16.0,
        max_rise_db_per_sec=15.0,
        max_fall_db_per_sec=6.0,
        max_g=12.0,
        gate_db=-54.0,
    )
    return env_name, agc_16k, pol


# ---------------------------------------------------------------------------
# B17: Energy-Dip / Soft-Pause Smart Utterance Splitting
# ---------------------------------------------------------------------------
@dataclass
class SegmentConfig:
    name: str
    vad_threshold: float = 0.45
    pre_roll_samples: int = 4_000
    hangover_samples: int = 5_600
    min_utt_samples: int = 7_200
    max_utt_samples: int = 112_000
    min_utt_rms: float = 0.008
    # B17 smart split parameters
    smart_split_min_samples: int | None = None
    smart_prob_thresh: float | None = None
    smart_rms_ratio: float | None = None
    ema_alpha: float = 0.20


def segment_audio_b17(
    audio: np.ndarray,
    vad: SileroVadMirror,
    cfg: SegmentConfig,
) -> list[tuple[float, float, np.ndarray]]:
    """Mirror SherpaZipformerThaiTranscriber.kt + optional B17 energy-dip / soft-pause split."""
    vad.reset()
    pre_roll = np.empty(0, dtype=np.float32)
    speech_chunks: list[np.ndarray] = []
    speech_len = 0
    speech_start_sample = 0
    in_speech = False
    trailing_silence = 0
    utt_ema_rms = 0.0
    has_ema = False
    utterances: list[tuple[float, float, np.ndarray]] = []

    n = len(audio)
    pos = 0
    while pos < n:
        end = min(pos + CHUNK_100MS, n)
        chunk = audio[pos:end]
        prob = vad.process16k(chunk, pre_gain=1.0)
        is_speech = prob >= cfg.vad_threshold
        frame_rms = float(np.sqrt(np.mean(chunk.astype(np.float64) ** 2)))

        if not in_speech:
            if is_speech:
                in_speech = True
                trailing_silence = 0
                utt_ema_rms = frame_rms
                has_ema = True
                speech_chunks = []
                if len(pre_roll) > 0:
                    speech_chunks.append(pre_roll.copy())
                    speech_len = len(pre_roll)
                    speech_start_sample = pos - len(pre_roll)
                    pre_roll = np.empty(0, dtype=np.float32)
                else:
                    speech_len = 0
                    speech_start_sample = pos
                speech_chunks.append(chunk)
                speech_len += len(chunk)
            else:
                if cfg.pre_roll_samples > 0:
                    combined = np.concatenate([pre_roll, chunk]) if len(pre_roll) else chunk
                    if len(combined) > cfg.pre_roll_samples:
                        pre_roll = combined[-cfg.pre_roll_samples :].copy()
                    else:
                        pre_roll = combined.copy()
        else:
            speech_chunks.append(chunk)
            speech_len += len(chunk)
            if is_speech:
                trailing_silence = 0
            else:
                trailing_silence += len(chunk)

            # Check smart split BEFORE updating EMA with the dip frame itself
            hit_smart = False
            if cfg.smart_split_min_samples is not None and speech_len >= cfg.smart_split_min_samples:
                prob_dip = (cfg.smart_prob_thresh is not None) and (prob < cfg.smart_prob_thresh)
                rms_dip = (
                    (cfg.smart_rms_ratio is not None)
                    and has_ema
                    and (frame_rms < cfg.smart_rms_ratio * utt_ema_rms)
                )
                if prob_dip or rms_dip:
                    hit_smart = True

            if not has_ema:
                utt_ema_rms = frame_rms
                has_ema = True
            else:
                utt_ema_rms = cfg.ema_alpha * frame_rms + (1.0 - cfg.ema_alpha) * utt_ema_rms

            hit_hangover = trailing_silence >= cfg.hangover_samples
            hit_max = speech_len >= cfg.max_utt_samples
            if hit_hangover or hit_smart or hit_max:
                utt = np.concatenate(speech_chunks)
                if len(utt) >= cfg.min_utt_samples:
                    utterances.append((speech_start_sample / SR, end / SR, utt))
                speech_chunks = []
                speech_len = 0
                in_speech = False
                trailing_silence = 0
                has_ema = False
                utt_ema_rms = 0.0
                pre_roll = np.empty(0, dtype=np.float32)
        pos = end

    if in_speech and speech_len >= cfg.min_utt_samples:
        utt = np.concatenate(speech_chunks)
        utterances.append((speech_start_sample / SR, n / SR, utt))

    return utterances


# ---------------------------------------------------------------------------
# B19: Pre-Emphasis & Soft Downward Compression (2:1 above -24 dBFS)
# ---------------------------------------------------------------------------
def apply_preemphasis(x: np.ndarray, alpha: float, match_rms: bool = False) -> np.ndarray:
    if len(x) == 0 or alpha == 0.0:
        return x
    y = np.empty_like(x, dtype=np.float32)
    y[0] = x[0]
    y[1:] = x[1:] - alpha * x[:-1]
    if match_rms:
        rms_in = float(np.sqrt(np.mean(x.astype(np.float64) ** 2)))
        rms_out = float(np.sqrt(np.mean(y.astype(np.float64) ** 2)))
        if rms_out > 1e-8:
            y = y * (rms_in / rms_out)
    return np.clip(y, -1.0, 1.0).astype(np.float32)


def apply_soft_downward_compressor(
    x: np.ndarray,
    thresh_db: float = -24.0,
    ratio: float = 2.0,
    knee_db: float = 6.0,
    attack_ms: float = 5.0,
    release_ms: float = 80.0,
    makeup_db: float = 0.0,
) -> np.ndarray:
    """Causal sample-level soft-knee downward compressor at 16 kHz."""
    if len(x) == 0:
        return x
    # Block-level (5ms = 80 samples) RMS envelope with linear gain interpolation -> fast & smooth
    block = 80  # 5ms @ 16kHz
    dt = block / SR
    att_a = 1.0 - math.exp(-dt / max(attack_ms / 1000.0, 1e-4))
    rel_a = 1.0 - math.exp(-dt / max(release_ms / 1000.0, 1e-4))

    n = len(x)
    out = np.empty(n, dtype=np.float32)
    env_db = -60.0
    cur_g = 1.0
    makeup_lin = 10.0 ** (makeup_db / 20.0)
    half_w = knee_db * 0.5
    slope = 1.0 - (1.0 / ratio)

    for start in range(0, n, block):
        end = min(start + block, n)
        blk = x[start:end]
        rms = float(np.sqrt(np.mean(blk.astype(np.float64) ** 2)))
        lvl_db = 20.0 * math.log10(max(rms, 1e-8))
        alpha = att_a if lvl_db > env_db else rel_a
        env_db += alpha * (lvl_db - env_db)

        if env_db <= thresh_db - half_w:
            gr_db = 0.0
        elif env_db < thresh_db + half_w:
            d = env_db - thresh_db + half_w
            gr_db = -(slope * d * d) / (2.0 * knee_db)
        else:
            gr_db = -slope * (env_db - thresh_db)

        target_g = (10.0 ** (gr_db / 20.0)) * makeup_lin
        gains = np.linspace(cur_g, target_g, end - start, endpoint=False, dtype=np.float32)
        cur_g = target_g
        scaled = blk * gains
        # Soft limiter at 0.95
        peak = float(np.max(np.abs(scaled)))
        if peak > 0.95:
            scaled = scaled * (0.95 / peak)
        out[start:end] = np.clip(scaled, -1.0, 1.0)
    return out


# ---------------------------------------------------------------------------
# Evaluation Helper
# ---------------------------------------------------------------------------
def evaluate_suite(
    suite_name: str,
    manifest: dict,
    audio_cache: dict[str, np.ndarray],
    rec,
    seg_cache: dict[str, list[tuple[float, float, np.ndarray]]] | None = None,
    vad: SileroVadMirror | None = None,
    seg_cfg: SegmentConfig | None = None,
    utt_transform: Callable[[np.ndarray], np.ndarray] | None = None,
    min_utt_rms: float = 0.008,
) -> dict:
    env_acc: dict[str, float] = {}
    env_utts: dict[str, int] = {}
    total_ref = 0
    total_err = 0
    total_audio_sec = 0.0
    total_decode_sec = 0.0
    total_utts = 0

    for env_name, info in manifest["envs"].items():
        audio = audio_cache[env_name]
        total_audio_sec += len(audio) / SR

        if seg_cache is not None:
            segs = seg_cache[env_name]
        else:
            assert vad is not None and seg_cfg is not None
            segs = segment_audio_b17(audio, vad, seg_cfg)

        parts: list[str] = []
        n_decoded = 0
        for _, _, raw_utt in segs:
            rms = float(np.sqrt(np.mean(raw_utt.astype(np.float64) ** 2)))
            if rms < min_utt_rms:
                continue
            proc = utt_transform(raw_utt) if utt_transform is not None else raw_utt
            t0 = time.perf_counter()
            stream = rec.create_stream()
            stream.accept_waveform(SR, proc)
            rec.decode_stream(stream)
            txt = stream.result.text.strip()
            total_decode_sec += time.perf_counter() - t0
            total_utts += 1
            n_decoded += 1
            if txt:
                parts.append(txt)

        hyp = " ".join(parts).strip()
        subs, dels, ins, ref_len = edit_ops(info["text"], hyp)
        dist = subs + dels + ins
        acc = max(0.0, (1.0 - dist / max(1, ref_len)) * 100.0)
        env_acc[env_name] = round(acc, 2)
        env_utts[env_name] = n_decoded
        total_ref += ref_len
        total_err += dist

    overall = max(0.0, (1.0 - total_err / max(1, total_ref)) * 100.0)
    rtf = total_decode_sec / max(0.01, total_audio_sec)
    ms_per_utt = (total_decode_sec * 1000.0) / max(1, total_utts)
    return {
        "suite": suite_name,
        "overall_acc": round(overall, 2),
        "env_acc": env_acc,
        "env_utts": env_utts,
        "total_utts": total_utts,
        "rtf": round(rtf, 4),
        "decode_ms_total": round(total_decode_sec * 1000.0, 1),
        "decode_ms_avg": round(ms_per_utt, 1),
    }


def fmt_delta(val: float, base: float) -> str:
    d = val - base
    return f"{d:+5.2f}%"


def print_experiment_table(
    title: str,
    rows: list[dict],
    base_hard: dict,
    base_fresh: dict,
    hard_envs: list[str],
    fresh_envs: list[str],
) -> None:
    print("\n" + "=" * 128)
    print(title)
    print("=" * 128)
    hdr = (
        f"{'Config':<28s} | {'Hard%':>6s} {'dHard':>7s} | {'Fresh%':>6s} {'dFresh':>7s} | "
        f"{'RTF':>6s} {'ms/u':>5s} {'Utts':>4s} | Hard per-env deltas (short/str/cafe/rev/mus)"
    )
    print(hdr)
    print("-" * 128)
    for r in rows:
        h = r["hard"]
        f = r["fresh"]
        h_deltas = "/".join(f"{h['env_acc'][e] - base_hard['env_acc'][e]:+5.1f}" for e in hard_envs)
        avg_rtf = 0.5 * (h["rtf"] + f["rtf"])
        avg_ms = 0.5 * (h["decode_ms_avg"] + f["decode_ms_avg"])
        print(
            f"{r['name']:<28s} | {h['overall_acc']:5.2f}% {fmt_delta(h['overall_acc'], base_hard['overall_acc']):>7s} | "
            f"{f['overall_acc']:5.2f}% {fmt_delta(f['overall_acc'], base_fresh['overall_acc']):>7s} | "
            f"{avg_rtf:6.4f} {avg_ms:5.0f} {h['total_utts']:4d} | {h_deltas}"
        )
    print("-" * 128)
    print("Fresh per-env deltas (short/quiet/street/cafe/reverb):")
    for r in rows:
        f = r["fresh"]
        f_deltas = "/".join(f"{f['env_acc'][e] - base_fresh['env_acc'][e]:+5.1f}" for e in fresh_envs)
        print(f"  {r['name']:<28s}: {f_deltas}")


def main() -> None:
    t_all = time.perf_counter()
    hard_manifest = json.loads(HARD_MANIFEST_PATH.read_text(encoding="utf-8"))
    fresh_manifest = json.loads(FRESH_MANIFEST_PATH.read_text(encoding="utf-8"))
    hard_envs = list(hard_manifest["envs"].keys())
    fresh_envs = list(fresh_manifest["envs"].keys())

    # -----------------------------------------------------------------------
    # Step 1: Precompute quantized v3d ONNX DSP + AGC(rise=15.0) for all 10 clips
    # -----------------------------------------------------------------------
    print("[STEP 1] Preparing quantized v3d ONNX DSP + AGC(rise=15.0) for 10 clips...", flush=True)
    jobs = [(e, info["wav"]) for e, info in hard_manifest["envs"].items()] + [
        (e, info["wav"]) for e, info in fresh_manifest["envs"].items()
    ]
    audio_cache: dict[str, np.ndarray] = {}
    policies: dict[str, dict] = {}
    with ProcessPoolExecutor(max_workers=5) as ex:
        futs = {ex.submit(_prep_dsp_worker, e, w): e for e, w in jobs}
        for fut in as_completed(futs):
            e, wav16, pol = fut.result()
            audio_cache[e] = wav16
            policies[e] = pol

    print("\n--- Quantized v3d ONNX Policy Steady-State Knobs (80ee5c7 Mirror) ---")
    for e in hard_envs + fresh_envs:
        p = policies[e]
        print(
            f"  {e:<28s}: df={p['df']:.2f} (ema={p['ema_df']:.3f}) | "
            f"dr={p['dr']:.2f} (ema={p['ema_dr']:.3f}) | "
            f"eq={p['eq']:.2f} (ema={p['ema_eq']:.3f}) | hp={int(p['hp'])}"
        )

    vad = SileroVadMirror(SILERO_VAD_PATH)
    base_rec = build_recognizer("modified_beam_search", max_active_paths=4, blank_penalty=0.5)
    base_seg_cfg = SegmentConfig(name="B17_fixed_7.0s", max_utt_samples=112_000)

    # Cache baseline VAD segments (reused by B18 and B19)
    base_hard_segs = {e: segment_audio_b17(audio_cache[e], vad, base_seg_cfg) for e in hard_envs}
    base_fresh_segs = {e: segment_audio_b17(audio_cache[e], vad, base_seg_cfg) for e in fresh_envs}

    # Warmup Zipformer once so RTF timing is fair
    _w = base_rec.create_stream()
    _w.accept_waveform(SR, np.zeros(SR, dtype=np.float32))
    base_rec.decode_stream(_w)

    base_hard = evaluate_suite("hard", hard_manifest, audio_cache, base_rec, seg_cache=base_hard_segs)
    base_fresh = evaluate_suite("fresh", fresh_manifest, audio_cache, base_rec, seg_cache=base_fresh_segs)
    print(
        f"\n[BASELINE 80ee5c7] Hard={base_hard['overall_acc']:.2f}% {base_hard['env_acc']} (RTF={base_hard['rtf']:.4f})\n"
        f"[BASELINE 80ee5c7] Fresh={base_fresh['overall_acc']:.2f}% {base_fresh['env_acc']} (RTF={base_fresh['rtf']:.4f})",
        flush=True,
    )

    # -----------------------------------------------------------------------
    # Step 2: B17 — Energy-Dip / Soft-Pause Smart Utterance Splitting
    # -----------------------------------------------------------------------
    print("\n[STEP 2] Running B17 (Smart Utterance Splitting)...", flush=True)
    b17_configs = [
        SegmentConfig(name="B17_fixed_7.0s_BASE", max_utt_samples=112_000),
        SegmentConfig(name="B17_fixed_10.0s", max_utt_samples=160_000),
        SegmentConfig(
            name="B17_smart_4.5s_p60_r35_c10",
            max_utt_samples=160_000,
            smart_split_min_samples=72_000,
            smart_prob_thresh=0.60,
            smart_rms_ratio=0.35,
        ),
        SegmentConfig(
            name="B17_smart_5.0s_p60_r35_c10",
            max_utt_samples=160_000,
            smart_split_min_samples=80_000,
            smart_prob_thresh=0.60,
            smart_rms_ratio=0.35,
        ),
        SegmentConfig(
            name="B17_smart_4.5s_p55_r30_c10",
            max_utt_samples=160_000,
            smart_split_min_samples=72_000,
            smart_prob_thresh=0.55,
            smart_rms_ratio=0.30,
        ),
        SegmentConfig(
            name="B17_smart_4.5s_prob60_only",
            max_utt_samples=160_000,
            smart_split_min_samples=72_000,
            smart_prob_thresh=0.60,
            smart_rms_ratio=None,
        ),
        SegmentConfig(
            name="B17_smart_4.5s_rms35_only",
            max_utt_samples=160_000,
            smart_split_min_samples=72_000,
            smart_prob_thresh=None,
            smart_rms_ratio=0.35,
        ),
        SegmentConfig(
            name="B17_smart_5.0s_p60_r35_c12",
            max_utt_samples=192_000,
            smart_split_min_samples=80_000,
            smart_prob_thresh=0.60,
            smart_rms_ratio=0.35,
        ),
    ]
    b17_rows = []
    for cfg in b17_configs:
        if cfg.name == "B17_fixed_7.0s_BASE":
            h_res, f_res = base_hard, base_fresh
        else:
            h_res = evaluate_suite("hard", hard_manifest, audio_cache, base_rec, vad=vad, seg_cfg=cfg)
            f_res = evaluate_suite("fresh", fresh_manifest, audio_cache, base_rec, vad=vad, seg_cfg=cfg)
        b17_rows.append({"name": cfg.name, "hard": h_res, "fresh": f_res})
    print_experiment_table("B17: ENERGY-DIP / SOFT-PAUSE SMART UTTERANCE SPLITTING", b17_rows, base_hard, base_fresh, hard_envs, fresh_envs)

    # -----------------------------------------------------------------------
    # Step 3: B18 — Beam Width & Blank Penalty Fine-Grid
    # -----------------------------------------------------------------------
    print("\n[STEP 3] Running B18 (Beam Width x Blank Penalty Grid)...", flush=True)
    b18_rows = []
    for paths in [4, 6, 8]:
        for bp in [0.25, 0.50, 0.75, 1.00]:
            name = f"B18_beam{paths}_bp{bp:.2f}" + ("_BASE" if (paths == 4 and bp == 0.50) else "")
            if paths == 4 and bp == 0.50:
                h_res, f_res = base_hard, base_fresh
            else:
                rec = build_recognizer("modified_beam_search", max_active_paths=paths, blank_penalty=bp)
                # Warmup
                ws = rec.create_stream()
                ws.accept_waveform(SR, np.zeros(SR, dtype=np.float32))
                rec.decode_stream(ws)
                h_res = evaluate_suite("hard", hard_manifest, audio_cache, rec, seg_cache=base_hard_segs)
                f_res = evaluate_suite("fresh", fresh_manifest, audio_cache, rec, seg_cache=base_fresh_segs)
            b18_rows.append({"name": name, "paths": paths, "bp": bp, "hard": h_res, "fresh": f_res})
    print_experiment_table("B18: BEAM WIDTH x BLANK PENALTY FINE-GRID (WITH DECODE RTF)", b18_rows, base_hard, base_fresh, hard_envs, fresh_envs)

    # -----------------------------------------------------------------------
    # Step 4: B19 — Pre-Emphasis & Soft Downward Compression before Zipformer
    # -----------------------------------------------------------------------
    print("\n[STEP 4] Running B19 (Pre-Emphasis & Soft Downward Compression)...", flush=True)
    b19_transforms: list[tuple[str, Callable[[np.ndarray], np.ndarray] | None]] = [
        ("B19_none_BASE", None),
        ("B19_preemph_a0.15", lambda u: apply_preemphasis(u, 0.15, match_rms=False)),
        ("B19_preemph_a0.30", lambda u: apply_preemphasis(u, 0.30, match_rms=False)),
        ("B19_preemph_a0.50", lambda u: apply_preemphasis(u, 0.50, match_rms=False)),
        ("B19_preemph_a0.30_rmsMatch", lambda u: apply_preemphasis(u, 0.30, match_rms=True)),
        ("B19_comp_2to1_t-24_mk0", lambda u: apply_soft_downward_compressor(u, thresh_db=-24.0, ratio=2.0, makeup_db=0.0)),
        ("B19_comp_2to1_t-24_mk+4", lambda u: apply_soft_downward_compressor(u, thresh_db=-24.0, ratio=2.0, makeup_db=4.0)),
        ("B19_comp_2to1_t-24_mk+6", lambda u: apply_soft_downward_compressor(u, thresh_db=-24.0, ratio=2.0, makeup_db=6.0)),
        ("B19_comp_2.5to1_t-24_mk+5", lambda u: apply_soft_downward_compressor(u, thresh_db=-24.0, ratio=2.5, makeup_db=5.0)),
        ("B19_comp_2to1_t-28_mk+6", lambda u: apply_soft_downward_compressor(u, thresh_db=-28.0, ratio=2.0, makeup_db=6.0)),
    ]
    b19_rows = []
    for name, fn in b19_transforms:
        if fn is None:
            h_res, f_res = base_hard, base_fresh
        else:
            h_res = evaluate_suite("hard", hard_manifest, audio_cache, base_rec, seg_cache=base_hard_segs, utt_transform=fn)
            f_res = evaluate_suite("fresh", fresh_manifest, audio_cache, base_rec, seg_cache=base_fresh_segs, utt_transform=fn)
        b19_rows.append({"name": name, "hard": h_res, "fresh": f_res})
    print_experiment_table("B19: PRE-EMPHASIS & SOFT DOWNWARD COMPRESSION BEFORE ZIPFORMER", b19_rows, base_hard, base_fresh, hard_envs, fresh_envs)

    # Save full JSON report
    out = {
        "policies": policies,
        "baseline": {"hard": base_hard, "fresh": base_fresh},
        "B17": b17_rows,
        "B18": b18_rows,
        "B19": b19_rows,
        "elapsed_sec": round(time.perf_counter() - t_all, 1),
    }
    out_path = LOGS_DIR / "pc_sweep_novel_ideas.json"
    out_path.write_text(json.dumps(out, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n[DONE] Saved full results to {out_path} in {out['elapsed_sec']}s", flush=True)


if __name__ == "__main__":
    main()
