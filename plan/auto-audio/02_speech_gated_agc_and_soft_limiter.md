# Task 02: Speech-Gated AGC (`-18 dBFS`) & Soft-Knee Peak Limiter

## Goal
Build `SpeechGatedGainController.kt` (pure Kotlin, zero Android deps) to solve the hardest part of adaptive audio: keeping voice at the optimal `-18 dBFS` sweet spot for Cloud Whisper, OpenAI Realtime, and Android Native without pumping background noise or clipping G1 LC3 audio.

## Algorithm
1. **Speech Gate (Freeze on Silence/Noise):**
   - Only update gain when `isSpeechActive == true` (`yamnet.speechProb >= 0.35f` AND `rawRmsDb >= noiseFloorDb + 6f`).
   - During silence, traffic, or pure music, **freeze** current gain (zero noise pumping).
2. **Asymmetric Slew toward `-18 dBFS`:**
   - Measure `postFilterRmsDb` during active speech.
   - `errorDb = -18f - postFilterRmsDb`
   - Attack up slowly (`max +3 dB/sec`) for distant speakers; duck quickly (`max -10 dB/sec`) for loud close speech.
   - Clamp to per-mic `MicCalibration` (`minGain..maxGain`).
3. **Soft-Knee Peak Limiter (`tanh`):**
   - Apply smoothly above `-2 dBFS` (`threshold = 0.80f * 32767f`) so sudden loud sounds round off instead of hard-clipping.
   - Report `limiterActive: Boolean` for the OBS-style dev meter.
4. **Dead-Audio / Over-Filter Guard:**
   - If `rawRmsDb > -32 dBFS` during speech AND `postFilterRmsDb < rawRmsDb - 20 dB`, flag `overFilterBackoff = true` and automatically drop DF strength by 0.25 / disable RNNoise.

## Unit Tests
- `SpeechGatedGainControllerTest.kt`: Verify gain freezes in silence, rises gently on soft speech, ducks quickly on loud speech, respects G1 vs Phone clamps, soft-limiter never overflows `Short.MAX_VALUE`, and over-filter backoff triggers when post-filter speech is crushed.
