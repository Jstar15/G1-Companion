# Auto-Adaptive Audio Pipeline (`v1.3`) — Master Plan

**Goal:** Build an optional, zero-impact **Auto-Adaptive Audio Engine** (OBS-style filter chain + Speech-Gated AGC + Soft Limiter + YAMNet read-only side-tap) that works cleanly across **G1 Glasses (LC3)**, **Phone Mic**, and **Bluetooth**, with a master ON/OFF toggle in Settings and a shared Developer-Mode live telemetry visualizer across Translate, Transcribe, and AI Assistant.

**Status:** `0 / 6 Completed` (Planning only — no production code modified yet)

## Architecture Guardrails
1. **Master Toggle (`auto_adaptive_audio`, OFF = 0% overhead):** When disabled, the side-tap is never allocated and manual Settings behave 100% identically to `v1.2`.
2. **Zero-Impact Read-Only Side-Tap:** The hot audio thread (`LiveTranscriptionService`) only performs a `<0.05ms` non-blocking copy of **raw pre-filter 48kHz PCM** into a ring buffer. YAMNet never runs on the audio capture thread.
3. **No Feedback Loop:** All noise-floor, SNR, and YAMNet measurements read **raw pre-filter PCM**. Gain error is measured on **post-filter speech** gated by **pre-filter speech detection**.
4. **Empirical Filter Laws:**
   - Clear speech → `RNNoise OFF`, `DeepFilterNet ~22%`
   - Non-music background noise → `RNNoise ON`, `DeepFilterNet low (25–50%)`
   - Music / TV → `RNNoise OFF`, `DeepFilterNet high (50–90%)`
5. **Developer-Mode-Only Shared UI:** One reusable `AutoAudioTelemetryCard` (OBS-style dual meter + filter strip + YAMNet scores) shown on Live Translation, Transcription, and AI Assistant **only when `developerMode == true`**.

## Tasks
- [ ] `01_audio_telemetry_and_profiles.md` — Pure Kotlin models, per-mic calibration bounds, YAMNet probability → DSP mapping, and 3-window hysteresis state machine + unit tests
- [ ] `02_speech_gated_agc_and_soft_limiter.md` — Speech-Gated `-18 dBFS` AGC (freeze on silence, asymmetric slew) + `tanh` soft-knee peak limiter + unit tests
- [ ] `03_raw_pcm_side_tap_and_yamnet.md` — Non-blocking 48kHz→16kHz read-only ring buffer side-tap + background YAMNet classifier coroutine + unit tests
- [ ] `04_live_transcription_service_integration.md` — Wire Auto-Adaptive Engine into `LiveTranscriptionService` (Phone/BT + G1 Glasses) with dead-audio/over-filter backoff guard and telemetry `StateFlow`
- [ ] `05_settings_toggle_and_persistence.md` — Add `Auto-Adaptive Audio` master ON/OFF toggle in `SettingsViewModel` & `SettingsScreen` (disables/dims manual filter sliders when Auto is ON)
- [ ] `06_obs_style_dev_audio_panel.md` — Build shared OBS-style `AutoAudioTelemetryCard` (RAW/OUT dBFS meter, YAMNet bars, live filter chain pills) and mount in Live Translation, Transcription, and AI Assistant gated behind `developerMode`
