"""
Device-accurate `SpeechGatedGainController` mirror (BUG-1b).

`pc_sweep_hard_stress.to_16k_agc()` is the pre-`c0ffa49` controller: no onset snap, 12x cap, -54 dBFS
gate, 2.5 dB/s rise. The phone now runs -64 / 64x / 15 dB/s with a speech-gated snap. Scoring with the
old mirror made quiet speech unreachable and, worse, changed the *features* (`silero_mean`, `crest_db`,
`rms_db`) enough that models trained on PC data did not transfer to the device (utterance trust gate:
+4.05 PC, -13.5 device).

Constants below are transcribed from `SpeechGatedGainController.kt` and `MicCalibration.forSource`.
Keep them in sync — this file is only useful while it is bit-faithful.
"""

from __future__ import annotations

import math

import numpy as np

SNAP_SPEECH_CONFIDENCE = 0.30
BLIND_VAD_FALLBACK_FRAMES = 30


class SpeechGatedAgc:
    """1:1 port of the Kotlin controller's state machine."""

    def __init__(
        self,
        mic: str = "phone",
        target_db: float = -16.0,
        lock_deadband_db: float = 3.5,
        max_rise_db_per_sec: float = 15.0,
        max_drop_db_per_sec: float = 6.0,
        reacquire_after_silence_ms: float = 1200.0,
        start_gain: float | None = None,
    ) -> None:
        # MicCalibration.forSource (post-c0ffa49)
        if mic == "glasses":
            self.min_gain, self.max_gain, self.base_gain, self.gate_db = 1.0, 64.0, 18.0, -72.0
        elif mic == "bluetooth":
            self.min_gain, self.max_gain, self.base_gain, self.gate_db = 0.5, 64.0, 3.0, -64.0
        else:
            self.min_gain, self.max_gain, self.base_gain, self.gate_db = 0.5, 64.0, 3.0, -64.0

        self.target_db = target_db
        self.deadband = lock_deadband_db
        self.max_rise = max_rise_db_per_sec
        self.max_drop = max_drop_db_per_sec
        self.reacquire_ms = reacquire_after_silence_ms

        self.min_gain_db = 20.0 * math.log10(max(self.min_gain, 0.01))
        self.max_gain_db = 20.0 * math.log10(max(self.max_gain, 0.01))

        self.current_gain = self.base_gain if start_gain is None else start_gain
        self.env_db = -30.0
        self.has_env = False
        self.acquiring = True
        self.active_frames = 0
        self.silence_run_ms = 0.0

    def update(self, raw_db: float, post_db: float, prob: float, dt: float) -> float:
        dt = min(max(dt, 0.01), 0.5)
        energy_active = raw_db > self.gate_db and post_db > (self.gate_db - 10.0)

        if not energy_active:
            self.silence_run_ms += dt * 1000.0
            if self.silence_run_ms >= self.reacquire_ms:
                self.acquiring = True
                self.active_frames = 0
            return self.current_gain
        self.silence_run_ms = 0.0

        if not self.has_env:
            self.env_db = post_db
            self.has_env = True
        else:
            alpha = 0.35 if post_db >= self.env_db else 0.025
            self.env_db += alpha * (post_db - self.env_db)
        self.active_frames += 1

        if self.acquiring:
            snap_db = min(max(self.target_db - self.env_db, self.min_gain_db), self.max_gain_db)
            snap_gain = min(max(10.0 ** (snap_db / 20.0), self.min_gain), self.max_gain)
            raising = snap_gain > self.current_gain
            confident = prob >= SNAP_SPEECH_CONFIDENCE
            blind = self.active_frames >= BLIND_VAD_FALLBACK_FRAMES
            if (not raising) or confident or blind:
                self.acquiring = False
                self.current_gain = snap_gain
            return self.current_gain

        gain_db = 20.0 * math.log10(max(self.current_gain, 0.01))
        error = self.target_db - (self.env_db + gain_db)
        if abs(error) <= self.deadband:
            return self.current_gain

        error = min(max(error, -18.0), 18.0)
        max_delta = self.max_rise * dt if error >= 0.0 else self.max_drop * dt
        step = min(max(error, -max_delta), max_delta)
        self.current_gain = min(max(10.0 ** ((gain_db + step) / 20.0), self.min_gain), self.max_gain)
        return self.current_gain


def apply_gain_soft_limit(x: np.ndarray, gain: float, knee: float = 0.80) -> np.ndarray:
    """tanh soft-knee limiter above -2 dBFS, identical shape to the Kotlin implementation."""
    scaled = x.astype(np.float32) * gain
    headroom = 1.0 - knee
    abs_s = np.abs(scaled)
    over = abs_s > knee
    if np.any(over):
        scaled = scaled.copy()
        excess = (abs_s[over] - knee) / headroom
        scaled[over] = np.sign(scaled[over]) * (knee + headroom * np.tanh(excess))
    return np.clip(scaled, -1.0, 1.0).astype(np.float32)


def run_agc(
    raw_16k: np.ndarray,
    post_16k: np.ndarray,
    probs_100ms: np.ndarray | None = None,
    mic: str = "phone",
    target_db: float = -16.0,
    start_gain: float | None = None,
) -> np.ndarray:
    """Frame-by-frame AGC over 100 ms hops, driven by the same speech prob the device uses."""
    frame = 1600
    n = len(post_16k)
    out = np.empty(n, dtype=np.float32)
    agc = SpeechGatedAgc(mic=mic, target_db=target_db, start_gain=start_gain)
    for i, start in enumerate(range(0, n, frame)):
        end = min(start + frame, n)
        r = raw_16k[start:end]
        p = post_16k[start:end]
        raw_db = 20.0 * math.log10(max(1e-9, float(np.sqrt(np.mean(r.astype(np.float64) ** 2)))))
        post_db = 20.0 * math.log10(max(1e-9, float(np.sqrt(np.mean(p.astype(np.float64) ** 2)))))
        prob = float(probs_100ms[i]) if probs_100ms is not None and i < len(probs_100ms) else 1.0
        gain = agc.update(raw_db, post_db, prob, 0.1)
        out[start:end] = apply_gain_soft_limit(p, gain)
    return out
