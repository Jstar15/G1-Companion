"""Fast PC-only DSP & Neural Policy Sweep on Set 4 (`set4_fresh_manifest.json`).

Mirrors the exact v3.7 Android DSP chain at 48 kHz:
  - HighPassFilter (2nd-order Butterworth biquad @ 48 kHz)
  - CausalDereverbFilter (10 ms subframe DRR envelope suppressor @ 48 kHz)
  - VocalPresenceEqFilter (200 Hz HPF + LPF + peaking EQ @ 48 kHz, wet/dry mix)
  - DeepFilterV3Onnx (48 kHz 480-sample streaming ONNX, wet/dry mix = (1-s)*x + s*wet)
  - SpeechGatedGainController AGC to -16 dBFS + tanh soft-limiter (16 kHz)

Evaluates with `sherpa-onnx-zipformer-thai-2024-06-20` INT8 using `norm_thai` & `edit_ops`
from `run_phone_benchmark.py`. Parallelizes across the 5 Set 4 environments.
"""
from __future__ import annotations

import json
import math
import time
from concurrent.futures import ProcessPoolExecutor, as_completed
from pathlib import Path
from typing import Optional

import numpy as np
import onnxruntime as ort
from scipy import signal

from dsp_core import DF_MODEL_PATH, SR_16K, SR_48K, apply_agc_and_soft_limit
from eval_offline_thai_asr import ensure_zipformer, load_audio_16k
from run_phone_benchmark import edit_ops

LAB_DIR = Path(__file__).resolve().parent
DATA_DIR = LAB_DIR / "data"
MANIFEST_PATH = DATA_DIR / "set4_fresh_manifest.json"
LOGS_DIR = LAB_DIR / "logs"
LOGS_DIR.mkdir(parents=True, exist_ok=True)


# ---------------------------------------------------------------------------
# Bit-exact 48 kHz DSP mirrors of Android v3.7 Kotlin filters
# ---------------------------------------------------------------------------

def rbj_highpass(sr: float, freq: float, q: float = 0.70710678) -> tuple[np.ndarray, np.ndarray]:
    w0 = 2.0 * math.pi * freq / sr
    cos_w0 = math.cos(w0)
    alpha = math.sin(w0) / (2.0 * q)
    a0 = 1.0 + alpha
    b = np.array([(1.0 + cos_w0) / 2.0, -(1.0 + cos_w0), (1.0 + cos_w0) / 2.0], dtype=np.float64) / a0
    a = np.array([1.0, -2.0 * cos_w0 / a0, (1.0 - alpha) / a0], dtype=np.float64)
    return b, a


def rbj_lowpass(sr: float, freq: float, q: float = 0.70710678) -> tuple[np.ndarray, np.ndarray]:
    w0 = 2.0 * math.pi * freq / sr
    cos_w0 = math.cos(w0)
    alpha = math.sin(w0) / (2.0 * q)
    a0 = 1.0 + alpha
    b = np.array([(1.0 - cos_w0) / 2.0, 1.0 - cos_w0, (1.0 - cos_w0) / 2.0], dtype=np.float64) / a0
    a = np.array([1.0, -2.0 * cos_w0 / a0, (1.0 - alpha) / a0], dtype=np.float64)
    return b, a


def rbj_peaking_eq(sr: float, freq: float, q: float, gain_db: float) -> tuple[np.ndarray, np.ndarray]:
    amp = 10.0 ** (gain_db / 40.0)
    w0 = 2.0 * math.pi * freq / sr
    cos_w0 = math.cos(w0)
    alpha = math.sin(w0) / (2.0 * q)
    a0 = 1.0 + alpha / amp
    b = np.array([1.0 + alpha * amp, -2.0 * cos_w0, 1.0 - alpha * amp], dtype=np.float64) / a0
    a = np.array([1.0, -2.0 * cos_w0 / a0, (1.0 - alpha / amp) / a0], dtype=np.float64)
    return b, a


def apply_hpf_48k(x_48k: np.ndarray, cutoff_hz: float = 80.0) -> np.ndarray:
    b, a = rbj_highpass(float(SR_48K), cutoff_hz, 1.0 / math.sqrt(2.0))
    return np.clip(signal.lfilter(b, a, x_48k.astype(np.float64)), -1.0, 1.0).astype(np.float32)


def apply_vocal_eq_48k(
    x_48k: np.ndarray,
    mix: float = 0.55,
    hpf_hz: Optional[float] = 200.0,
    lpf_hz: Optional[float] = 3800.0,
    peak_hz: float = 2200.0,
    peak_q: float = 1.0,
    peak_gain_db: float = 3.5,
) -> np.ndarray:
    m = float(np.clip(mix, 0.0, 1.0))
    if m <= 0.01:
        return x_48k
    y = x_48k.astype(np.float64)
    if hpf_hz is not None:
        b, a = rbj_highpass(float(SR_48K), hpf_hz, 0.70710678)
        y = signal.lfilter(b, a, y)
    if lpf_hz is not None:
        b, a = rbj_lowpass(float(SR_48K), lpf_hz, 0.70710678)
        y = signal.lfilter(b, a, y)
    if abs(peak_gain_db) > 1e-6:
        b, a = rbj_peaking_eq(float(SR_48K), peak_hz, peak_q, peak_gain_db)
        y = signal.lfilter(b, a, y)
    blended = (1.0 - m) * x_48k.astype(np.float64) + m * y
    return np.clip(blended, -1.0, 1.0).astype(np.float32)


def apply_causal_dereverb_48k(
    x_48k: np.ndarray,
    strength: float = 0.45,
    min_tail_gain: float = 0.50,
) -> np.ndarray:
    """Exact mirror of CausalDereverbFilter.kt @ 48 kHz (480-sample 10ms subframes)."""
    s = float(np.clip(strength, 0.0, 1.0))
    if s <= 0.01 or len(x_48k) == 0:
        return x_48k

    sub = 480
    n = len(x_48k)
    n_blocks = (n + sub - 1) // sub
    out = np.empty(n, dtype=np.float32)

    env_fast = 0.0
    env_late = 0.0
    cur_gain = 1.0

    for bi in range(n_blocks):
        start = bi * sub
        end = min(start + sub, n)
        blk = x_48k[start:end]
        rms = math.sqrt(float(np.mean(blk.astype(np.float64) ** 2)) + 1e-12)

        fast_alpha = 0.75 if rms >= env_fast else 0.50
        env_fast += fast_alpha * (rms - env_fast)

        late_alpha = 0.14 if rms >= env_late else 0.04
        env_late += late_alpha * (rms - env_late)

        if env_late < 1e-4 or env_fast >= env_late * 0.90:
            target_gain = 1.0
        else:
            ratio = min(1.0, max(0.0, env_fast / (env_late * 0.90)))
            dry_gain = min_tail_gain + (1.0 - min_tail_gain) * ratio
            target_gain = 1.0 - s * (1.0 - dry_gain)

        gain_alpha = 0.90 if target_gain > cur_gain else 0.55
        start_gain = cur_gain
        cur_gain += gain_alpha * (target_gain - cur_gain)

        blen = end - start
        if abs(cur_gain - start_gain) < 1e-6:
            out[start:end] = np.clip(blk * cur_gain, -1.0, 1.0)
        else:
            gains = np.linspace(start_gain, cur_gain, blen, endpoint=False, dtype=np.float32)
            out[start:end] = np.clip(blk * gains, -1.0, 1.0)

    return out


class DeepFilter48kRunner:
    """48 kHz DeepFilterNet v3 ONNX runner with per-worker wet-signal cache."""

    def __init__(self, num_threads: int = 2):
        opts = ort.SessionOptions()
        opts.intra_op_num_threads = num_threads
        opts.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
        self.session = ort.InferenceSession(str(DF_MODEL_PATH), sess_options=opts, providers=["CPUExecutionProvider"])
        self.frame_samples = 480
        self.state_size = 45304
        self._cache: dict[str, np.ndarray] = {}

    def enhance_wet_48k(self, x_48k: np.ndarray, cache_key: Optional[str] = None) -> np.ndarray:
        if cache_key is not None and cache_key in self._cache:
            return self._cache[cache_key]

        pad = (-len(x_48k)) % self.frame_samples
        buf = np.pad(x_48k, (0, pad)) if pad else x_48k
        states = np.zeros(self.state_size, dtype=np.float32)
        atten = np.array([0.0], dtype=np.float32)
        out = np.empty_like(buf)

        for i in range(0, len(buf), self.frame_samples):
            frame = buf[i : i + self.frame_samples]
            enhanced, states = self.session.run(
                ["enhanced_audio_frame", "new_states"],
                {"input_frame": frame, "states": states, "atten_lim_db": atten},
            )
            out[i : i + self.frame_samples] = enhanced

        wet = out[: len(x_48k)]
        if cache_key is not None:
            self._cache[cache_key] = wet
        return wet

    def apply_48k(self, x_48k: np.ndarray, strength: float, cache_key: Optional[str] = None) -> np.ndarray:
        s = float(np.clip(strength, 0.0, 1.0))
        if s <= 0.001:
            return x_48k
        wet = self.enhance_wet_48k(x_48k, cache_key=cache_key)
        if s >= 0.999:
            return np.clip(wet, -1.0, 1.0).astype(np.float32)
        return np.clip((1.0 - s) * x_48k + s * wet, -1.0, 1.0).astype(np.float32)


def build_zipformer_worker(num_threads: int = 2):
    import sherpa_onnx

    model_dir = ensure_zipformer()
    encoder = next(model_dir.glob("encoder-*.int8.onnx"))
    decoder = next(model_dir.glob("decoder-*.int8.onnx"))
    joiner = next(model_dir.glob("joiner-*.int8.onnx"))
    tokens = model_dir / "tokens.txt"
    recognizer = sherpa_onnx.OfflineRecognizer.from_transducer(
        encoder=str(encoder),
        decoder=str(decoder),
        joiner=str(joiner),
        tokens=str(tokens),
        num_threads=num_threads,
        decoding_method="greedy_search",
        provider="cpu",
    )

    def transcribe(audio_16k: np.ndarray) -> str:
        stream = recognizer.create_stream()
        stream.accept_waveform(SR_16K, audio_16k)
        recognizer.decode_stream(stream)
        return stream.result.text.strip()

    return transcribe


def to_16k_and_agc(raw_16k: np.ndarray, proc_48k: np.ndarray, use_agc: bool = True) -> np.ndarray:
    post_16k = signal.resample_poly(proc_48k, 1, 3).astype(np.float32)[: len(raw_16k)]
    if not use_agc:
        return post_16k
    out_16k, _ = apply_agc_and_soft_limit(raw_16k, post_16k, target_speech_db=-16.0, mic="phone")
    return out_16k


def score_audio(transcribe_fn, ref: str, audio_16k: np.ndarray) -> dict:
    hyp = transcribe_fn(audio_16k)
    subs, dels, ins, ref_len = edit_ops(ref, hyp)
    dist = subs + dels + ins
    acc = max(0.0, (1.0 - dist / max(1, ref_len)) * 100.0)
    return {"acc": acc, "S": subs, "D": dels, "I": ins, "dist": dist, "ref_len": ref_len}


# ---------------------------------------------------------------------------
# Per-environment worker (runs all experiments for 1 Set 4 env)
# ---------------------------------------------------------------------------

def run_env_sweep(env_name: str, wav_rel: str, ref_text: str) -> dict:
    t0 = time.perf_counter()
    raw_16k, _ = load_audio_16k(DATA_DIR / wav_rel)
    raw_48k = signal.resample_poly(raw_16k, 3, 1).astype(np.float32)

    df = DeepFilter48kRunner(num_threads=2)
    transcribe = build_zipformer_worker(num_threads=2)

    res: dict = {"env": env_name, "exp": {}, "b07_grid": [], "b07_best_order2": None, "b07_order1_check": []}

    def eval_48k(label: str, proc_48k: np.ndarray, use_agc: bool = True):
        audio_16k = to_16k_and_agc(raw_16k, proc_48k, use_agc=use_agc)
        res["exp"][label] = score_audio(transcribe, ref_text, audio_16k)

    # Precompute common HPF(80) and Dereverb(0.45)
    hpf80 = apply_hpf_48k(raw_48k, 80.0)
    dr45_hpf80 = apply_causal_dereverb_48k(hpf80, 0.45)

    # -----------------------------------------------------------------------
    # 0. RAW & Current v3.7 DSP baseline
    # -----------------------------------------------------------------------
    res["exp"]["0_raw"] = score_audio(transcribe, ref_text, raw_16k)
    agc_only, _ = apply_agc_and_soft_limit(raw_16k, raw_16k, target_speech_db=-16.0, mic="phone")
    res["exp"]["0_raw_agc"] = score_audio(transcribe, ref_text, agc_only)

    # v3.7 full-chain baseline (all blocks active: HPF80 -> DR 0.45 -> VocalEQ 0.55 -> DF3 0.33 -> AGC)
    eq_v37_on_dr45 = apply_vocal_eq_48k(dr45_hpf80, mix=0.55, hpf_hz=200.0, lpf_hz=3800.0, peak_hz=2200.0, peak_q=1.0, peak_gain_db=3.5)
    o1 = df.apply_48k(eq_v37_on_dr45, 0.33, cache_key="o1_v37")
    eval_48k("b06a_order1_current", o1)

    # -----------------------------------------------------------------------
    # 1. B06a — Filter Ordering (fixed knobs: HPF80, DR=0.45, VocalEQ=0.55, DF=0.33)
    # -----------------------------------------------------------------------
    # Order 2: HPF -> DF3 -> Dereverb -> VocalEQ -> AGC
    df33_on_hpf80 = df.apply_48k(hpf80, 0.33, cache_key="hpf80")
    o2 = apply_vocal_eq_48k(apply_causal_dereverb_48k(df33_on_hpf80, 0.45), mix=0.55)
    eval_48k("b06a_order2_hpf_df_dr_eq", o2)

    # Order 3: HPF -> Dereverb -> DF3 -> VocalEQ -> AGC
    df33_on_dr45 = df.apply_48k(dr45_hpf80, 0.33, cache_key="dr45_hpf80")
    o3 = apply_vocal_eq_48k(df33_on_dr45, mix=0.55)
    eval_48k("b06a_order3_hpf_dr_df_eq", o3)

    # Order 4: HPF -> Dereverb -> DF3 -> AGC (NO VocalEQ)
    eval_48k("b06a_order4_hpf_dr_df_noeq", df33_on_dr45)

    # -----------------------------------------------------------------------
    # 2. B06b — VocalEQ LPF & Consonant Clarity Shelf (one variable from Current v3.7)
    # -----------------------------------------------------------------------
    # Current 3.8 kHz LPF + +3.5dB@2.2kHz is already `b06a_order1_current`
    res["exp"]["b06b_lpf3800_curr"] = res["exp"]["b06a_order1_current"]

    eq_lpf5500 = apply_vocal_eq_48k(dr45_hpf80, mix=0.55, hpf_hz=200.0, lpf_hz=5500.0, peak_hz=2200.0, peak_q=1.0, peak_gain_db=3.5)
    eval_48k("b06b_lpf5500", df.apply_48k(eq_lpf5500, 0.33, cache_key="eq_lpf5500"))

    eq_nolpf_2200 = apply_vocal_eq_48k(dr45_hpf80, mix=0.55, hpf_hz=200.0, lpf_hz=None, peak_hz=2200.0, peak_q=1.0, peak_gain_db=3.5)
    eval_48k("b06b_nolpf_2200", df.apply_48k(eq_nolpf_2200, 0.33, cache_key="eq_nolpf_2200"))

    eq_nolpf_2800 = apply_vocal_eq_48k(dr45_hpf80, mix=0.55, hpf_hz=200.0, lpf_hz=None, peak_hz=2800.0, peak_q=1.0, peak_gain_db=2.5)
    eval_48k("b06b_nolpf_clarity2800", df.apply_48k(eq_nolpf_2800, 0.33, cache_key="eq_nolpf_2800"))

    # Also evaluate B06b variants AFTER DF3 (Order 3, 0 extra DF3 calls!) to check interaction
    eval_48k("b06b_postdf_lpf5500", apply_vocal_eq_48k(df33_on_dr45, mix=0.55, hpf_hz=200.0, lpf_hz=5500.0, peak_hz=2200.0, peak_q=1.0, peak_gain_db=3.5))
    eval_48k("b06b_postdf_nolpf_clarity2800", apply_vocal_eq_48k(df33_on_dr45, mix=0.55, hpf_hz=200.0, lpf_hz=None, peak_hz=2800.0, peak_q=1.0, peak_gain_db=2.5))

    # -----------------------------------------------------------------------
    # 3. B06c — Adaptive HPF Cutoff (80 vs 150 vs 200 Hz, no VocalEQ masking HPF)
    # -----------------------------------------------------------------------
    # 80 Hz is already `b06a_order4_hpf_dr_df_noeq`
    res["exp"]["b06c_hpf80"] = res["exp"]["b06a_order4_hpf_dr_df_noeq"]

    hpf150 = apply_hpf_48k(raw_48k, 150.0)
    dr45_hpf150 = apply_causal_dereverb_48k(hpf150, 0.45)
    eval_48k("b06c_hpf150", df.apply_48k(dr45_hpf150, 0.33, cache_key="dr45_hpf150"))

    hpf200 = apply_hpf_48k(raw_48k, 200.0)
    dr45_hpf200 = apply_causal_dereverb_48k(hpf200, 0.45)
    eval_48k("b06c_hpf200", df.apply_48k(dr45_hpf200, 0.33, cache_key="dr45_hpf200"))

    # -----------------------------------------------------------------------
    # 4. B07 — Per-Environment Oracle Knob Sweep (54 combos, Order 2: HPF80 -> DF3 -> DR -> EQ -> AGC)
    #    DF3 wet on hpf80 is ALREADY cached -> 0 extra DF3 calls!
    # -----------------------------------------------------------------------
    df_vals = [0.0, 0.14, 0.24, 0.33, 0.42, 0.55]
    dr_vals = [0.0, 0.45, 0.80]
    eq_vals = [0.0, 0.40, 0.70]

    grid_rows = []
    for df_s in df_vals:
        sig_df = df.apply_48k(hpf80, df_s, cache_key="hpf80")
        for dr_s in dr_vals:
            sig_dr = apply_causal_dereverb_48k(sig_df, dr_s)
            for eq_m in eq_vals:
                sig_eq = apply_vocal_eq_48k(sig_dr, mix=eq_m)
                sc = score_audio(transcribe, ref_text, to_16k_and_agc(raw_16k, sig_eq, use_agc=True))
                grid_rows.append({
                    "df": df_s,
                    "dr": dr_s,
                    "eq": eq_m,
                    "acc": sc["acc"],
                    "S": sc["S"],
                    "D": sc["D"],
                    "I": sc["I"],
                    "dist": sc["dist"],
                    "ref_len": sc["ref_len"],
                })

    grid_rows.sort(key=lambda r: (-r["acc"], r["dist"]))
    res["b07_grid"] = grid_rows
    res["b07_best_order2"] = grid_rows[0]

    # Cross-check top 3 oracle combos under Current Order 1 (HPF -> DR -> EQ -> DF3 -> AGC)
    for top in grid_rows[:3]:
        sig_dr = apply_causal_dereverb_48k(hpf80, top["dr"])
        sig_eq = apply_vocal_eq_48k(sig_dr, mix=top["eq"])
        ck = f"o1_dr{top['dr']}_eq{top['eq']}"
        sig_df = df.apply_48k(sig_eq, top["df"], cache_key=ck)
        sc = score_audio(transcribe, ref_text, to_16k_and_agc(raw_16k, sig_df, use_agc=True))
        res["b07_order1_check"].append({
            "df": top["df"],
            "dr": top["dr"],
            "eq": top["eq"],
            "acc_o2": top["acc"],
            "acc_o1": sc["acc"],
        })

    res["elapsed_sec"] = time.perf_counter() - t0
    return res


# ---------------------------------------------------------------------------
# Reporting
# ---------------------------------------------------------------------------

def print_table(title: str, env_order: list[str], env_results: dict[str, dict], keys: list[tuple[str, str]]):
    print(f"\n{'=' * 96}")
    print(title)
    print("=" * 96)
    hdr = f"{'Variant':34s} | " + " | ".join(f"{e[:11]:>11s}" for e in env_order) + " |  Overall"
    print(hdr)
    print("-" * len(hdr))
    for key, label in keys:
        vals = []
        tot_dist = 0
        tot_ref = 0
        for e in env_order:
            r = env_results[e]["exp"][key]
            vals.append(f"{r['acc']:10.2f}%")
            tot_dist += r["dist"]
            tot_ref += r["ref_len"]
        overall = max(0.0, (1.0 - tot_dist / max(1, tot_ref)) * 100.0)
        print(f"{label:34s} | " + " | ".join(vals) + f" | {overall:7.2f}%")


def main():
    t_start = time.perf_counter()
    manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
    envs = manifest["envs"]
    env_order = ["short_phrases", "quiet_convo", "busy_street", "cafe_music", "reverb_drama"]

    # Ensure model is downloaded before spawning workers
    ensure_zipformer()

    print(f"Running parallel DSP sweep across {len(env_order)} Set 4 environments...", flush=True)
    env_results: dict[str, dict] = {}
    with ProcessPoolExecutor(max_workers=len(env_order)) as ex:
        futs = {
            ex.submit(run_env_sweep, e, envs[e]["wav"], envs[e]["text"]): e
            for e in env_order
        }
        for fut in as_completed(futs):
            e = futs[fut]
            r = fut.result()
            env_results[e] = r
            print(f"  [DONE] {e:15s} in {r['elapsed_sec']:.1f}s | Best B07={r['b07_best_order2']['acc']:.2f}% (df={r['b07_best_order2']['df']}, dr={r['b07_best_order2']['dr']}, eq={r['b07_best_order2']['eq']})", flush=True)

    # 0 & 1: Baselines + B06a Filter Ordering
    print_table(
        "0 & B06a — Baselines & Filter Ordering (HPF80, DR=0.45, VocalEQ=0.55, DF=0.33, AGC -16dBFS)",
        env_order,
        env_results,
        [
            ("0_raw", "0. RAW (no DSP, no AGC)"),
            ("0_raw_agc", "0b. RAW + AGC (-16 dBFS)"),
            ("b06a_order1_current", "O1 (Curr): HPF->DR->EQ->DF3"),
            ("b06a_order2_hpf_df_dr_eq", "O2: HPF->DF3->DR->EQ"),
            ("b06a_order3_hpf_dr_df_eq", "O3: HPF->DR->DF3->EQ"),
            ("b06a_order4_hpf_dr_df_noeq", "O4: HPF->DR->DF3 (NO VocalEQ)"),
        ],
    )

    # 2: B06b VocalEQ LPF & Consonant Clarity Shelf
    print_table(
        "B06b — VocalEQ LPF & Consonant Clarity Shelf (mix=0.55, HPF80, DR=0.45, DF=0.33, AGC)",
        env_order,
        env_results,
        [
            ("b06b_lpf3800_curr", "Pre-DF3: 3.8k LPF +3.5@2.2k (Curr)"),
            ("b06b_lpf5500", "Pre-DF3: 5.5k LPF +3.5@2.2k"),
            ("b06b_nolpf_2200", "Pre-DF3: No LPF   +3.5@2.2k"),
            ("b06b_nolpf_clarity2800", "Pre-DF3: No LPF   +2.5@2.8k"),
            ("b06b_postdf_lpf5500", "Post-DF3 (O3): 5.5k LPF +3.5@2.2k"),
            ("b06b_postdf_nolpf_clarity2800", "Post-DF3 (O3): No LPF +2.5@2.8k"),
            ("b06a_order4_hpf_dr_df_noeq", "Ref: NO VocalEQ (O4)"),
        ],
    )

    # 3: B06c Adaptive HPF Cutoff
    print_table(
        "B06c — Adaptive HPF Cutoff (HPF(fc) -> DR=0.45 -> DF=0.33 -> AGC, no VocalEQ)",
        env_order,
        env_results,
        [
            ("b06c_hpf80", "HPF 80 Hz (Current)"),
            ("b06c_hpf150", "HPF 150 Hz"),
            ("b06c_hpf200", "HPF 200 Hz"),
        ],
    )

    # 4: B07 Per-Environment Oracle Knob Sweep
    print(f"\n{'=' * 96}")
    print("B07 — Per-Environment Oracle Knob Sweep (Order 2: HPF80 -> DF3 -> DR -> EQ -> AGC)")
    print("=" * 96)
    tot_oracle_dist = 0
    tot_ref = 0
    for e in env_order:
        best = env_results[e]["b07_best_order2"]
        raw_acc = env_results[e]["exp"]["0_raw"]["acc"]
        curr_acc = env_results[e]["exp"]["b06a_order1_current"]["acc"]
        tot_oracle_dist += best["dist"]
        tot_ref += best["ref_len"]
        print(
            f"  {e:15s} | Oracle: {best['acc']:6.2f}% (df={best['df']:.2f}, dr={best['dr']:.2f}, eq={best['eq']:.2f}) "
            f"| vs RAW {best['acc']-raw_acc:+6.2f}% | vs v3.7-full {best['acc']-curr_acc:+6.2f}%"
        )
        top5 = env_results[e]["b07_grid"][:5]
        top5_str = ", ".join(f"({r['df']:.2f},{r['dr']:.2f},{r['eq']:.2f})={r['acc']:.2f}%" for r in top5)
        print(f"    Top 5: {top5_str}")
        o1_str = ", ".join(
            f"({c['df']:.2f},{c['dr']:.2f},{c['eq']:.2f}): O2={c['acc_o2']:.2f}% vs O1={c['acc_o1']:.2f}%"
            for c in env_results[e]["b07_order1_check"]
        )
        print(f"    O1 vs O2 check: {o1_str}")

    oracle_overall = max(0.0, (1.0 - tot_oracle_dist / max(1, tot_ref)) * 100.0)
    print(f"\n  Oracle Ceiling Overall (Set 4): {oracle_overall:.2f}%")

    # Also find best SINGLE fixed knob combo across all 5 environments
    combo_totals: dict[tuple[float, float, float], list[int]] = {}
    for e in env_order:
        for r in env_results[e]["b07_grid"]:
            k = (r["df"], r["dr"], r["eq"])
            if k not in combo_totals:
                combo_totals[k] = [0, 0]
            combo_totals[k][0] += r["dist"]
            combo_totals[k][1] += r["ref_len"]
    ranked_global = sorted(
        [(max(0.0, (1.0 - d / max(1, n)) * 100.0), k) for k, (d, n) in combo_totals.items()],
        reverse=True,
    )
    print("\n  Top 5 Fixed Global Combos (Order 2 across all 5 envs):")
    for acc, (df_s, dr_s, eq_m) in ranked_global[:5]:
        print(f"    df={df_s:.2f}, dr={dr_s:.2f}, eq={eq_m:.2f} -> Overall {acc:.2f}%")

    # Save full JSON log
    out_json = LOGS_DIR / "pc_sweep_dsp_set4.json"
    out_json.write_text(json.dumps(env_results, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"\nSaved full results to {out_json} | Total wall time: {time.perf_counter() - t_start:.1f}s")


if __name__ == "__main__":
    main()
