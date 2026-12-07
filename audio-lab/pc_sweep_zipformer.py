"""PC-only fast one-variable-at-a-time sweep for SherpaZipformerThaiTranscriber.kt on Set 4.

Mirrors SherpaZipformerThaiTranscriber.kt + SileroVadHelper.kt + NeuralAdaptiveAudioEngine.kt
on audio-lab/data/set4_fresh_manifest.json and isolates B01, B02, B03, B04, B05, and B08.
"""
from __future__ import annotations

import inspect
import io
import json
import re
import tempfile
import time
import wave
import zipfile
from dataclasses import dataclass
from pathlib import Path

import numpy as np
import onnxruntime as ort
import sherpa_onnx

from run_phone_benchmark import edit_ops, norm_thai

LAB_DIR = Path(__file__).resolve().parent
DATA_DIR = LAB_DIR / "data"
MANIFEST_PATH = DATA_DIR / "set4_fresh_manifest.json"
SILERO_VAD_PATH = LAB_DIR / "models" / "silero_vad.onnx"
ZIPFORMER_DIR = LAB_DIR / "tmp_asr_models" / "sherpa-onnx-zipformer-thai-2024-06-20"
AAR_PATH = LAB_DIR.parent / "app" / "libs" / "sherpa-onnx-static-link-onnxruntime-2.0.3.aar"

SR = 16_000
CHUNK_100MS = 1_600  # 100 ms @ 16 kHz


def load_wav_16k(path: Path) -> np.ndarray:
    with wave.open(str(path), "rb") as wf:
        assert wf.getframerate() == SR, f"Expected 16kHz, got {wf.getframerate()}"
        assert wf.getnchannels() == 1, f"Expected mono, got {wf.getnchannels()}"
        assert wf.getsampwidth() == 2, f"Expected 16-bit PCM, got {wf.getsampwidth()}"
        raw = wf.readframes(wf.getnframes())
    return np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0


class SileroVadMirror:
    """Exact Python mirror of SileroVadHelper.kt (512-sample chunks + 64-sample context)."""

    CHUNK_SIZE = 512
    CONTEXT_SIZE = 64

    def __init__(self, model_path: Path):
        opts = ort.SessionOptions()
        opts.intra_op_num_threads = 1
        opts.inter_op_num_threads = 1
        self.sess = ort.InferenceSession(str(model_path), sess_options=opts, providers=["CPUExecutionProvider"])
        self.sr_arr = np.array(SR, dtype=np.int64)
        self.reset()

    def reset(self) -> None:
        self.state = np.zeros((2, 1, 128), dtype=np.float32)
        self.context64 = np.zeros(self.CONTEXT_SIZE, dtype=np.float32)
        self.pending = np.empty(0, dtype=np.float32)
        self.last_prob = 0.0

    def process16k(self, samples: np.ndarray, pre_gain: float = 1.0) -> float:
        if len(samples) == 0:
            return self.last_prob
        if pre_gain != 1.0:
            scaled = np.clip(samples * pre_gain, -1.0, 1.0).astype(np.float32)
        else:
            scaled = samples.astype(np.float32, copy=False)
        self.pending = np.concatenate([self.pending, scaled]) if len(self.pending) else scaled

        max_prob = -1.0
        read_pos = 0
        n = len(self.pending)
        while n - read_pos >= self.CHUNK_SIZE:
            chunk = self.pending[read_pos : read_pos + self.CHUNK_SIZE]
            inp = np.concatenate([self.context64, chunk])[None, :]
            self.context64 = chunk[-self.CONTEXT_SIZE :].copy()
            out, next_state = self.sess.run(
                None,
                {"input": inp, "state": self.state, "sr": self.sr_arr},
            )
            prob = float(out[0][0])
            if not np.isfinite(prob):
                prob = 1.0
            prob = min(max(prob, 0.0), 1.0)
            self.state = next_state
            if prob > max_prob:
                max_prob = prob
            read_pos += self.CHUNK_SIZE

        if read_pos > 0:
            self.pending = self.pending[read_pos:].copy()
        if max_prob >= 0.0:
            self.last_prob = max_prob
        return self.last_prob


@dataclass
class SweepConfig:
    name: str
    vad_threshold: float = 0.45
    pre_roll_samples: int = 4_000
    hangover_samples: int = 5_600
    min_utt_samples: int = 7_200
    max_utt_samples: int = 112_000
    min_utt_rms: float = 0.008
    adaptive_vad_pregain: bool = False
    pad_lead_ms: int = 0
    pad_tail_ms: int = 0
    rms_norm_db: float | None = None
    decoding_method: str = "greedy_search"
    max_active_paths: int = 4
    blank_penalty: float = 0.0
    overlap_samples: int = 0


def compute_adaptive_pregain(samples16k: np.ndarray) -> float:
    """Exact NeuralAdaptiveAudioEngine.kt formula targeting -22 dBFS for Silero VAD."""
    rms = float(np.sqrt(np.mean(samples16k.astype(np.float64) ** 2)))
    raw_db = 20.0 * np.log10(max(rms, 1e-10))
    if -68.0 < raw_db < -24.0:
        return float(np.clip(10.0 ** ((-22.0 - raw_db) / 20.0), 1.0, 18.0))
    return 1.0


def segment_audio(
    audio: np.ndarray,
    vad: SileroVadMirror,
    cfg: SweepConfig,
) -> list[tuple[float, float, np.ndarray]]:
    """Mirror SherpaZipformerThaiTranscriber.kt segmentation, returning (start_s, end_s, samples)."""
    vad.reset()
    pre_roll = np.empty(0, dtype=np.float32)
    speech_chunks: list[np.ndarray] = []
    speech_len = 0
    speech_start_sample = 0
    in_speech = False
    trailing_silence = 0
    utterances: list[tuple[float, float, np.ndarray]] = []

    n = len(audio)
    pos = 0
    while pos < n:
        end = min(pos + CHUNK_100MS, n)
        chunk = audio[pos:end]
        pre_gain = compute_adaptive_pregain(chunk) if cfg.adaptive_vad_pregain else 1.0
        prob = vad.process16k(chunk, pre_gain=pre_gain)
        is_speech = prob >= cfg.vad_threshold

        if not in_speech:
            if is_speech:
                in_speech = True
                trailing_silence = 0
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

            hit_hangover = trailing_silence >= cfg.hangover_samples
            hit_max = speech_len >= cfg.max_utt_samples
            if hit_hangover or hit_max:
                utt = np.concatenate(speech_chunks)
                if len(utt) >= cfg.min_utt_samples:
                    utterances.append((speech_start_sample / SR, end / SR, utt))
                if hit_max and not hit_hangover and cfg.overlap_samples > 0:
                    tail = utt[-cfg.overlap_samples :].copy()
                    speech_chunks = [tail]
                    speech_len = len(tail)
                    speech_start_sample = end - len(tail)
                    in_speech = True
                    trailing_silence = 0
                    pre_roll = np.empty(0, dtype=np.float32)
                else:
                    speech_chunks = []
                    speech_len = 0
                    in_speech = False
                    trailing_silence = 0
                    pre_roll = np.empty(0, dtype=np.float32)
        pos = end

    # commitAudio() at end of stream
    if in_speech and speech_len >= cfg.min_utt_samples:
        utt = np.concatenate(speech_chunks)
        utterances.append((speech_start_sample / SR, n / SR, utt))

    return utterances


def build_recognizer(
    decoding_method: str = "greedy_search",
    max_active_paths: int = 4,
    blank_penalty: float = 0.0,
) -> sherpa_onnx.OfflineRecognizer:
    encoder = next(ZIPFORMER_DIR.glob("encoder-*.int8.onnx"))
    decoder = next(ZIPFORMER_DIR.glob("decoder-*.int8.onnx"))
    joiner = next(ZIPFORMER_DIR.glob("joiner-*.int8.onnx"))
    tokens = ZIPFORMER_DIR / "tokens.txt"
    return sherpa_onnx.OfflineRecognizer.from_transducer(
        encoder=str(encoder),
        decoder=str(decoder),
        joiner=str(joiner),
        tokens=str(tokens),
        num_threads=4,
        decoding_method=decoding_method,
        max_active_paths=max_active_paths,
        blank_penalty=blank_penalty,
        provider="cpu",
    )


def preprocess_utt(utt: np.ndarray, cfg: SweepConfig) -> np.ndarray | None:
    if len(utt) < cfg.min_utt_samples:
        return None
    rms = float(np.sqrt(np.mean(utt.astype(np.float64) ** 2)))
    if rms < cfg.min_utt_rms:
        return None

    out = utt.astype(np.float32, copy=True)

    # B03: Per-utterance RMS normalization (capped at 20x gain, peak-limited to 0.95)
    if cfg.rms_norm_db is not None:
        target_rms = 10.0 ** (cfg.rms_norm_db / 20.0)
        gain = min(target_rms / max(rms, 1e-8), 20.0)
        out = out * gain
        peak = float(np.max(np.abs(out)))
        if peak > 0.95:
            out = out * (0.95 / peak)

    # B01: Silence padding around utterance before decode_stream
    if cfg.pad_lead_ms > 0 or cfg.pad_tail_ms > 0:
        lead = np.zeros(int(SR * cfg.pad_lead_ms / 1000), dtype=np.float32)
        tail = np.zeros(int(SR * cfg.pad_tail_ms / 1000), dtype=np.float32)
        out = np.concatenate([lead, out, tail])

    return out


def eval_config(
    cfg: SweepConfig,
    manifest: dict,
    audio_cache: dict[str, np.ndarray],
    vad: SileroVadMirror,
    rec_cache: dict[tuple, sherpa_onnx.OfflineRecognizer],
    verbose_short: bool = False,
) -> dict:
    rec_key = (cfg.decoding_method, cfg.max_active_paths, cfg.blank_penalty)
    if rec_key not in rec_cache:
        rec_cache[rec_key] = build_recognizer(*rec_key)
    rec = rec_cache[rec_key]

    env_acc: dict[str, float] = {}
    env_details: dict[str, dict] = {}
    total_ref = 0
    total_err = 0
    total_audio_sec = 0.0
    total_decode_sec = 0.0
    total_utts = 0
    short_recall = 0

    for env_name, info in manifest["envs"].items():
        audio = audio_cache[env_name]
        dur_sec = len(audio) / SR
        total_audio_sec += dur_sec

        segs = segment_audio(audio, vad, cfg)
        decoded_segs: list[tuple[float, float, str, float]] = []
        parts: list[str] = []
        for s_start, s_end, raw_utt in segs:
            proc = preprocess_utt(raw_utt, cfg)
            if proc is None:
                continue
            t0 = time.perf_counter()
            stream = rec.create_stream()
            stream.accept_waveform(SR, proc)
            rec.decode_stream(stream)
            txt = stream.result.text.strip()
            dt = time.perf_counter() - t0
            total_decode_sec += dt
            total_utts += 1
            decoded_segs.append((s_start, s_end, txt, dt * 1000.0))
            if txt:
                parts.append(txt)

        hyp = " ".join(parts).strip()
        ref = info["text"]
        subs, dels, ins, ref_len = edit_ops(ref, hyp)
        dist = subs + dels + ins
        acc = max(0.0, (1.0 - dist / max(1, ref_len)) * 100.0)
        env_acc[env_name] = acc
        env_details[env_name] = {
            "acc": acc,
            "S": subs,
            "D": dels,
            "I": ins,
            "ref_len": ref_len,
            "utts": len(decoded_segs),
            "raw_segs": len(segs),
            "hyp": hyp,
        }
        total_ref += ref_len
        total_err += dist

        if env_name == "short_phrases":
            phrases = info["phrases"]
            matched_count = 0
            if verbose_short:
                print("\n--- Baseline Short Phrases Per-Phrase Recall (12 phrases) ---")
                print(f"{'#':>2} | {'Start':>5} | {'Dur':>4} | {'RMS':>5} | {'Ref':<18} | {'Status':<8} | {'Decoded Segment(s)'}")
                print("-" * 88)
            for idx, p in enumerate(phrases, 1):
                p_start = p["start_sec"]
                p_end = p_start + p["duration_sec"]
                p_ref = p["text"]
                p_norm = norm_thai(p_ref)
                # Find decoded segments overlapping [p_start - 0.3, p_end + 0.6]
                ov = [t for (ss, se, t, _) in decoded_segs if se >= p_start - 0.1 and ss <= p_end + 0.3]
                ov_txt = " ".join(t for t in ov if t).strip()
                ov_norm = norm_thai(ov_txt)
                ps, pd, pi, pr = edit_ops(p_ref, ov_txt)
                p_acc = max(0.0, (1.0 - (ps + pd + pi) / max(1, pr)) * 100.0)
                if p_norm and (p_norm in ov_norm or p_acc >= 70.0):
                    status = "HIT" if p_norm in ov_norm else f"NEAR({p_acc:.0f}%)"
                    matched_count += 1
                elif ov_txt:
                    status = f"PART({p_acc:.0f}%)"
                else:
                    # Check if raw VAD even segmented it
                    raw_ov = [u for (ss, se, u) in segs if se >= p_start - 0.1 and ss <= p_end + 0.3]
                    if not raw_ov:
                        status = "MISS:VAD"
                    else:
                        u_rms = max(float(np.sqrt(np.mean(u.astype(np.float64) ** 2))) for u in raw_ov)
                        status = f"MISS:RMS({u_rms:.4f})" if u_rms < cfg.min_utt_rms else "MISS:ASR"
                if verbose_short:
                    print(
                        f"{idx:2d} | {p_start:5.2f} | {p['duration_sec']:4.2f} | {p['rms_db']:5.1f} | "
                        f"{p_ref:<18} | {status:<12} | {ov_txt}"
                    )
            short_recall = matched_count
            if verbose_short:
                print(f"Short phrases recall: {matched_count}/{len(phrases)} | raw VAD segs={len(segs)}, decoded={len(decoded_segs)}")

    overall_acc = max(0.0, (1.0 - total_err / max(1, total_ref)) * 100.0)
    rtf = total_decode_sec / max(0.01, total_audio_sec)
    avg_ms = (total_decode_sec * 1000.0) / max(1, total_utts)
    return {
        "name": cfg.name,
        "overall_acc": overall_acc,
        "env_acc": env_acc,
        "short_recall": short_recall,
        "rtf": rtf,
        "decode_ms_total": total_decode_sec * 1000.0,
        "decode_ms_avg": avg_ms,
        "total_utts": total_utts,
        "details": env_details,
    }


def check_b08_hotwords_and_lm() -> dict:
    """B08: Inspect sherpa-onnx Python API, Thai tokens/bpe.model, live hotwords test, and Android AAR."""
    sig = str(inspect.signature(sherpa_onnx.OfflineRecognizer.from_transducer))
    tok_lines = (ZIPFORMER_DIR / "tokens.txt").read_text(encoding="utf-8").splitlines()
    has_bpe_model = (ZIPFORMER_DIR / "bpe.model").exists()
    has_bpe_vocab = (ZIPFORMER_DIR / "bpe.vocab").exists()

    encoder = str(next(ZIPFORMER_DIR.glob("encoder-*.int8.onnx")))
    decoder = str(next(ZIPFORMER_DIR.glob("decoder-*.int8.onnx")))
    joiner = str(next(ZIPFORMER_DIR.glob("joiner-*.int8.onnx")))
    tokens = str(ZIPFORMER_DIR / "tokens.txt")

    # Test hotwords with modeling_unit="cjkchar" vs "bpe" (creating a temporary bpe.vocab from tokens.txt if needed)
    hw_tests = {}
    with tempfile.TemporaryDirectory() as td:
        hw_file = Path(td) / "hotwords.txt"
        hw_file.write_text("สวัสดีครับ\nขอบคุณมากค่ะ\nอาณานิคม\n", encoding="utf-8")

        # 1) cjkchar (default)
        try:
            rec = sherpa_onnx.OfflineRecognizer.from_transducer(
                encoder=encoder,
                decoder=decoder,
                joiner=joiner,
                tokens=tokens,
                num_threads=4,
                decoding_method="modified_beam_search",
                max_active_paths=4,
                hotwords_file=str(hw_file),
                hotwords_score=1.5,
                modeling_unit="cjkchar",
                provider="cpu",
            )
            st = rec.create_stream()
            st.accept_waveform(SR, np.zeros(SR, dtype=np.float32))
            rec.decode_stream(st)
            hw_tests["cjkchar"] = "OK (loaded & decoded)"
        except Exception as e:
            hw_tests["cjkchar"] = f"ERR: {e}"

        # 2) bpe with bpe.model passed directly as bpe_vocab:
        # Verified to abort C++ process with:
        # "Each line in vocab should contain two items (seperate by space), the first one is bpe token, the second one is score"
        hw_tests["bpe_with_bpe_model"] = (
            "INCOMPATIBLE (C++ abort: bpe_vocab requires text 'token score' per line, not binary SentencePiece bpe.model)"
        )

        # 3) bpe with space-separated vocab (token score) derived from tokens.txt
        vocab_file = Path(td) / "bpe.vocab"
        vocab_lines = []
        for i, line in enumerate(tok_lines):
            parts = line.split()
            if len(parts) >= 2:
                tok = parts[0]
                vocab_lines.append(f"{tok} {-float(i):.4f}")
        vocab_file.write_text("\n".join(vocab_lines) + "\n", encoding="utf-8")
        try:
            rec = sherpa_onnx.OfflineRecognizer.from_transducer(
                encoder=encoder,
                decoder=decoder,
                joiner=joiner,
                tokens=tokens,
                num_threads=4,
                decoding_method="modified_beam_search",
                max_active_paths=4,
                hotwords_file=str(hw_file),
                hotwords_score=1.5,
                modeling_unit="bpe",
                bpe_vocab=str(vocab_file),
                provider="cpu",
            )
            st = rec.create_stream()
            st.accept_waveform(SR, np.zeros(SR, dtype=np.float32))
            rec.decode_stream(st)
            hw_tests["bpe_with_generated_vocab"] = "OK (loaded & decoded)"
        except Exception as e:
            hw_tests["bpe_with_generated_vocab"] = f"ERR: {e}"

    # Inspect Android AAR classes for hotwords & LM support
    aar_info = {}
    if AAR_PATH.exists():
        with zipfile.ZipFile(AAR_PATH) as z:
            jar_bytes = z.read("classes.jar")
        with zipfile.ZipFile(io.BytesIO(jar_bytes)) as jz:
            names = jz.namelist()
            aar_info["lm_classes"] = [n for n in names if "LM" in n or "Lm" in n]
            for cls in [
                "com/k2fsa/sherpa/onnx/OfflineRecognizerConfig.class",
                "com/k2fsa/sherpa/onnx/OfflineModelConfig.class",
            ]:
                data = jz.read(cls)
                strs = set(s.decode() for s in re.findall(rb"[A-Za-z_][A-Za-z0-9_]{3,}", data))
                aar_info[Path(cls).stem] = sorted(
                    s for s in strs
                    if any(k in s.lower() for k in ["hotword", "blank", "modeling", "bpe", "lm", "maxactive", "decoding"])
                )

    return {
        "from_transducer_sig": sig,
        "num_tokens": len(tok_lines),
        "sample_tokens": tok_lines[:15],
        "has_bpe_model": has_bpe_model,
        "has_bpe_vocab": has_bpe_vocab,
        "hotwords_tests": hw_tests,
        "aar_info": aar_info,
    }


def main() -> None:
    import sys

    if "--b08-only" in sys.argv:
        print("=== B08: Hotwords & External LM Feasibility ===")
        print(json.dumps(check_b08_hotwords_and_lm(), indent=2, ensure_ascii=False))
        return

    manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
    audio_cache = {env: load_wav_16k(DATA_DIR / info["wav"]) for env, info in manifest["envs"].items()}
    vad = SileroVadMirror(SILERO_VAD_PATH)
    rec_cache: dict[tuple, sherpa_onnx.OfflineRecognizer] = {}

    configs = [
        # 0. Baseline
        SweepConfig(name="00_Baseline"),

        # 1. B01: Silence Padding
        SweepConfig(name="B01_pad_150_350", pad_lead_ms=150, pad_tail_ms=350),
        SweepConfig(name="B01_pad_250_350", pad_lead_ms=250, pad_tail_ms=350),
        SweepConfig(name="B01_pad_300_400", pad_lead_ms=300, pad_tail_ms=400),

        # 2. B02: Adaptive Silero preGain + Short-Phrase VAD (ONE variable at a time)
        SweepConfig(name="B02_preGain_only", adaptive_vad_pregain=True),
        SweepConfig(name="B02_vad_0.35", vad_threshold=0.35),
        SweepConfig(name="B02_vad_0.30", vad_threshold=0.30),
        SweepConfig(name="B02_minUtt_4800", min_utt_samples=4_800),
        SweepConfig(name="B02_minUtt_3200", min_utt_samples=3_200),

        # 3. B03: Per-Utterance RMS Normalization
        SweepConfig(name="B03_rms_-20dBFS", rms_norm_db=-20.0),
        SweepConfig(name="B03_rms_-18dBFS", rms_norm_db=-18.0),

        # 4. B04: modified_beam_search + blank_penalty
        SweepConfig(name="B04_beam4_bp_0.0", decoding_method="modified_beam_search", max_active_paths=4, blank_penalty=0.0),
        SweepConfig(name="B04_beam4_bp_-0.5", decoding_method="modified_beam_search", max_active_paths=4, blank_penalty=-0.5),
        SweepConfig(name="B04_beam4_bp_-1.0", decoding_method="modified_beam_search", max_active_paths=4, blank_penalty=-1.0),
        SweepConfig(name="B04_beam4_bp_-1.5", decoding_method="modified_beam_search", max_active_paths=4, blank_penalty=-1.5),
        SweepConfig(name="B04_beam4_bp_+0.5", decoding_method="modified_beam_search", max_active_paths=4, blank_penalty=0.5),

        # 5. B05: Overlap Chunking / Max Utt
        SweepConfig(name="B05_7s_ovlp300ms", max_utt_samples=112_000, overlap_samples=4_800),
        SweepConfig(name="B05_10s_no_ovlp", max_utt_samples=160_000, overlap_samples=0),
    ]

    results = []
    for i, cfg in enumerate(configs):
        res = eval_config(cfg, manifest, audio_cache, vad, rec_cache, verbose_short=(i == 0))
        results.append(res)
        print(
            f"[{cfg.name:<18}] Overall={res['overall_acc']:5.2f}% | "
            f"short={res['env_acc']['short_phrases']:5.1f}% ({res['short_recall']:2d}/12) | "
            f"quiet={res['env_acc']['quiet_convo']:5.1f}% | "
            f"street={res['env_acc']['busy_street']:5.1f}% | "
            f"cafe={res['env_acc']['cafe_music']:5.1f}% | "
            f"reverb={res['env_acc']['reverb_drama']:5.1f}% | "
            f"RTF={res['rtf']:.3f}x ({res['decode_ms_total']:.0f}ms / {res['total_utts']}u)",
            flush=True,
        )

    base = results[0]["overall_acc"]
    print("\n" + "=" * 124)
    print(f"{'Experiment':<18} | {'Overall':>7} | {'Delta':>6} | {'Short':>6} {'Rec':>5} | {'Quiet':>6} | {'Street':>6} | {'Cafe':>6} | {'Reverb':>6} | {'RTF':>6} | {'DecMs':>6}")
    print("-" * 124)
    for r in results:
        d = r["overall_acc"] - base
        print(
            f"{r['name']:<18} | {r['overall_acc']:6.2f}% | {d:+5.2f}% | "
            f"{r['env_acc']['short_phrases']:5.1f}% {r['short_recall']:2d}/12 | "
            f"{r['env_acc']['quiet_convo']:5.1f}% | "
            f"{r['env_acc']['busy_street']:5.1f}% | "
            f"{r['env_acc']['cafe_music']:5.1f}% | "
            f"{r['env_acc']['reverb_drama']:5.1f}% | "
            f"{r['rtf']:5.3f}x | {r['decode_ms_total']:6.0f}"
        )

    print("\n=== B08: Hotwords & External LM Feasibility ===")
    b08 = check_b08_hotwords_and_lm()
    print(json.dumps(b08, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
