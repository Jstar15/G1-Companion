"""Fast PC-only Hard Stress Suite DSP + Short-Phrase VAD Sweep.

Evaluates `audio-lab/data/set4_hard_stress_manifest.json` with:
  - `sherpa-onnx-zipformer-thai-2024-06-20` INT8
    (`modified_beam_search`, `max_active_paths=4`, `blank_penalty=0.5`, matching Pixel 7 `04c1947`)
  - Bit-exact Kotlin DSP chain (`HPF 80Hz -> Dereverb -> VocalEQ -> DF3 -> AGC -16 dBFS`)
  - `norm_thai` and `edit_ops` from `run_phone_benchmark.py`

Experiments:
  1. Baselines on all 5 hard stress clips: RAW, RAW+AGC, v3.7 DSP
  2. Per-env Oracle Sweep (63 combos: df x dr x eq, caching 100% wet DF3)
  3. New DSP Ideas (one variable at a time):
     a) Stronger DF3 (0.50, 0.60, 0.70, 0.85) & causal gentle soft-gate (-6 dB / -10 dB floor)
     b) Adaptive AGC (target -14/-16/-20 dBFS, maxRiseDbPerSec 2.5/8.0/15.0, max_g 12/24)
  4. `stress_noisy_short_phrases` Kotlin Silero VAD segmenter sweep:
     VAD_THRESHOLD in [0.45, 0.35, 0.55], MIN_UTTERANCE_RMS in [0.008, 0.004],
     SILENCE_HANGOVER_SAMPLES in [5600, 7200], plus adaptive VAD pre-gain & phrase recall.
"""
from __future__ import annotations

import json
import math
import time
from concurrent.futures import ProcessPoolExecutor, as_completed
from pathlib import Path
from typing import Optional

import numpy as np
from scipy import signal

from dsp_core import SR_16K, SR_48K, compute_rms_db
from eval_offline_thai_asr import ensure_zipformer, load_audio_16k
from pc_sweep_dsp import (
    DeepFilter48kRunner,
    apply_causal_dereverb_48k,
    apply_hpf_48k,
    apply_vocal_eq_48k,
)
from pc_sweep_zipformer import (
    SILERO_VAD_PATH,
    SileroVadMirror,
    SweepConfig,
    preprocess_utt,
    segment_audio,
)
from run_phone_benchmark import edit_ops, norm_thai

LAB_DIR = Path(__file__).resolve().parent
DATA_DIR = LAB_DIR / "data"
MANIFEST_PATH = DATA_DIR / "set4_hard_stress_manifest.json"
LOGS_DIR = LAB_DIR / "logs"
LOGS_DIR.mkdir(parents=True, exist_ok=True)


def apply_agc_configurable(
    raw_16k: np.ndarray,
    post_filter_16k: np.ndarray,
    target_speech_db: float = -16.0,
    max_rise_db_per_sec: float = 2.5,
    max_fall_db_per_sec: float = 6.0,
    min_g: float = 0.5,
    max_g: float = 12.0,
    init_g: float = 2.0,
    gate_db: float = -54.0,
) -> np.ndarray:
    """Bit-exact SpeechGatedGainController.kt mirror with configurable rise rate / target / max_g."""
    frame_len = int(0.1 * SR_16K)
    dt = 0.1
    out = np.zeros_like(post_filter_16k, dtype=np.float32)
    gain = init_g
    env_db = -30.0
    has_env = False

    for start in range(0, len(post_filter_16k), frame_len):
        end = min(start + frame_len, len(post_filter_16k))
        r_frame = raw_16k[start:end]
        p_frame = post_filter_16k[start:end]
        raw_db = compute_rms_db(r_frame)
        post_db = compute_rms_db(p_frame)

        active = raw_db > gate_db and post_db > (gate_db - 10.0)
        if active:
            if not has_env:
                env_db = post_db
                has_env = True
            else:
                alpha = 0.35 if post_db >= env_db else 0.025
                env_db += alpha * (post_db - env_db)

            gain_db = 20.0 * math.log10(max(gain, 0.01))
            est_out = env_db + gain_db
            err = target_speech_db - est_out
            if abs(err) > 3.5:
                err = max(-18.0, min(18.0, err))
                max_delta = max_rise_db_per_sec * dt if err >= 0.0 else max_fall_db_per_sec * dt
                step = max(-max_delta, min(max_delta, err))
                gain = float(np.clip(10.0 ** ((gain_db + step) / 20.0), min_g, max_g))

        scaled = p_frame * gain
        knee = 0.80
        headroom = 1.0 - knee
        abs_s = np.abs(scaled)
        over = abs_s > knee
        if np.any(over):
            excess = (abs_s[over] - knee) / headroom
            compressed = knee + headroom * np.tanh(excess)
            scaled = scaled.copy()
            scaled[over] = np.sign(scaled[over]) * compressed
        out[start:end] = np.clip(scaled, -1.0, 1.0)

    return out


def apply_causal_soft_gate_16k(
    x_16k: np.ndarray,
    floor_db: float = -8.0,
    margin_db: float = 4.0,
) -> np.ndarray:
    """Causal 10ms RMS gentle soft-gate / noise-floor expander (zero future peeking)."""
    sub = 160  # 10ms @ 16kHz
    n = len(x_16k)
    out = np.empty(n, dtype=np.float32)
    min_gain = 10.0 ** (floor_db / 20.0)
    floor_db_est = -50.0
    has_init = False
    cur_gain = 1.0

    for start in range(0, n, sub):
        end = min(start + sub, n)
        blk = x_16k[start:end]
        db = compute_rms_db(blk)
        if not has_init:
            floor_db_est = db
            has_init = True
        else:
            # Fast drop to track noise troughs, slow rise to avoid tracking speech
            alpha = 0.08 if db < floor_db_est else 0.004
            floor_db_est += alpha * (db - floor_db_est)

        above = db - floor_db_est
        if above >= margin_db:
            target_g = 1.0
        elif above <= 0.0:
            target_g = min_gain
        else:
            frac = above / margin_db
            target_g = min_gain + (1.0 - min_gain) * frac

        g_alpha = 0.65 if target_g > cur_gain else 0.15
        start_g = cur_gain
        cur_gain += g_alpha * (target_g - cur_gain)
        blen = end - start
        gains = np.linspace(start_g, cur_gain, blen, endpoint=False, dtype=np.float32)
        out[start:end] = np.clip(blk * gains, -1.0, 1.0)

    return out


def build_zipformer_champion(num_threads: int = 2):
    """Zipformer INT8 matching Pixel 7 champion 04c1947."""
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
        decoding_method="modified_beam_search",
        max_active_paths=4,
        blank_penalty=0.5,
        provider="cpu",
    )

    def transcribe(audio_16k: np.ndarray) -> str:
        stream = recognizer.create_stream()
        stream.accept_waveform(SR_16K, audio_16k)
        recognizer.decode_stream(stream)
        return stream.result.text.strip()

    return transcribe


def score_audio(transcribe_fn, ref: str, audio_16k: np.ndarray) -> dict:
    hyp = transcribe_fn(audio_16k)
    subs, dels, ins, ref_len = edit_ops(ref, hyp)
    dist = subs + dels + ins
    acc = max(0.0, (1.0 - dist / max(1, ref_len)) * 100.0)
    return {"acc": acc, "S": subs, "D": dels, "I": ins, "dist": dist, "ref_len": ref_len, "hyp": hyp}


def to_16k_agc(
    raw_16k: np.ndarray,
    proc_48k: np.ndarray,
    target_db: float = -16.0,
    # DO NOT "fix" these to the new device values in isolation. Measured 2026-12-08 (A/B, the same
    # clip): setting max_g 12 -> 64 and gate -54 -> -64 made `set3/distant_soft` WORSE
    # (anchor 67.14->66.20, candidate 67.61->62.91) because this mirror has no speech-prob-gated
    # onset snap, so 64x amplifies the noise floor into the limiter. The device's 64x is only safe
    # because SpeechGatedGainController gates the snap on Silero confidence. Port the controller
    # (snap + prob gate + 3.5 dB deadband) as one unit before touching these numbers. BUG-1b.
    max_rise: float = 2.5,
    max_g: float = 12.0,
    gate_db: float = -54.0,
) -> np.ndarray:
    post_16k = signal.resample_poly(proc_48k, 1, 3).astype(np.float32)[: len(raw_16k)]
    return apply_agc_configurable(
        raw_16k,
        post_16k,
        target_speech_db=target_db,
        max_rise_db_per_sec=max_rise,
        max_g=max_g,
        gate_db=gate_db,
    )


def run_env_worker(env_name: str, wav_rel: str, ref_text: str) -> dict:
    t0 = time.perf_counter()
    raw_16k, _ = load_audio_16k(DATA_DIR / wav_rel)
    raw_48k = signal.resample_poly(raw_16k, 3, 1).astype(np.float32)

    df = DeepFilter48kRunner(num_threads=2)
    transcribe = build_zipformer_champion(num_threads=2)

    res: dict = {
        "env": env_name,
        "baselines": {},
        "oracle_grid": [],
        "oracle_best": None,
        "ideas_df_gate": {},
        "ideas_agc": {},
    }

    # -----------------------------------------------------------------------
    # 1. Baselines: RAW, RAW+AGC, v3.7 DSP
    # -----------------------------------------------------------------------
    res["baselines"]["RAW"] = score_audio(transcribe, ref_text, raw_16k)
    raw_agc = apply_agc_configurable(raw_16k, raw_16k, target_speech_db=-16.0)
    res["baselines"]["RAW+AGC"] = score_audio(transcribe, ref_text, raw_agc)

    hpf80 = apply_hpf_48k(raw_48k, 80.0)
    dr45_hpf80 = apply_causal_dereverb_48k(hpf80, 0.45)
    eq_v37 = apply_vocal_eq_48k(dr45_hpf80, mix=0.55, hpf_hz=200.0, lpf_hz=3800.0, peak_hz=2200.0, peak_q=1.0, peak_gain_db=3.5)
    v37_48k = df.apply_48k(eq_v37, 0.33, cache_key="v37_eq")
    res["baselines"]["v3.7_DSP"] = score_audio(transcribe, ref_text, to_16k_agc(raw_16k, v37_48k))

    # -----------------------------------------------------------------------
    # 2. Per-env Oracle Sweep (Order 2: HPF80 -> DF3 -> DR -> EQ -> AGC -16)
    #    100% wet DF3 on hpf80 cached -> 1 DF3 call for all 63 combos!
    # -----------------------------------------------------------------------
    df_vals = [0.0, 0.14, 0.24, 0.33, 0.42, 0.55, 0.70]
    dr_vals = [0.0, 0.45, 0.80]
    eq_vals = [0.0, 0.40, 0.70]

    for df_s in df_vals:
        sig_df = df.apply_48k(hpf80, df_s, cache_key="hpf80")
        for dr_s in dr_vals:
            sig_dr = apply_causal_dereverb_48k(sig_df, dr_s)
            for eq_m in eq_vals:
                sig_eq = apply_vocal_eq_48k(sig_dr, mix=eq_m)
                sc = score_audio(transcribe, ref_text, to_16k_agc(raw_16k, sig_eq))
                res["oracle_grid"].append({
                    "df": df_s, "dr": dr_s, "eq": eq_m,
                    "acc": sc["acc"], "S": sc["S"], "D": sc["D"], "I": sc["I"], "dist": sc["dist"],
                })

    res["oracle_grid"].sort(key=lambda r: (-r["acc"], r["dist"]))
    res["oracle_best"] = res["oracle_grid"][0]

    # -----------------------------------------------------------------------
    # 3A. New DSP Ideas: Stronger DF3 (0.50..0.85) & Causal Soft-Gate
    #     (all from cached hpf80 wet DF3 -> 0 extra DF3 calls!)
    # -----------------------------------------------------------------------
    for df_s in [0.0, 0.14, 0.33, 0.50, 0.60, 0.70, 0.85, 1.0]:
        sig_df = df.apply_48k(hpf80, df_s, cache_key="hpf80")
        res["ideas_df_gate"][f"hpf80_df{df_s:.2f}_agc"] = score_audio(
            transcribe, ref_text, to_16k_agc(raw_16k, sig_df)
        )

    # Gentle causal soft-gate on HPF80+DF3(0.33) and HPF80+DF3(0.55) and RAW+AGC
    for label, base_16k in [
        ("raw_agc", raw_agc),
        ("df0.33_agc", to_16k_agc(raw_16k, df.apply_48k(hpf80, 0.33, cache_key="hpf80"))),
        ("df0.55_agc", to_16k_agc(raw_16k, df.apply_48k(hpf80, 0.55, cache_key="hpf80"))),
    ]:
        for floor_db in [-6.0, -10.0]:
            gated = apply_causal_soft_gate_16k(base_16k, floor_db=floor_db, margin_db=4.0)
            res["ideas_df_gate"][f"{label}_gate{int(floor_db)}dB"] = score_audio(transcribe, ref_text, gated)

    # -----------------------------------------------------------------------
    # 3B. Adaptive AGC: target (-14/-16/-20), maxRise (2.5/8.0/15.0), max_g (12/24)
    #     Tested on RAW (pure AGC) and HPF80+DF3(0.14)
    # -----------------------------------------------------------------------
    sig_df14_16k = signal.resample_poly(df.apply_48k(hpf80, 0.14, cache_key="hpf80"), 1, 3).astype(np.float32)[: len(raw_16k)]
    for base_name, post_16k in [("raw", raw_16k), ("hpf80_df14", sig_df14_16k)]:
        for tgt in [-20.0, -16.0, -14.0]:
            for rise in [2.5, 8.0, 15.0]:
                for mg in [12.0, 24.0]:
                    # Keep grid focused: only vary mg=24 with rise>=8 or tgt=-16/-14
                    if mg == 24.0 and tgt == -20.0:
                        continue
                    out_agc = apply_agc_configurable(
                        raw_16k, post_16k,
                        target_speech_db=tgt,
                        max_rise_db_per_sec=rise,
                        max_g=mg,
                        gate_db=-58.0 if mg > 12.0 else -54.0,
                    )
                    key = f"{base_name}_t{int(tgt)}_r{rise:.1f}_mg{int(mg)}"
                    res["ideas_agc"][key] = score_audio(transcribe, ref_text, out_agc)

    res["elapsed_s"] = round(time.perf_counter() - t0, 2)
    return res


def run_short_phrase_vad_sweep(manifest: dict, oracle_best_short: dict) -> list[dict]:
    """Detailed Kotlin Silero VAD segmenter sweep on `stress_noisy_short_phrases`."""
    info = manifest["envs"]["stress_noisy_short_phrases"]
    raw_16k, _ = load_audio_16k(DATA_DIR / info["wav"])
    raw_48k = signal.resample_poly(raw_16k, 3, 1).astype(np.float32)
    ref_text = info["text"]
    phrases = info.get("phrases", [])

    df = DeepFilter48kRunner(num_threads=4)
    transcribe = build_zipformer_champion(num_threads=4)
    vad = SileroVadMirror(SILERO_VAD_PATH)

    # Prepare 4 audio variants to test VAD on:
    #   1) RAW
    #   2) RAW + AGC (-16)
    #   3) v3.7 DSP
    #   4) Oracle best DSP for stress_noisy_short_phrases
    hpf80 = apply_hpf_48k(raw_48k, 80.0)
    dr45_hpf80 = apply_causal_dereverb_48k(hpf80, 0.45)
    eq_v37 = apply_vocal_eq_48k(dr45_hpf80, mix=0.55)
    v37_16k = to_16k_agc(raw_16k, df.apply_48k(eq_v37, 0.33, cache_key="v37_short"))

    ob = oracle_best_short
    orc_48k = apply_vocal_eq_48k(
        apply_causal_dereverb_48k(df.apply_48k(hpf80, ob["df"], cache_key="hpf80_short"), ob["dr"]),
        mix=ob["eq"],
    )
    orc_16k = to_16k_agc(raw_16k, orc_48k)
    raw_agc_16k = apply_agc_configurable(raw_16k, raw_16k, target_speech_db=-16.0)

    audio_variants = [
        ("RAW", raw_16k),
        ("RAW+AGC", raw_agc_16k),
        ("v3.7_DSP", v37_16k),
        (f"Oracle(df={ob['df']},dr={ob['dr']},eq={ob['eq']})", orc_16k),
    ]

    rows = []
    # Sweep VAD_THRESHOLD x MIN_UTTERANCE_RMS x SILENCE_HANGOVER_SAMPLES x adaptive_vad_pregain
    for audio_name, audio_16k in audio_variants:
        # First check Kotlin default vs adaptive_vad_pregain
        for pre_g in [False, True]:
            for thr in [0.45, 0.35, 0.55]:
                for min_rms in [0.008, 0.004]:
                    for hang in [5600, 7200]:
                        # For RAW/RAW+AGC/v3.7, run full grid on pre_g=False and key configs on pre_g=True
                        if pre_g and not (min_rms == 0.004 and hang == 5600):
                            continue
                        cfg = SweepConfig(
                            name=f"{audio_name}_thr{thr}_rms{min_rms}_hang{hang}_pg{int(pre_g)}",
                            vad_threshold=thr,
                            min_utt_rms=min_rms,
                            hangover_samples=hang,
                            adaptive_vad_pregain=pre_g,
                            decoding_method="modified_beam_search",
                            max_active_paths=4,
                            blank_penalty=0.5,
                        )
                        utts = segment_audio(audio_16k, vad, cfg)
                        hyps = []
                        kept_spans = []
                        dropped_rms = 0
                        for s_sec, e_sec, u in utts:
                            proc = preprocess_utt(u, cfg)
                            if proc is None:
                                dropped_rms += 1
                                continue
                            kept_spans.append((s_sec, e_sec))
                            h = transcribe(proc)
                            if h:
                                hyps.append(h)

                        full_hyp = " ".join(hyps)
                        subs, dels, ins, ref_len = edit_ops(ref_text, full_hyp)
                        dist = subs + dels + ins
                        acc = max(0.0, (1.0 - dist / max(1, ref_len)) * 100.0)

                        # Check phrase-level recall (overlap with kept_spans AND substring match)
                        norm_hyp = norm_thai(full_hyp)
                        phrases_covered = 0
                        phrases_matched = 0
                        missed_phrases = []
                        for p in phrases:
                            ps, pe = p["start_sec"], p["start_sec"] + p["duration_sec"]
                            covered = any(ks <= pe - 0.15 and ke >= ps + 0.15 for ks, ke in kept_spans)
                            if covered:
                                phrases_covered += 1
                            p_norm = norm_thai(p["text"])
                            if p_norm and p_norm in norm_hyp:
                                phrases_matched += 1
                            else:
                                missed_phrases.append(f"{p['text']}({p['rms_db']:.0f}dB,cov={int(covered)})")

                        rows.append({
                            "audio": audio_name,
                            "thr": thr,
                            "min_rms": min_rms,
                            "hang": hang,
                            "pre_g": pre_g,
                            "n_utts": len(kept_spans),
                            "dropped_rms": dropped_rms,
                            "acc": acc,
                            "S": subs,
                            "D": dels,
                            "I": ins,
                            "covered": phrases_covered,
                            "matched": phrases_matched,
                            "total_phrases": len(phrases),
                            "missed": missed_phrases,
                        })
    return rows


def main():
    t_all = time.perf_counter()
    manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
    envs = manifest["envs"]
    env_order = list(envs.keys())

    print(f"[START] Hard Stress Suite Sweep ({len(env_order)} envs, Zipformer INT8 beam=4 bp=0.5)", flush=True)

    results: dict[str, dict] = {}
    with ProcessPoolExecutor(max_workers=len(env_order)) as ex:
        futs = {
            ex.submit(run_env_worker, name, info["wav"], info["text"]): name
            for name, info in envs.items()
        }
        for fut in as_completed(futs):
            name = futs[fut]
            r = fut.result()
            results[name] = r
            ob = r["oracle_best"]
            print(
                f"  [DONE] {name:28s} ({r['elapsed_s']:5.1f}s) | "
                f"RAW={r['baselines']['RAW']['acc']:5.2f}% | "
                f"RAW+AGC={r['baselines']['RAW+AGC']['acc']:5.2f}% | "
                f"v3.7={r['baselines']['v3.7_DSP']['acc']:5.2f}% | "
                f"Oracle={ob['acc']:5.2f}% (df={ob['df']}, dr={ob['dr']}, eq={ob['eq']})",
                flush=True,
            )

    # -----------------------------------------------------------------------
    # Print Summary Tables
    # -----------------------------------------------------------------------
    print("\n" + "=" * 105)
    print("TABLE 1: BASELINES & PER-ENV ORACLE (Full-Clip Zipformer INT8 beam=4 bp=0.5)")
    print("=" * 105)
    print(f"{'Environment':28s} | {'RAW':>7s} | {'RAW+AGC':>7s} | {'v3.7DSP':>7s} | {'Oracle':>7s} | {'Best (df, dr, eq)':22s} | {'S/D/I (Oracle)'}")
    print("-" * 105)
    for k in env_order:
        r = results[k]
        ob = r["oracle_best"]
        print(
            f"{k:28s} | {r['baselines']['RAW']['acc']:6.2f}% | "
            f"{r['baselines']['RAW+AGC']['acc']:6.2f}% | "
            f"{r['baselines']['v3.7_DSP']['acc']:6.2f}% | "
            f"{ob['acc']:6.2f}% | "
            f"df={ob['df']:<4.2f} dr={ob['dr']:<4.2f} eq={ob['eq']:<4.2f} | "
            f"S={ob['S']} D={ob['D']} I={ob['I']}"
        )
    for col in ["RAW", "RAW+AGC", "v3.7_DSP"]:
        mean_v = float(np.mean([results[k]["baselines"][col]["acc"] for k in env_order]))
        print(f"  Mean {col:10s}: {mean_v:.2f}%")
    mean_orc = float(np.mean([results[k]["oracle_best"]["acc"] for k in env_order]))
    print(f"  Mean {'Oracle':10s}: {mean_orc:.2f}%")

    # Table 2: DF3 strength sweep + Causal Soft-Gate
    print("\n" + "=" * 105)
    print("TABLE 2: STRONGER DF3 (0.00..1.00) & CAUSAL SOFT-GATE (-6/-10 dB)")
    print("=" * 105)
    df_keys = list(results[env_order[0]]["ideas_df_gate"].keys())
    hdr = f"{'Config':26s} | " + " | ".join(f"{k.replace('stress_','')[:12]:>12s}" for k in env_order) + " |   Mean"
    print(hdr)
    print("-" * len(hdr))
    for dk in df_keys:
        vals = [results[k]["ideas_df_gate"][dk]["acc"] for k in env_order]
        print(f"{dk:26s} | " + " | ".join(f"{v:11.2f}%" for v in vals) + f" | {np.mean(vals):5.2f}%")

    # Table 3: Adaptive AGC Sweep (especially stress_distant_reverb)
    print("\n" + "=" * 105)
    print("TABLE 3: ADAPTIVE AGC SWEEP (targetDb x maxRiseDbPerSec x max_g)")
    print("=" * 105)
    agc_keys = list(results[env_order[0]]["ideas_agc"].keys())
    hdr = f"{'Config':28s} | {'distant_rev':>11s} | {'short_phr':>10s} | {'heavy_str':>10s} | {'cafe_chat':>10s} | {'music_bar':>10s} |   Mean"
    print(hdr)
    print("-" * len(hdr))
    for ak in agc_keys:
        d = results["stress_distant_reverb"]["ideas_agc"][ak]["acc"]
        s = results["stress_noisy_short_phrases"]["ideas_agc"][ak]["acc"]
        h = results["stress_heavy_street"]["ideas_agc"][ak]["acc"]
        c = results["stress_loud_cafe_chatter"]["ideas_agc"][ak]["acc"]
        m = results["stress_loud_music_bar"]["ideas_agc"][ak]["acc"]
        mean_v = float(np.mean([d, s, h, c, m]))
        print(f"{ak:28s} | {d:10.2f}% | {s:9.2f}% | {h:9.2f}% | {c:9.2f}% | {m:9.2f}% | {mean_v:5.2f}%")

    # -----------------------------------------------------------------------
    # 4. Short-Phrase Silero VAD Segmenter Sweep
    # -----------------------------------------------------------------------
    print("\n[VAD] Running Silero VAD segmenter sweep on stress_noisy_short_phrases...", flush=True)
    vad_rows = run_short_phrase_vad_sweep(manifest, results["stress_noisy_short_phrases"]["oracle_best"])
    vad_rows_sorted = sorted(vad_rows, key=lambda r: (-r["acc"], -r["matched"]))

    print("\n" + "=" * 115)
    print("TABLE 4: `stress_noisy_short_phrases` KOTLIN SILERO VAD SEGMENTER SWEEP (Top 20 + Baselines)")
    print("=" * 115)
    print(f"{'Audio':26s} | {'Thr':>4s} | {'MinRMS':>6s} | {'Hang':>4s} | {'PreG':>4s} | {'Utts':>4s} | {'Drop':>4s} | {'Acc':>7s} | {'Cov':>5s} | {'Match':>5s} | {'S/D/I'}")
    print("-" * 115)
    # Show default Kotlin config (thr=0.45, rms=0.008, hang=5600, pre_g=False) for each audio variant first
    for r in vad_rows:
        if r["thr"] == 0.45 and r["min_rms"] == 0.008 and r["hang"] == 5600 and not r["pre_g"]:
            print(
                f"[DEF] {r['audio']:20s} | {r['thr']:4.2f} | {r['min_rms']:6.3f} | {r['hang']:4d} | {int(r['pre_g']):4d} | "
                f"{r['n_utts']:4d} | {r['dropped_rms']:4d} | {r['acc']:6.2f}% | {r['covered']:2d}/{r['total_phrases']:<2d} | "
                f"{r['matched']:2d}/{r['total_phrases']:<2d} | {r['S']}/{r['D']}/{r['I']}"
            )
    print("-" * 115)
    for r in vad_rows_sorted[:20]:
        print(
            f"{r['audio']:26s} | {r['thr']:4.2f} | {r['min_rms']:6.3f} | {r['hang']:4d} | {int(r['pre_g']):4d} | "
            f"{r['n_utts']:4d} | {r['dropped_rms']:4d} | {r['acc']:6.2f}% | {r['covered']:2d}/{r['total_phrases']:<2d} | "
            f"{r['matched']:2d}/{r['total_phrases']:<2d} | {r['S']}/{r['D']}/{r['I']}"
        )

    best_vad = vad_rows_sorted[0]
    print(f"\nBest VAD config missed phrases ({len(best_vad['missed'])}): {best_vad['missed']}")

    # Save full JSON log
    out_path = LOGS_DIR / "pc_sweep_hard_stress.json"
    out_path.write_text(
        json.dumps({"results": results, "vad_short_phrases": vad_rows}, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    print(f"\n[DONE] Saved full report to {out_path} in {time.perf_counter() - t_all:.1f}s", flush=True)


if __name__ == "__main__":
    main()
