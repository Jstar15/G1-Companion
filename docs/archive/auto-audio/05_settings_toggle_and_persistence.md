# Task 05: Settings Master Toggle & Persistence

## Goal
Add the master `Auto-Adaptive Audio` ON/OFF toggle in `SettingsViewModel.kt` and `SettingsScreen.kt` (persisted in `SharedPreferences("g1_settings")` under `"auto_adaptive_audio"`, defaulting to `false`).

## UX Details
- Clear switch card in **Settings → Audio Processing**:
  - Title: **Auto-Adaptive Audio**
  - Subtitle: *"Automatically adjusts DeepFilter, RNNoise, and Speech-Gated Gain based on your environment (Speech / Music / Noise)."*
- When `Auto-Adaptive Audio` is **ON**:
  - Manual HPF / DeepFilter / RNNoise / Gain controls show an `"Auto-Managed"` badge (still readable, visually dimmed so there's zero confusion about what's in control).
- Sync `autoAdaptiveAudioEnabled` to all 3 `LiveTranscriptionController` instances (AI, Translate, Transcribe).
