import math
from collections import deque
from pathlib import Path
import numpy as np
import onnxruntime as ort
from scipy import signal

SR_16K = 16_000
SR_48K = 48_000
DF_MODEL_PATH = Path(r"C:\Users\Jordan\workspace\G1-Companion\app\src\main\assets\deepfilter_v3.onnx")
SILERO_MODEL_PATH = Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\models\silero_vad.onnx")

FEATURE_DIM = 17  # 16 causal acoustic/state/mic features + Silero VAD v5 speech_prob
OUTPUT_DIM = 4    # [df_strength(0..1), hp_prob(0..1), target_db_norm(0..1), clarity_score(0..1)]


class SileroVadOnnx:
    """Exact Silero VAD v5 ONNX runner (16kHz, 512-sample chunks + 64-sample context)."""

    def __init__(self, model_path: Path = SILERO_MODEL_PATH):
        opts = ort.SessionOptions()
        opts.intra_op_num_threads = 1
        self.session = ort.InferenceSession(str(model_path), sess_options=opts, providers=["CPUExecutionProvider"])
        self.reset()

    def reset(self):
        self.state = np.zeros((2, 1, 128), dtype=np.float32)
        self.context = np.zeros((1, 64), dtype=np.float32)
        self.sr = np.array(SR_16K, dtype=np.int64)

    def prob_for_chunk_512(self, chunk_512: np.ndarray) -> float:
        x = chunk_512.astype(np.float32).reshape(1, 512)
        x_ctx = np.concatenate([self.context, x], axis=1)
        out, self.state = self.session.run(
            ["output", "stateN"],
            {"input": x_ctx, "state": self.state, "sr": self.sr},
        )
        self.context = x[:, -64:]
        return float(out[0, 0])

    def probs_100ms(self, audio_16k: np.ndarray) -> np.ndarray:
        """Compute max Silero speech_prob per 100ms (1600-sample) frame causally."""
        self.reset()
        n_frames = len(audio_16k) // 1600
        probs = np.zeros(n_frames, dtype=np.float32)
        step = 512
        # Process all 512-sample blocks sequentially and map each to its 100ms frame
        for start in range(0, len(audio_16k) - step + 1, step):
            p = self.prob_for_chunk_512(audio_16k[start : start + step])
            f_idx = (start + step // 2) // 1600
            if f_idx < n_frames and p > probs[f_idx]:
                probs[f_idx] = p
        return probs


class DeepFilterV3Onnx:
    """Bit-exact Python mirror of Android DeepFilterNetHelper.kt."""

    def __init__(self, model_path: Path = DF_MODEL_PATH):
        opts = ort.SessionOptions()
        opts.intra_op_num_threads = 2
        opts.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
        self.session = ort.InferenceSession(str(model_path), sess_options=opts, providers=["CPUExecutionProvider"])
        self.frame_samples = 480
        self.state_size = 45304

    def enhance_16k(self, audio_16k: np.ndarray) -> np.ndarray:
        """Run DeepFilterNet v3 at 48kHz on a 16kHz float32 clip and return 100% enhanced 16kHz audio."""
        if len(audio_16k) == 0:
            return audio_16k.copy()
        audio_48k = signal.resample_poly(audio_16k, 3, 1).astype(np.float32)
        pad = (-len(audio_48k)) % self.frame_samples
        if pad:
            audio_48k = np.pad(audio_48k, (0, pad))

        states = np.zeros(self.state_size, dtype=np.float32)
        atten = np.array([0.0], dtype=np.float32)
        out_48k = np.empty_like(audio_48k)

        for i in range(0, len(audio_48k), self.frame_samples):
            frame = audio_48k[i : i + self.frame_samples]
            enhanced, states = self.session.run(
                ["enhanced_audio_frame", "new_states"],
                {"input_frame": frame, "states": states, "atten_lim_db": atten},
            )
            out_48k[i : i + self.frame_samples] = enhanced

        out_16k = signal.resample_poly(out_48k, 1, 3).astype(np.float32)
        return out_16k[: len(audio_16k)]


def apply_highpass_16k(audio_16k: np.ndarray, cutoff_hz: float = 80.0) -> np.ndarray:
    sos = signal.butter(2, cutoff_hz, btype="highpass", fs=SR_16K, output="sos")
    return signal.sosfilt(sos, audio_16k).astype(np.float32)


def simulate_mic_profile(audio_16k: np.ndarray, mic: str, rng: np.random.Generator = None) -> np.ndarray:
    """Simulate Phone, Bluetooth HFP, and G1 LC3 mic characteristics cleanly."""
    if mic == "phone":
        return audio_16k.astype(np.float32).copy()
    if mic == "bluetooth":
        # HFP wideband/narrowband bandpass + slight compression grit
        sos = signal.butter(3, [220.0, 6200.0], btype="bandpass", fs=SR_16K, output="sos")
        x = signal.sosfilt(sos, audio_16k).astype(np.float32)
        if rng is not None:
            x = x + rng.normal(0.0, 0.0015, size=len(x)).astype(np.float32)
        return np.clip(x, -1.0, 1.0)
    if mic == "g1":
        # G1 glasses LC3 mic: ~20-24 dB quieter raw signal + mild high-freq rolloff + faint LC3 floor
        sos = signal.butter(2, [120.0, 6800.0], btype="bandpass", fs=SR_16K, output="sos")
        x = signal.sosfilt(sos, audio_16k).astype(np.float32) * 0.09  # ~ -21 dB
        if rng is not None:
            x = x + rng.normal(0.0, 0.0006, size=len(x)).astype(np.float32)
        return np.clip(x, -1.0, 1.0)
    raise ValueError(f"Unknown mic profile: {mic}")


def compute_rms_db(frame: np.ndarray) -> float:
    if len(frame) == 0:
        return -90.0
    rms = float(np.sqrt(np.mean(frame.astype(np.float64) ** 2)))
    if rms <= 1e-5:
        return -90.0
    return float(np.clip(20.0 * math.log10(rms), -90.0, 0.0))


def apply_agc_and_soft_limit(
    raw_16k: np.ndarray,
    post_filter_16k: np.ndarray,
    target_speech_db: float = -16.0,
    mic: str = "phone",
) -> tuple:
    """Exact mirror of SpeechGatedGainController.kt on 100ms frames."""
    if mic == "g1":
        min_g, max_g, gain, gate_db = 1.0, 50.0, 18.0, -70.0
    elif mic == "bluetooth":
        min_g, max_g, gain, gate_db = 0.5, 15.0, 2.5, -56.0
    else:
        min_g, max_g, gain, gate_db = 0.5, 12.0, 2.0, -54.0

    frame_len = int(0.1 * SR_16K)  # 100ms
    dt = 0.1
    out = np.zeros_like(post_filter_16k, dtype=np.float32)
    env_db = -30.0
    has_env = False
    limiter_hits = []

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
                max_delta = 2.5 * dt if err >= 0.0 else 6.0 * dt
                step = max(-max_delta, min(max_delta, err))
                gain = float(np.clip(10.0 ** ((gain_db + step) / 20.0), min_g, max_g))

        scaled = p_frame * gain
        knee = 0.80
        headroom = 1.0 - knee
        abs_s = np.abs(scaled)
        over = abs_s > knee
        hit_rate = float(np.mean(over)) if len(scaled) > 0 else 0.0
        limiter_hits.append(hit_rate)
        if np.any(over):
            excess = (abs_s[over] - knee) / headroom
            compressed = knee + headroom * np.tanh(excess)
            scaled = scaled.copy()
            scaled[over] = np.sign(scaled[over]) * compressed
        out[start:end] = np.clip(scaled, -1.0, 1.0)

    return out, limiter_hits


class CausalFeatureExtractor:
    """Computes the exact 16 causal features every 100ms (zero future peeking)."""

    def __init__(self, mic: str = "phone"):
        self.mic = mic
        self.rms_history = deque(maxlen=30)  # 3.0s causal rolling window
        self.prev_df = 0.33
        self.prev_gain_norm = 0.5
        self.prev_gate = 0.0

    def extract_frame(
        self,
        raw_frame_16k: np.ndarray,
        post_filter_rms_db: float,
        limiter_hit_rate: float,
        silero_speech_prob: float = 0.0,
    ) -> np.ndarray:
        raw_db = compute_rms_db(raw_frame_16k)
        self.rms_history.append(raw_db)
        noise_floor_db = float(np.percentile(self.rms_history, 15))
        snr_db = raw_db - noise_floor_db

        # FFT spectral features on 100ms frame (1600 samples)
        win = raw_frame_16k * np.hanning(len(raw_frame_16k))
        spec = np.abs(np.fft.rfft(win)) + 1e-9
        power = spec ** 2
        freqs = np.fft.rfftfreq(len(win), d=1.0 / SR_16K)
        total_p = float(np.sum(power)) + 1e-12

        low_ratio = float(np.sum(power[freqs < 300.0]) / total_p)
        speech_ratio = float(np.sum(power[(freqs >= 300.0) & (freqs <= 3400.0)]) / total_p)
        high_ratio = float(np.sum(power[freqs > 3400.0]) / total_p)

        # Spectral flatness (geometric mean / arithmetic mean)
        geo = float(np.exp(np.mean(np.log(power + 1e-12))))
        arith = float(np.mean(power) + 1e-12)
        flatness = float(np.clip(geo / arith, 0.0, 1.0))

        # Zero-crossing rate
        zcr = float(np.mean(raw_frame_16k[:-1] * raw_frame_16k[1:] < 0.0)) if len(raw_frame_16k) > 1 else 0.0

        post_drop_db = float(np.clip(raw_db - post_filter_rms_db, -10.0, 40.0))

        mic_phone = 1.0 if self.mic == "phone" else 0.0
        mic_bt = 1.0 if self.mic == "bluetooth" else 0.0
        mic_g1 = 1.0 if self.mic == "g1" else 0.0

        return np.array(
            [
                (raw_db + 90.0) / 90.0,          # 0: normalized raw RMS [0..1]
                (noise_floor_db + 90.0) / 90.0,  # 1: normalized noise floor [0..1]
                np.clip(snr_db / 40.0, -0.5, 1.5),  # 2: SNR
                low_ratio,                       # 3: <300 Hz wind/traffic
                speech_ratio,                    # 4: 300-3400 Hz voice band
                high_ratio,                      # 5: >3400 Hz hiss/cymbals
                flatness,                        # 6: spectral flatness
                np.clip(zcr * 5.0, 0.0, 1.0),    # 7: scaled ZCR
                post_drop_db / 30.0,             # 8: post-filter attenuation
                float(np.clip(limiter_hit_rate * 10.0, 0.0, 1.0)),  # 9: limiter hit rate
                self.prev_df,                    # 10: previous DF strength
                self.prev_gain_norm,             # 11: previous target gain norm
                self.prev_gate,                  # 12: previous speech gate
                mic_phone,                       # 13: mic one-hot
                mic_bt,                          # 14: mic one-hot
                mic_g1,                          # 15: mic one-hot
                float(np.clip(silero_speech_prob, 0.0, 1.0)),  # 16: Silero VAD v5 speech prob
            ],
            dtype=np.float32,
        )


def apply_speech_gate_with_preroll(
    audio_16k: np.ndarray,
    gate_probs_100ms: np.ndarray,
    open_thresh: float = 0.45,
    close_thresh: float = 0.30,
    preroll_frames: int = 4,   # 400ms lookback so word starts are NEVER chopped
    hangover_frames: int = 5,  # 500ms tail so word ends are NEVER clipped
) -> tuple:
    """Returns (gated_audio_16k, sent_ratio, gate_mask_frames)."""
    n_frames = len(gate_probs_100ms)
    mask = np.zeros(n_frames, dtype=np.bool_)
    is_open = False
    hang = 0

    for i in range(n_frames):
        p = gate_probs_100ms[i]
        if not is_open:
            if p >= open_thresh:
                is_open = True
                hang = hangover_frames
                # Flush pre-roll ring buffer!
                start_pre = max(0, i - preroll_frames)
                mask[start_pre : i + 1] = True
        else:
            if p >= close_thresh:
                hang = hangover_frames
                mask[i] = True
            elif hang > 0:
                hang -= 1
                mask[i] = True
            else:
                is_open = False

    frame_len = int(0.1 * SR_16K)
    gated = np.zeros_like(audio_16k, dtype=np.float32)
    for i, keep in enumerate(mask):
        if keep:
            s = i * frame_len
            e = min(s + frame_len, len(audio_16k))
            gated[s:e] = audio_16k[s:e]

    sent_ratio = float(np.mean(mask)) if n_frames > 0 else 1.0
    return gated, sent_ratio, mask
