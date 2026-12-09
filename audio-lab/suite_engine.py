"""
Suite engine: one model load, cached anchor, candidate-only path.

The old eval path (`train_v3_multiknob_policy._eval_env_worker`) rebuilds a 150 MB Zipformer and a
Silero session **for every clip**, then runs three full DSP chains (v3.7 anchor, v3_yam candidate,
v3_zero diagnostic). Measured 23 s/clip — of which roughly two thirds is work whose answer we already
know or never use:

  * the v3.7 anchor is deterministic per clip -> cache it forever (`logs/suite/anchor_cache.json`)
  * v3_zero is a diagnostic -> not run in normal cycles
  * the recogniser/VAD are stateless -> load once per process, not once per clip

This module keeps the exact same DSP order and constants as `_eval_env_worker` — it is a
re-plumbing, not a reimplementation. Any behavioural change here would invalidate comparisons with
the numbers already in `logs/suite/`.

Usage:
    from suite_engine import SuiteEngine
    eng = SuiteEngine()
    row = eng.score(clip, policy_path, mode="candidate")
"""

from __future__ import annotations

import hashlib
import json
import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))

DATA_DIR = ROOT / "data"
CACHE_DIR = ROOT / "logs" / "suite"
CACHE_DIR.mkdir(parents=True, exist_ok=True)
ANCHOR_CACHE = CACHE_DIR / "anchor_cache.json"

# v3.7 anchor knobs — fixed forever, this is the "hand-tuned rules" baseline.
ANCHOR_KNOBS = {"df": 0.33, "hp": 1.0, "tgt_db": -16.0, "dr": 0.45, "eq": 0.55}


def _text_key(text: str) -> str:
    return hashlib.sha1(text.encode("utf-8")).hexdigest()[:12]


CACHE_VERSION = "v4norm"  # bump when the scoring path changes; invalidates stale anchors


# Device decode filters — SherpaZipformerThaiTranscriber.kt
MIN_UTT_RMS = 0.0015           # ~-56 dBFS absolute safety net (was 0.004 hard drop)
MIN_PEAK_SILERO = 0.60         # require confident speech peak before decoding
MIN_ACTIVE_SAMPLES = 2_880     # 180 ms of actual Silero speech
GUARD_MIN_RMS = 0.025          # ~-32 dBFS post-AGC
GUARD_MIN_SILERO = 0.85
GUARD_MIN_ACTIVE_SAMPLES = 4_000
HALLUCINATION_PRIORS = {"สวัสดีครับ", "สวัสดีค่ะ", "สวัสดี", "อืม", "เอ่อ", "อ่า"}
RUBBISH = {
    "blank audio", "no speech", "nospeech", "silence", "silent", "audio blank", "blank",
    "music", "♪", "inaudible", "background noise", "laughter", "noise", "",
}


def transcript_is_useful(text: str) -> bool:
    """Mirror of WhisperTranscriptFilter.isUseful (Kotlin), simplified to the Thai path."""
    t = text.strip()
    if not t:
        return False
    if (t.startswith("[") and t.endswith("]")) or (t.startswith("(") and t.endswith(")")):
        return False
    words = t.lower().split()
    if len(words) >= 3 and all(w == words[0] for w in words):
        return False
    norm = t.lower().replace("_", " ").replace("[", "").replace("]", "").replace("(", "").replace(")", "").strip()
    return norm not in RUBBISH and norm.replace(".", "").strip() not in RUBBISH


def cache_key(clip: dict) -> str:
    """Stable identity of a clip for the anchor cache: same audio + same reference text."""
    return f"{CACHE_VERSION}|{clip['wav']}|{_text_key(clip['text'])}"


def is_clean_scene(prior: tuple[float, float, float]) -> bool:
    """Clean-room bypass for the trust gate.

    The gate exists to reject background music/chatter. On clean speech it occasionally drops long
    valid segments — measured on `heavy_thai_news_report`: 2 of 6 segments dropped, 80.9% -> 71.7%.
    Mirrors the DSP's own clean-room bypass: speech-dominant, little music, low noise => don't gate.
    """
    sp, mu, ns = prior
    return sp >= 0.60 and mu < 0.15 and ns < 0.20


def kotlin_quantize(knobs: dict, raw_db: float, prior: tuple[float, float, float]) -> dict:
    """Full mirror of NeuralAdaptiveAudioEngine's `canSwitch` quantisation.

    The device never applies the continuous network output. Every knob is locked to a small discrete
    set and only updated during speech pauses:
        df  -> {0.0, 0.14, 0.24, 0.36}     dr -> {0.0, 0.30, 0.45, 0.80}
        eq  -> {0.0, 0.45, 0.55}           tgt -> -16.0 dBFS (fixed)
    Scoring the raw means is a real error: on `hard_cafe_voodoo` the difference between
    dr=0.7091 and dr=0.71 alone flips the transcript from 18.42% to 36.84%, because the decoder is a
    step function of its input. Quantise first, then score.
    """
    sp, mu, ns = prior
    has_yamnet = (sp > 0.0) or (mu > 0.0) or (ns > 0.0)
    clean_room = has_yamnet and sp >= 0.40 and mu < 0.15 and ns < 0.18 and raw_db > -41.0
    music_scene = has_yamnet and mu >= 0.25

    df_ema = float(knobs["df"])
    dr_ema = float(knobs["dr"])
    eq_ema = float(knobs["eq"])

    if clean_room:
        df = 0.0
    elif music_scene:
        df = 0.36
    elif df_ema < 0.19 and has_yamnet and sp >= 0.35 and ns >= 0.20:
        df = 0.14
    elif df_ema < 0.30:
        df = 0.24
    elif df_ema < 0.45:
        df = 0.36
    elif df_ema < 0.65:
        df = 0.60
    else:
        # Full suppression. Measured 2026-12-08: worth +21.1 on hard_cafe_voodoo and +27.7 on
        # heavy_thai_street_khaosan, but -12..-22 on clips where the dry signal carries the speech.
        # A per-clip decision — which is why it has to be in the action space.
        df = 1.0

    if clean_room:
        dr = 0.0
    elif dr_ema < 0.36 and music_scene:
        dr = 0.30
    elif dr_ema < 0.62:
        dr = 0.45
    else:
        dr = 0.80

    if clean_room:
        eq = 0.0
    elif music_scene:
        eq = 0.55 if eq_ema >= 0.50 else 0.45
    elif eq_ema < 0.18:
        eq = 0.0
    elif eq_ema < 0.50:
        eq = 0.45
    else:
        eq = 0.55

    return {"df": df, "hp": 1.0 if float(knobs["hp"]) >= 0.5 else 0.0, "dr": dr, "eq": eq, "tgt_db": -16.0}


class SuiteEngine:
    """Holds the expensive objects for the lifetime of a process."""

    def __init__(
        self,
        num_threads: int = 2,
        quantize_df: bool = False,
        segment: bool = True,
        device_filters: bool = True,
        trust_gate: bool = False,
        device_agc: bool = True,
        max_active_paths: int = 4,
        blank_penalty: float = 0.5,
        hangover_ms: int = 350,
        vad_threshold: float = 0.45,
        pre_roll_ms: int = 250,
    ):
        import onnxruntime as ort
        from pc_sweep_hard_stress import build_zipformer_champion
        from train_v3_multiknob_policy import MODELS_DIR

        import sherpa_onnx
        from eval_offline_thai_asr import ensure_zipformer

        md = ensure_zipformer()
        # Built directly (not via build_zipformer_champion) so the decoder's per-token log-probs are
        # reachable: `stream.result.ys_log_probs` is the trust gate's strongest missing signal —
        # confident news transcription is high, hallucinated café chatter is low.
        self._rec = sherpa_onnx.OfflineRecognizer.from_transducer(
            encoder=str(next(md.glob("encoder-*.int8.onnx"))),
            decoder=str(next(md.glob("decoder-*.int8.onnx"))),
            joiner=str(next(md.glob("joiner-*.int8.onnx"))),
            tokens=str(md / "tokens.txt"),
            num_threads=num_threads,
            decoding_method="modified_beam_search",
            max_active_paths=max_active_paths,
            blank_penalty=blank_penalty,
            provider="cpu",
        )
        self.transcribe = lambda a: self._decode(a)[0]
        self.vad = None
        self.ort = ort
        self._sessions: dict[str, object] = {}
        self._df_mod = None
        self._models_dir = MODELS_DIR
        self.quantize_df = quantize_df
        self.segment = segment
        self.device_filters = device_filters
        self.trust_gate = trust_gate
        self.device_agc = device_agc
        self.hangover_ms = hangover_ms
        self.vad_threshold = vad_threshold
        self.pre_roll_ms = pre_roll_ms
        self._gate = None
        self.gate_threshold = 0.5
        self._seg_vad = None

        # Anchor cache is loaded lazily and shared across workers via the json file.
        self.anchor_cache: dict[str, dict] = {}
        if ANCHOR_CACHE.exists():
            try:
                self.anchor_cache = json.loads(ANCHOR_CACHE.read_text(encoding="utf-8"))
            except Exception:
                self.anchor_cache = {}

    # -- lazy helpers -----------------------------------------------------------------
    def _session(self, policy_path: Path):
        key = str(policy_path)
        if key not in self._sessions:
            self._sessions[key] = self.ort.InferenceSession(key, providers=["CPUExecutionProvider"])
        return self._sessions[key]

    def _df(self):
        if self._df_mod is None:
            from pc_sweep_dsp import DeepFilter48kRunner

            self._df_mod = DeepFilter48kRunner(num_threads=2)
        return self._df_mod

    # -- scoring ----------------------------------------------------------------------
    def _pipeline(self, raw_16k, raw_48k, knobs, cache_key):
        from pc_sweep_dsp import apply_causal_dereverb_48k, apply_hpf_48k, apply_vocal_eq_48k
        from pc_sweep_hard_stress import to_16k_agc

        x = apply_hpf_48k(raw_48k, 80.0) if knobs["hp"] >= 0.5 else raw_48k
        x = apply_causal_dereverb_48k(x, knobs["dr"])
        x = apply_vocal_eq_48k(
            x, mix=knobs["eq"], hpf_hz=200.0, lpf_hz=3800.0, peak_hz=2200.0, peak_q=1.0, peak_gain_db=3.5
        )
        x = self._df().apply_48k(x, knobs["df"], cache_key=cache_key)

        if self.device_agc:
            from agc_mirror import run_agc
            from scipy import signal as _sig

            post16 = _sig.resample_poly(x, 1, 3).astype(np.float32)[: len(raw_16k)]
            mix_db = 20.0 * np.log10(max(1e-9, float(np.sqrt(np.mean(raw_16k.astype(np.float64) ** 2)))))
            pre_g = float(np.clip(10.0 ** ((-22.0 - mix_db) / 20.0), 1.0, 18.0)) if -68.0 < mix_db < -24.0 else 1.0
            probs = self._vad().probs_100ms(np.clip(raw_16k * pre_g, -1.0, 1.0))
            return run_agc(raw_16k, post16, probs, mic="phone", target_db=knobs["tgt_db"])

        return to_16k_agc(raw_16k, x, target_db=knobs["tgt_db"])

    def score(self, clip: dict, policy_path: Path, mode: str = "candidate") -> dict:
        """mode: 'anchor' (cached, DSP-only), 'candidate', or 'both'.

        Note: the DF runner keeps a per-instance cache keyed by string, so the key must be unique
        per (clip, mode, df) or a shared engine would silently reuse another clip's filtered audio.
        """
        from eval_offline_thai_asr import load_audio_16k
        from scipy import signal

        wav_key = cache_key(clip)
        want_anchor = mode in ("anchor", "both")
        want_candidate = mode in ("candidate", "both")

        cached = self.anchor_cache.get(wav_key)
        need_anchor_work = want_anchor and cached is None

        if not want_candidate and not need_anchor_work and cached is not None:
            return {"anchor": cached, "candidate": None}

        raw_16k, _ = load_audio_16k(DATA_DIR / clip["wav"])
        raw_48k = signal.resample_poly(raw_16k, 3, 1).astype(np.float32)

        out = {"anchor": cached, "candidate": None}

        if need_anchor_work:
            post = self._pipeline(raw_16k, raw_48k, ANCHOR_KNOBS, cache_key=f"{wav_key}:anchor")
            sc = self._score_post(post, clip["text"])
            rec = {
                "acc": round(sc["acc"], 2),
                "S": sc["S"],
                "D": sc["D"],
                "I": sc["I"],
                "ref_len": sc["ref_len"],
            }
            self.anchor_cache[wav_key] = rec
            out["anchor"] = rec

        if want_candidate:
            from train_v3_multiknob_policy import infer_policy_on_wav

            sess = self._session(policy_path)
            pred = infer_policy_on_wav(raw_16k, sess, self._vad(), clip["prior"])
            if self.quantize_df:
                from dsp_core import compute_rms_db

                knobs = kotlin_quantize(pred, compute_rms_db(raw_16k), clip["prior"])
            else:
                knobs = {
                    "df": float(pred["df"]),
                    "hp": float(pred["hp"]),
                    "dr": float(pred["dr"]),
                    "eq": float(pred["eq"]),
                    "tgt_db": float(pred["tgt_db"]),
                }
            post = self._pipeline(
                raw_16k, raw_48k, knobs, cache_key=f"{wav_key}:cand:{knobs['df']:.3f}"
            )
            sc = self._score_post(post, clip["text"], apply_gate=self.trust_gate)
            out["candidate"] = {
                "acc": round(sc["acc"], 2),
                "S": sc["S"],
                "D": sc["D"],
                "I": sc["I"],
                "ref_len": sc["ref_len"],
                "knobs": knobs,
            }

        return out

    def score_with_knobs(self, clip: dict, knobs: dict) -> dict:
        """Score a clip with an explicit knob vector — used by the solver (L1) instead of the policy."""
        from eval_offline_thai_asr import load_audio_16k
        from scipy import signal

        raw_16k, _ = load_audio_16k(DATA_DIR / clip["wav"])
        raw_48k = signal.resample_poly(raw_16k, 3, 1).astype(np.float32)
        key = f"{cache_key(clip)}:k{knobs['df']:.2f}:{knobs['dr']:.2f}:{knobs['eq']:.2f}:{knobs['hp']:.0f}"
        post = self._pipeline(raw_16k, raw_48k, knobs, cache_key=key)
        return self._score_post(post, clip["text"])

    def _decode(self, utt: np.ndarray) -> tuple[str, float]:
        """Decode one segment, returning (text, mean per-token log-prob)."""
        s = self._rec.create_stream()
        s.accept_waveform(16_000, utt.astype(np.float32))
        self._rec.decode_stream(s)
        r = s.result
        text = (r.text or "").strip()
        lps = getattr(r, "ys_log_probs", None)
        lp = float(np.mean(lps)) if lps is not None and len(lps) else 0.0
        return text, lp

    def _score_post(self, post: np.ndarray, text: str, apply_gate: bool = False) -> dict:
        """Decode like the device: Silero-segment first, then decode each ≤10 s utterance.

        Decoding a whole 117 s clip as one utterance (the old `score_audio` path) is wrong twice
        over: it is not what the phone does, and Zipformer's attention over ~11 700 frames blows up
        memory — that is the `bad allocation` crash with 4 workers on set1/ladder/e2e.
        """
        from run_phone_benchmark import edit_ops

        if not self.segment:
            from pc_sweep_hard_stress import score_audio

            return score_audio(self.transcribe, text, post)

        segs = self._segment(post)
        drops = {"quiet": 0, "peak": 0, "active": 0, "hallu": 0, "useless": 0, "gate": 0}
        hyps: list[str] = []
        for (st, en, utt) in segs:
            probs = None
            if self.device_filters or apply_gate:
                probs = self._vad().probs_100ms(utt)
            if self.device_filters:
                rms = float(np.sqrt(np.mean(utt.astype(np.float64) ** 2))) if len(utt) else 0.0
                peak = float(np.max(probs)) if len(probs) else 0.0
                active = int(sum(1 for p in probs if p >= 0.45)) * 1_600
                # Mirrors SherpaZipformerThaiTranscriber.shouldDecodeSegment: the old absolute RMS
                # floor silently dropped quiet-but-real speech. Quiet is only disqualifying when
                # Silero saw no genuine speech in the segment either.
                if not (rms >= MIN_UTT_RMS or active >= MIN_ACTIVE_SAMPLES):
                    drops["quiet"] += 1
                    continue
                if peak < MIN_PEAK_SILERO:
                    drops["peak"] += 1
                    continue
                if active < MIN_ACTIVE_SAMPLES:
                    drops["active"] += 1
                    continue
            h, conf = self._decode(utt)
            if apply_gate and self._gate_p(utt, en - st, probs, conf) < self.gate_threshold:
                drops["gate"] += 1
                continue
            if self.device_filters:
                if h in HALLUCINATION_PRIORS and (
                    rms < GUARD_MIN_RMS or peak < GUARD_MIN_SILERO or active < GUARD_MIN_ACTIVE_SAMPLES
                ):
                    drops["hallu"] += 1
                    continue
                if not transcript_is_useful(h):
                    drops["useless"] += 1
                    continue
            if h:
                hyps.append(h)
        hyp = "".join(hyps)
        S, D, I, ref_len = edit_ops(text, hyp)
        acc = max(0.0, (1.0 - (S + D + I) / max(1, ref_len)) * 100.0)
        return {
            "acc": acc, "S": S, "D": D, "I": I, "ref_len": ref_len, "hyp": hyp,
            "segs": len(segs), "decoded": len(hyps), "drops": drops,
        }

    def _segment(self, post: np.ndarray):
        from pc_sweep_zipformer import SILERO_VAD_PATH, SileroVadMirror, SweepConfig, segment_audio

        if self._seg_vad is None:
            self._seg_vad = SileroVadMirror(SILERO_VAD_PATH)
        self._seg_vad.reset()
        # Device constants: SherpaZipformerThaiTranscriber.kt
        cfg = SweepConfig(
            name="device",
            vad_threshold=self.vad_threshold,
            pre_roll_samples=int(16_000 * self.pre_roll_ms / 1000),
            hangover_samples=int(16_000 * self.hangover_ms / 1000),
            min_utt_samples=7_200,       # 450 ms
            max_utt_samples=160_000,     # 10.0 s
            min_utt_rms=0.0015,          # ~-56 dBFS soft floor
        )
        return segment_audio(post, self._seg_vad, cfg)

    def _gate_model(self) -> dict:
        if self._gate is None:
            path = self._models_dir / "utterance_gate.json"
            self._gate = json.loads(path.read_text(encoding="utf-8"))
            self.gate_threshold = float(self._gate["threshold"])
        return self._gate

    def _gate_p(self, utt: np.ndarray, dur: float, probs, logprob: float = 0.0) -> float:
        """P(segment is worth decoding). Features must match `build_segment_labels.feat_row`."""
        from scipy import signal as _sig

        g = self._gate_model()
        x = utt.astype(np.float64)
        rms = float(np.sqrt(np.mean(x**2))) + 1e-12
        peak = float(np.max(np.abs(x))) + 1e-12
        zcr = float(np.mean(np.abs(np.diff(np.sign(x)))) / 2.0) if len(x) > 1 else 0.0
        f, P = _sig.welch(x, fs=16000, nperseg=min(1024, len(x)))
        tot = float(P.sum()) + 1e-18
        pr = probs if (probs is not None and len(probs)) else np.zeros(1, dtype=np.float32)
        feats = {
            "dur_s": dur,
            "rms_db": float(20 * np.log10(rms)),
            "crest_db": float(20 * np.log10(peak / rms)),
            "zcr": zcr,
            "low_ratio": float(P[f < 300].sum() / tot),
            "speech_ratio": float(P[(f >= 300) & (f <= 3400)].sum() / tot),
            "high_ratio": float(P[f > 3400].sum() / tot),
            "flatness": float(np.exp(np.mean(np.log(P + 1e-18))) / (np.mean(P) + 1e-18)),
            "silero_peak": float(np.max(pr)),
            "silero_mean": float(np.mean(pr)),
            "silero_active_ms": int(sum(1 for p in pr if p >= 0.45)) * 100,
            "logprob": float(logprob),
        }
        v = np.array([feats[k] for k in g["features"]], dtype=float)
        z = (v - np.array(g["mean"])) / np.array(g["std"])
        w = np.array(g["weights"])
        return float(1.0 / (1.0 + np.exp(-np.clip(w[0] + float(z @ w[1:]), -30, 30))))

    def _vad(self):
        if self.vad is None:
            # Same class the reference eval uses (`_eval_env_worker`), not the segmenter mirror:
            # `infer_policy_on_wav` calls `probs_100ms`, which only SileroVadOnnx exposes.
            from dsp_core import SileroVadOnnx

            self.vad = SileroVadOnnx(self._models_dir / "silero_vad.onnx")
        return self.vad

    def save_anchor_cache(self) -> None:
        ANCHOR_CACHE.write_text(json.dumps(self.anchor_cache, ensure_ascii=False, indent=2), encoding="utf-8")
