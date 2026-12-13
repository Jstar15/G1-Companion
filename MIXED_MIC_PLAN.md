# Experimental Mixed Microphone Plan

## Hardware contract (Option A, agreed)

- **Mixed** is available on Android as two simultaneous streams:
  - **G1 BLE mic** + **one primary mic** (Phone or Bluetooth).
- **Phone + Bluetooth simultaneously is not offered**; Android routes Bluetooth SCO over the phone mic.
- If the glasses are disconnected, Mixed silently degrades to the selected primary mic.
- Mixing is to **one mono 48 kHz PCM stream**; no stereo/beamforming yet. Every existing ASR engine
  expects mono, so this avoids changing the downstream contract.

## Implemented (first slice)

- `AudioSource.MIXED` in `MicLoopbackController`.
- `PcmMixBus`: primary-mic clock + secondary G1 ring, per-source clamp, 2 s cap.
- `LiveTranscriptionService.listenFromMixed()`: starts a G1 LC3 collector and mixes it with the
  phone/BT capture before `dispatchProcessedAudio`.
- Mixed option in the microphone picker.
- Tappable **Mic · <source>** pill on **Translate** and **Transcribe**, opening their mic pickers.
- Single-source Phone/BT/G1 paths are untouched.

## Still to do

1. Add the same mic pill to **Quick Note**, **Companion AI**, and the **Walkie** surface.
2. Add explicit **Mixed pair selection** in Settings: primary (Phone/BT) + G1, with availability
   indicators. Current Mixed uses Phone as primary.
3. Quick Note: `VoiceNotesViewModel` currently forces Phone and does not use `listenFromMixed`;
   either add an `AudioRecorderService` mixed path or keep Quick Note single-source explicitly.
4. Device A/B: connect the glasses, confirm `START MIXED ... glasses=true`, verify both streams
   contribute and measure ASR CER vs Phone-only and G1-only on the same clip.
5. Test failure/fallback: glasses disconnected, G1 packets stop, BT unavailable, route change.
6. Only after “not worse” evidence: try delay alignment, per-source gain, then optional beamforming.

## Acceptance gate

- **No existing single-source regression.**
- Mixed must be at least as good as the best single source on the same clip set; a win is not
  required for the first experiment, but a clear loss is a reject.
- Any missing-secondary fallback must produce the same result as primary-only.

## Status

- Source slice implemented and compiled; debug build only.
- No APK published, per the current release policy.
- Last verified mixed start reported `glasses=false` because the glasses were not connected during
  that run; it correctly fell back to the primary mic. The G1-present path still needs a device run.
