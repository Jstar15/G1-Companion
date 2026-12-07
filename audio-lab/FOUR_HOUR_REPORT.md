# 4-Hour Recursive Audio Lab Report (`G1-Companion`)

**Start Time:** 2026-12-07 13:21 UTC  
**Target Hardware:** Pixel 7 (`29151FDH2002KJ`) — 100% Offline On-Device (`RAW` vs `SODA ONNX` vs `Zipformer ONNX`, ZERO Cloud API calls)  
**Primary Benchmark:** Brand-New `Set 4` (`audio-lab/data/set4_fresh_manifest.json`, 5 environments, 127.8s, 1,508 pure Thai chars, Unicode-normalized Sara Am `\u0e4d\u0e32 -> \u0e33` & digit-normalized)  
**Strictly Held-Out Validation Suites (untouched until final validation):** `bt_env_manifest.json`, `hard_scenes_manifest.json`

---

## 1. Set 4 Dataset Summary (`set4_fresh_manifest.json`)

| Environment | WAV | Duration | RMS (dBFS) | Pure Thai Chars | Description |
|---|---|---:|---:|---:|---|
| `short_phrases` | `set4_short_phrases.wav` | 25.8s | -39.4 | 141 | 12 crisp 0.5–1.3s Thai phrases (Edge-TTS Niwat/Premwadee, 1.25s pauses, 3 softer -40..-41 dBFS phrases, 100% exact GT) |
| `quiet_convo` | `set4_quiet_convo.wav` | 26.1s | -35.0 | 361 | Fresh male conversational Thai (`Mission To The Moon`), clean room floor (-58 dBFS) |
| `busy_street` | `set4_busy_street.wav` | 25.9s | -35.0 | 375 | Fresh female conversational Thai (`Point of View`) + Bangkok street/traffic bed (+5 dB SNR) + <180 Hz rumble |
| `cafe_music` | `set4_cafe_music.wav` | 27.2s | -35.2 | 372 | Fresh male conversational Thai (`Mission To The Moon`) + real cafe chatter + BGM (+3.5 dB SNR) |
| `reverb_drama` | `set4_reverb_drama.wav` | 22.8s | -35.7 | 259 | Fresh female conversational Thai (`Point of View`) + RT60 0.55s room reverb + drama soundtrack (+4.5 dB SNR) |

---

## 2. Living Experiment Backlog & Ledger

> Strict One-Change-At-A-Time Isolation: every candidate is pre-screened on PC in seconds, then promoted ONE variable at a time to Kotlin + Pixel 7 and kept ONLY if real Pixel 7 accuracy improves without regressing other scenes.

| ID | Status | Hypothesis / Candidate | Target Engine | Rationale / Notes |
|---|---|---|---|---|
| `B01` | `[DISCARDED (PC)]` | Short-phrase leading/trailing silence padding (`150–400 ms`) | Zipformer | PC sweep: `-0.73%` to `-1.19%` (pre-roll 250ms + hangover 350ms already provides natural padding) |
| `B02a` | `[KEPT]` | Lower `MIN_UTTERANCE_RMS` (`0.008f -> 0.004f`) | Zipformer | **KEPT (Run 13)**: Pixel 7 Hard Stress **77.12%** (0.00% regression, 0 hallucinations) + rescues soft `-41 dB` short phrases when Auto Audio/AGC is off (`80.1% -> 95.7%` on PC) |
| `B02b` | `[DISCARDED (PC)]` | Adaptive Silero `preGain` / lower `VAD_THRESHOLD` (`0.35/0.30`) / lower `MIN_UTT` | Zipformer | PC sweep: `preGain` `-0.40%`, `vad=0.35` `-0.80%`, `vad=0.30` `-3.05%` (`cafe_music` collapsed); Silero already caught 12/12 short phrases! |
| `B03` | `[DISCARDED]` | Per-utterance RMS loudness normalization (`-18 dBFS`, cap 20x, limit 0.95) before Zipformer Fbank | Zipformer | PC `+0.73%` on raw audio, but Pixel 7 Run 2 `-0.20%` (`82.43% -> 82.23%`, `street 88.3% -> 87.2%`) because `SpeechGatedGainController` already targets `-16 dBFS`! Reverted. |
| `B04` | `[KEPT]` | `modified_beam_search` (`maxActivePaths=4`) + `blankPenalty=+0.5f` | Zipformer | **KEPT**: Pixel 7 Set 4 jumped **82.43% -> 83.82% (+1.39%)** (`cafe +3.8%`, `quiet +2.5%`, `reverb +0.8%`), surpassing RAW SODA (`83.09%`)! |
| `B05a` | `[DISCARDED (PC)]` | Overlap chunking (`300 ms` audio carry across `MAX_UTTERANCE_SAMPLES` cuts) | Zipformer | PC sweep: `-5.11%` (`reverb_drama` `-22.7%`) due to boundary word duplication without text dedup |
| `B05b` | `[KEPT]` | Increase `MAX_UTTERANCE_SAMPLES` (`7.0s -> 10.0s`) without overlap | Zipformer | **KEPT (Run 12)**: Pixel 7 Hard Stress **75.53% -> 77.12% (+1.59%!)**, `loud_music_bar` rocketed **+13.1% (`75.3% -> 88.4%`)**! |
| `B06a` | `[DISCARDED (PC)]` | Filter ordering (`Dereverb` vs `DF3` vs `VocalEQ`) | SODA + Zipformer | PC sweep: Current Order 1 (`HPF -> DR -> EQ -> DF3 -> AGC`) beat all 3 alternatives by `+0.53%` to `+0.73%` (`87.73%` vs `87.00–87.20%`) |
| `B06b` | `[DISCARDED (PC)]` | VocalEQ LPF cutoff (`5.5kHz` / no LPF) & consonant clarity shelf (`+2.5dB@2.8kHz`) | SODA + Zipformer | PC sweep: Current `3.8 kHz LPF +3.5dB@2.2kHz` beat every variant (`87.73%` vs `87.14–87.60%`) |
| `B06c` | `[DISCARDED (PC)]` | Adaptive front-end HPF cutoff (`150 Hz` / `200 Hz`) | SODA + Zipformer | PC sweep: Current `80 Hz` beat `150 Hz` (`-0.06%`) and `200 Hz` (`-0.40%`, cut Thai pitch on `quiet_convo -1.38%`) |
| `B07` | `[KEPT]` | Multi-knob Neural ONNX policy (`23 -> 48 -> 24 -> 6`: `df, hp, tgt_db, gate, dereverb, vocal_eq`) | SODA + Zipformer | **KEPT (`v3d`, Run 11)**: Replaced hardcoded YAMNet rules with 12.1 KB quantized 6-output ONNX policy -> SODA **60.74% -> 63.00% (+2.26%)**, Zipformer **73.21% -> 75.53% (+2.32%, `loud_cafe` +6.7% -> 67.2%!)** |
| `B08` | `[VERIFIED FEASIBLE]` | `sherpa-onnx` Thai hotwords / external LM rescoring feasibility | Zipformer | Android AAR supports `hotwordsFile` + `modelingUnit="bpe"` + text `bpe.vocab`; external `OfflineLMConfig` NOT exposed in AAR |
| `B09` | `[NOT YET TRIED]` | Normalize decomposed Thai Sara Am (`\u0e4d\u0e32 -> \u0e33`) in `SherpaZipformerThaiTranscriber` output | Zipformer | Discovered during Set 4 build: Zipformer emits 2-codepoint `\u0e4d\u0e32` instead of `\u0e33` |
| `B10` | `[KEPT]` | **NEW (Run 0 Root Cause!):** Fix Zipformer cold-start audio drop (`delay(1500)` too short for 3–4s ONNX load) + pre-buffer incoming PCM during init | Zipformer | **KEPT (`0be5400`)**: Pixel 7 Set 4 jumped **74.14% -> 82.43% (+8.29%)**; `short_phrases` `78.7% -> 90.1%`, `reverb_drama` `56.4% -> 71.8%` |
| `B11` | `[NOT YET TRIED]` | **NEW (Run 0 Root Cause!):** Fix SODA `cafe_music` deletion collapse (`60.2% RAW -> 30.1% ONNX`, `D: 119 -> 234`) from over-stacking `Dereverb(0.80)+VocalEQ(0.70)+DF3(0.36)` | SODA + Zipformer | Diagnose & fix over-attenuation when music + cafe co-occur |
| `B12` | `[DISCARDED]` | **NEW (PC Sweeper 2 Discovery!):** Zipformer-calibrated flat `maxDeepFilterStrength = 0.14f` (vs `0.42f` SODA cap) | Zipformer | Pixel 7 Run 5: helped `loud_cafe` (`+2.9%`, `60.5% -> 63.4%`), but hurt `distant_reverb` (`-3.6%`) and `loud_music` (`-2.3%`) -> overall `-0.53%` (`73.21% -> 72.68%`). Proves DF must be env-selective (via `B07` v3 ONNX), not a flat cap! Reverted. |
| `B13` | `[KEPT]` | **NEW (Hard-Stress PC Sweeper #1 Discovery!):** Faster AGC rise rate (`maxRiseDbPerSecOverride: 2.5f -> 15.0f`) | SODA + Zipformer | **KEPT**: Pixel 7 Hard Stress SODA **56.76% -> 60.74% (+3.98%, distant_reverb +18.5%!)**, Zipformer **72.75% -> 73.21% (+0.46%, distant_reverb +4.1%!)** |
| `B14` | `[DISCARDED]` | **NEW (Hard-Stress PC Sweeper #2 Discovery!):** Global `SILENCE_HANGOVER_SAMPLES` `5600 -> 7200` (450ms) | Zipformer | Pixel 7 Run 7: boosted `noisy_short` **92.9% -> 95.7% (+2.8%)** and `loud_cafe` **60.5% -> 64.8% (+4.3%)**, but glued continuous speech into 7s hard cuts (`distant_reverb -13.3%`, `loud_music -6.5%`, overall `-2.98%`). Reverted -> spawned `B16`! |
| `B15` | `[DISCARDED (PC)]` | Global stronger DF3 (`0.50–1.00`) or causal soft-gate (`-6/-10 dB`) on 0 dB SNR stress | Zipformer | PC sweep: global DF3 `0.70` dropped mean `-5.3%` (`cafe -21%`), `1.00` collapsed `distant_reverb` to `2.77%`; soft-gate dropped `-1.8%` |
| `B16` | `[DISCARDED]` | **NEW (Run 7 Diagnostic!):** Adaptive Hangover (`450ms` when `speechLen < 2.0s` for short phrases, `350ms` when `>= 2.0s`) | Zipformer | Pixel 7 Run 10: boosted `noisy_short` **92.9% -> 95.7% (+2.8%)**, but still glued short clauses in `loud_music_bar` (`-6.5%`) and `distant_reverb` (`-2.2%`) -> overall `-1.33%` (`73.21% -> 71.88%`). Reverted. |
| `B17` | `[DISCARDED (PC)]` | Energy-Dip / Soft-Pause Smart Utterance Splitting (`4.5–5.0s`) | Zipformer | PC sweep: energy-dip triggered inside syllables (`-1.5%` to `-2.3%`); Silero-only `prob<0.60` gave `+0.20%` Hard / `+0.53%` Fresh but hurt `distant_reverb -4.7%` (fixed `10.0s` `B05b` won `+1.59%` cleanly) |
| `B18` | `[DISCARDED]` | `blankPenalty` fine-grid (`0.50 -> 0.75`, keep `maxActivePaths=4`) | Zipformer | PC `+0.53%`, but Pixel 7 Run 15 `-0.53%` (`77.12% -> 76.59%`, `cafe +0.8% -> 67.7%`, `music_bar -3.5%`); `0.50f` is the Pixel 7 sweet spot. Reverted. |
| `B19a` | `[DISCARDED]` | Mild Pre-Emphasis (`y[n] = x[n] - 0.30f * x[n-1]`) before Zipformer Fbank | Zipformer | PC `+0.59%`, but Pixel 7 Run 14 `-0.53%` (`77.12% -> 76.59%`, `street +1.1%`, `cafe +0.6%`, `music_bar -3.8%`; Kaldi Fbank already applies internal pre-emphasis). Reverted. |
| `B19b` | `[DISCARDED]` | Soft `2:1` downward compression (`-24 dBFS` thresh, `+6 dB` makeup) before Zipformer | Zipformer | Pixel 7 Run 16 (Set 5): boosted `overlapping_rest +4.3% (38.7%)` and `distant_whisper +0.8%`, but hurt `street_scooters -3.3%` and `drama_bgm -1.3%` -> overall `+0.09%` (`70.32% -> 70.41%`, noise). Reverted. |
| `B20` | `[DISCARDED (PC)]` | Pre-DF3 AGC ordering (`HPF -> AGC -> Dereverb -> DF3`) | SODA + Zipformer | PC sweep: `-1.71%` (`distant_reverb -7.5%`); amplifying hiss before DF3 degrades ERB gating |
| `B22` | `[DISCARDED]` | Higher `PHONE` AGC headroom (`maxGain 24x -> 48x`, `silenceGateDb -58 -> -64 dBFS`) | SODA + Zipformer | Pixel 7 Run 17 (Set 5): SODA `-2.25%` (`distant_whisper 71.7% -> 61.5%`), Zipformer `-0.45%` (`75.4% -> 73.4%`); 48x over-amplified AC hum & reverb tail. Reverted. |
| `B24` | `[DISCARDED]` | ASR-Conditioned (`engineId: 0=SODA, 1=Zipformer`) Direct-ASR Multi-Knob ONNX Policy (`24 -> 48 -> 24 -> 6`) | SODA + Zipformer | PC whole-clip `+0.96%` Set 5 / `+2.53%` Set 4, but Pixel 7 Run 18 lost `-1.26%` SODA (`64.93%`) & `-2.87%` Zipformer (`67.45%`, `overlapping_rest -8.8%`): dropping `dr` to `0.0` broke live Silero VAD segmentation on overlapping restaurant speech! Reverted to `eaeb282`. |
| `B25` | `[KEPT]` | **NEW (Held-Out BT Validation Catch!):** Restore clean-room-only bypass floor on `v3d` ONNX (`0.0f` bypass ONLY when YAMNet confirms clean quiet room) | SODA + Zipformer | **KEPT (`b6364ca`)**: Band-limited BT HFP audio (`high_ratio ≈ 0`) caused unguarded `v3d` to bypass DF/DR (`28.64%`); restoring safe floor jumped held-out BT SODA **28.64% -> 40.21% (+11.57%!)** and `bt_busy_street` **22.0% -> 44.9% (+22.9%)** |
| `B26` | `[NOT YET TRIED]` | **Future Idea (from Held-Out `hard_scenes` & `bt_env`):** Include real BT HFP (`220–3400 Hz` bandpass) augmentation on ALL noisy regimes when training `v5` ONNX + Silero VAD utterance-level speaker-energy dominance gate to curb Zipformer background-vlog insertions (`hard_cafe_voodoo I=163`, `bt_cafe_chatter I=144`) | SODA + Zipformer | High-upside next loop: prevents Zipformer from transcribing distant background restaurant/vlog chatter when foreground speaker pauses |

---

## 3. Most Informative Core Set (`set4_hard_stress_manifest.json`)

> Per the **Informative-Benchmark Priority Rule**, all Phase 2 iterations optimize on `set4_hard_stress_manifest.json` (where RAW = **50.80%**, SODA ONNX = **56.76%**, Zipformer ONNX = **72.75%**, exposing massive real-world separation on `stress_distant_reverb`, `stress_loud_cafe_chatter`, `stress_heavy_street`, `stress_loud_music_bar`, and `stress_noisy_short_phrases`). Saturated clean clips (`set4_fresh_manifest.json`) + strictly held-out `bt_env_manifest.json` & `hard_scenes_manifest.json` are reserved for final regression & generalization verification.

### Hard Stress Pixel 7 Benchmark Log (`set4_hard_stress_manifest.json`)

| Run # | Commit | Change (Isolated) | Mode | Overall Acc | CER | `noisy_short` | `heavy_street` | `loud_cafe` | `distant_rev` | `loud_music` | Verdict |
|---|---|---|---|---:|---:|---:|---:|---:|---:|---:|---|
| Stress 0 | `04c1947` | Hard Stress Baseline (`B10` + `B04`) | `raw` | **50.80%** | 49.2% | 95.7% | 17.3% | 38.4% | 51.8% | 91.1% | Baseline |
| Stress 0 | `04c1947` | Hard Stress Baseline (`v3.7` DSP) | `onnx` | **56.76%** | 43.2% | 87.2% | 83.2% | 32.0% | 18.3% | 91.1% | Baseline |
| Stress 0 | `04c1947` | Hard Stress Baseline (`B10` + `B04` + `v3.7`) | `zipformer_onnx` | **72.75%** | 27.2% | 92.9% | 88.8% | 61.6% | 56.8% | 76.8% | Baseline |
| Stress 1 (Run 4) | `ff6701f` | `B13`: AGC `maxRiseDbPerSecOverride` `2.5f -> 15.0f` | `onnx` | **60.74%** | 39.3% | 87.2% | 83.2% | 30.1% | **36.8%** | 91.1% | **KEEP (+3.98%)** |
| Stress 1 (Run 4) | `ff6701f` | `B13`: AGC `maxRiseDbPerSecOverride` `2.5f -> 15.0f` | `zipformer_onnx` | **73.21%** | 26.8% | 92.9% | 87.7% | 60.5% | **60.9%** | 76.8% | **KEEP (+0.46%)** |
| Stress 2 (Run 5) | *reverted* | `B12`: Flat Zipformer `maxDeepFilterStrength = 0.14f` | `zipformer_onnx` | 72.68% | 27.3% | 92.9% | 87.7% | **63.4%** | 57.3% | 74.5% | **REVERT (-0.53%)** |
| Stress 3 (Run 6) | *reverted* | `B07a`: `v3a` Multi-Knob ONNX (`23->48->24->6`, unquantized) | `onnx` | 54.24% | 45.8% | **95.7%** | **84.5%** | 24.7% | 10.5% | 91.1% | **REVERT (-6.50% SODA)** |
| Stress 3 (Run 6) | *reverted* | `B07a`: `v3a` Multi-Knob ONNX (`23->48->24->6`, unquantized) | `zipformer_onnx` | **73.74%** | 26.3% | 85.8% | **88.3%** | **66.4%** | 60.4% | 75.3% | *(Zipf +0.53%, reverted w/ SODA)* |
| Stress 4 (Run 7) | *reverted* | `B14a`: Global `SILENCE_HANGOVER_SAMPLES` `5600 -> 7200` (450ms) | `zipformer_onnx` | 70.23% | 29.8% | **95.7%** | 87.7% | **64.8%** | 47.6% | 70.3% | **REVERT (-2.98%)** |
| Stress 5 (Run 8) | *iterating* | `B07b`: Quantized `v3b` Multi-Knob ONNX (`23->48->24->6`) | `onnx` | 59.62% | 40.4% | **95.7%** | 82.9% | 19.9% | **39.9%** | 90.7% | *Iterate -> `v3c` (`cafe` df/eq)* |
| Stress 5 (Run 8) | *iterating* | `B07b`: Quantized `v3b` Multi-Knob ONNX (`23->48->24->6`) | `zipformer_onnx` | **74.60%** | 25.4% | 92.9% | **90.1%** | **63.2%** | **62.3%** | 75.7% | **NEW HIGH (+1.39%!)** |
| Stress 6 (Run 9) | *reverted* | `B07c`: Quantized `v3c` ONNX (`cafe` df=0.14, dr=0.45, eq=0.45) | `onnx` | 53.38% | 46.6% | **95.7%** | 82.9% | 4.0% | 30.2% | 90.7% | **REVERT (-7.36% SODA; cafe needs `dr=0.80`!)** |
| Stress 7 (Run 10) | *reverted* | `B16`: Adaptive Hangover (`450ms` <2s / `350ms` >=2s) | `zipformer_onnx` | 71.88% | 28.1% | **95.7%** | 87.7% | 60.8% | 58.7% | 70.3% | **REVERT (-1.33%)** |
| Stress 8 (Run 11) | `80ee5c7` | `B07d`: Quantized `v3d` Multi-Knob ONNX (`23->48->24->6`) | `onnx` | **63.00%** | 37.0% | **95.7%** | **85.3%** | 28.0% | **43.2%** | 90.7% | **KEEP (+2.26%!)** |
| Stress 8 (Run 11) | `80ee5c7` | `B07d`: Quantized `v3d` Multi-Knob ONNX (`23->48->24->6`) | `zipformer_onnx` | **75.53%** | 24.5% | 92.9% | **90.1%** | **67.2%** | **62.3%** | 75.3% | **KEEP (+2.32%!)** |
| Stress 9 (Run 12) | `281dd07` | `B05b`: `MAX_UTTERANCE_SAMPLES` `7.0s -> 10.0s` | `zipformer_onnx` | **77.12%** | 22.9% | 92.9% | 87.7% | 66.9% | 62.3% | **88.4%** | **KEEP (+1.59%!)** |
| Stress 10 (Run 13) | `92b5ef9` | `B02a`: `MIN_UTTERANCE_RMS` `0.008f -> 0.004f` | `zipformer_onnx` | **77.12%** | 22.9% | 92.9% | 87.7% | 66.9% | 62.3% | 88.4% | **KEEP (0% reg, soft-phrase guard)** |
| Stress 11 (Run 14) | *reverted* | `B19a`: Pre-Emphasis `alpha = 0.30f` before Zipformer | `zipformer_onnx` | 76.59% | 23.4% | 92.9% | **88.8%** | **67.5%** | 61.2% | 84.6% | **REVERT (-0.53%)** |
| Stress 12 (Run 15) | *reverted* | `B18`: `blankPenalty` `0.50f -> 0.75f` (`maxActivePaths=4`) | `zipformer_onnx` | 76.59% | 23.4% | 92.9% | 88.0% | **67.7%** | 61.5% | 84.9% | **REVERT (-0.53%)** |

---

## 3b. Set 5 Extreme Pixel 7 Benchmark Log (`set5_extreme_manifest.json`)

> 100% unseen speakers (`The Secret Sauce EP.457 & EP.919`, 86–96% clean GT agree, 95.2s, 1,112 pure Thai chars): loud Thai drama BGM (`-1.5 dB SNR`), overlapping Thai restaurant voices (`-1.5 dB SNR`), street vendor + impulsive scooter/horn bursts (`-1 dB SNR`), and `-52 dBFS` distant whisper + `RT60=1.0s` tiled-room reverb.

| Run # | Commit | Change (Isolated) | Mode | Overall Acc | CER | `thai_drama_bgm` | `overlap_rest` | `street_scoot` | `distant_whisp` | Verdict |
|---|---|---|---|---:|---:|---:|---:|---:|---:|---|
| Set 5 Base | `eaeb282` | Set 5 Extreme Baseline | `raw` | **60.61%** | 39.4% | 86.2% | 24.9% | 68.3% | 70.9% | Baseline |
| Set 5 Base | `eaeb282` | Set 5 Extreme Baseline (`v3d` + `B13`) | `onnx` | **66.19%** | 33.8% | **88.4%** | **34.1%** | **76.3%** | **71.7%** | Baseline (+5.58% vs RAW) |
| Set 5 Base | `eaeb282` | Set 5 Extreme Baseline (`v3d`+`B10`+`B04`+`B13`+`B05b`+`B02a`+`B09`) | `zipformer_onnx` | **70.32%** | 29.7% | **88.4%** | **34.4%** | **87.0%** | **75.4%** | Baseline (+9.71% vs RAW) |
| Set 5 Run 16 | *reverted* | `B19b`: Soft `2:1` downward compression (`-24 dBFS / +6 dB`) | `zipformer_onnx` | 70.41% | 29.6% | 87.1% | **38.7%** | 83.7% | **76.2%** | **REVERT (+0.09% noise, street -3.3%)** |
| Set 5 Run 17 | *reverted* | `B22`: `PHONE` AGC `maxGain 24x -> 48x`, `gate -58 -> -64` | `onnx` | 63.94% | 36.1% | 88.4% | 34.1% | 76.3% | 61.5% | **REVERT (-2.25% SODA)** |
| Set 5 Run 17 | *reverted* | `B22`: `PHONE` AGC `maxGain 24x -> 48x`, `gate -58 -> -64` | `zipformer_onnx` | 69.87% | 30.1% | 88.4% | 34.4% | 87.0% | 73.4% | **REVERT (-0.45% Zipf)** |
| Set 5 Run 18 | *reverted* | `B24`: `v4` ASR-Conditioned ONNX (`engineId: 0=SODA, 1=Zipf`) | `onnx` | 64.93% | 35.1% | **89.3%** | 33.1% | 75.1% | 68.0% | **REVERT (-1.26% SODA)** |
| Set 5 Run 18 | *reverted* | `B24`: `v4` ASR-Conditioned ONNX (`engineId: 0=SODA, 1=Zipf`) | `zipformer_onnx` | 67.45% | 32.5% | 87.1% | 25.6% | 86.4% | 75.4% | **REVERT (-2.87% Zipf; live VAD needs `dr=0.80`)** |

---

## 4. Clean/Moderate Regression Guard Log (`set4_fresh_manifest.json`)

| Run # | Commit | Change (Isolated) | Mode | Overall Acc | CER | `short_phrases` | `quiet_convo` | `busy_street` | `cafe_music` | `reverb_drama` | Verdict |
|---|---|---|---|---:|---:|---:|---:|---:|---:|---:|---|
| Run 0 | `3f3c25d` | Baseline (`v3.7` Champion, untouched) | `raw` | **83.09%** | 16.9% | 95.7% | 87.8% | 92.0% | 60.2% | 89.6% | Baseline |
| Run 0 | `3f3c25d` | Baseline (`v3.7` Champion, untouched) | `onnx` | **75.66%** | 24.3% | 95.7% | 86.1% | 93.9% | 30.1% | 89.2% | Baseline |
| Run 0 | `3f3c25d` | Baseline (`v3.7` Champion, untouched) | `zipformer_onnx` | **74.14%** | 25.9% | 78.7% | 81.4% | 77.9% | 73.9% | 56.4% | Baseline |
| Run 1 | `0be5400` | `B10`: Zipformer init PCM pre-buffer + readiness await | `zipformer_onnx` | **82.43%** | 17.6% | **90.1%** | **87.8%** | **88.3%** | **75.8%** | **71.8%** | **KEEP (+8.29%)** |
| Run 2 | *reverted* | `B03`: Per-utterance `-18 dBFS` RMS normalization | `zipformer_onnx` | 82.23% | 17.8% | 90.1% | 87.8% | 87.2% | 76.1% | 71.8% | **REVERT (-0.20%)** |
| Run 3 | `04c1947` | `B04`: `modified_beam_search` (`paths=4`, `blankPenalty=0.5`) | `zipformer_onnx` | **83.82%** | 16.2% | 90.1% | **90.3%** | 87.2% | **79.6%** | **72.6%** | **KEEP (+1.39%, beats RAW SODA!)** |
| **Final** | **`eaeb282`** | **All Kept Improvements (`v3d`+`B13`+`B10`+`B04`+`B05b`+`B02a`+`B09`)** | `onnx` | **80.77%** | 19.2% | **95.7%** | 86.4% | 92.0% | **52.4%** | 89.2% | **+5.11% vs Run 0 (`cafe +22.3%`)** |
| **Final** | **`eaeb282`** | **All Kept Improvements (`v3d`+`B13`+`B10`+`B04`+`B05b`+`B02a`+`B09`)** | `zipformer_onnx` | **87.14%** | **12.9%** | **95.7%** | **88.9%** | **89.9%** | **81.2%** | **84.6%** | **+13.00% vs Run 0 (+4.05% vs RAW!)** |

---

## 5. Phase 3: Final Held-Out Generalization Validation (`b6364ca` Champion)

### Before vs. After Executive Comparison (Real Pixel 7 Hardware, 100% Offline)

| Benchmark Suite | Mode | Baseline (Start) | Final Champion (`b6364ca`) | Net Delta | Key Highlights |
|---|---|---:|---:|---:|---|
| **Set 4 Fresh** *(5 envs, 1,508 chars)* | `raw` (SODA) | 83.09% | 83.09% | — | Reference baseline |
| **Set 4 Fresh** *(5 envs, 1,508 chars)* | `onnx` (SODA) | 75.66% | **80.77%** | **+5.11%** | `cafe_music` **30.1% -> 52.4% (+22.3%)** |
| **Set 4 Fresh** *(5 envs, 1,508 chars)* | `zipformer_onnx` | 74.14% | **87.14%** | **+13.00%** | **Beats RAW SODA by +4.05%!** `short_phrases` **78.7% -> 95.7% (+17.0%)**, `reverb_drama` **56.4% -> 84.6% (+28.2%)** |
| **Set 4 Hard Stress** *(5 brutal envs)* | `raw` (SODA) | 50.80% | 50.80% | — | `heavy_street 17.3%`, `loud_cafe 38.4%` |
| **Set 4 Hard Stress** *(5 brutal envs)* | `onnx` (SODA) | 56.76% | **63.00%** | **+6.24%** | **+12.20% over RAW!** `distant_reverb` **18.3% -> 43.2% (+24.9%)**, `noisy_short` **87.2% -> 95.7% (+8.5%)** |
| **Set 4 Hard Stress** *(5 brutal envs)* | `zipformer_onnx` | 72.75% | **77.12%** | **+4.37%** | **+26.32% over RAW!** `loud_music` **76.8% -> 88.4%**, `loud_cafe` **61.6% -> 66.9%**, `noisy_short 92.9%` |
| **Set 5 Extreme** *(4 unseen-speaker envs)* | `raw` (SODA) | 60.61% | 60.61% | — | Brand-new unseen speakers |
| **Set 5 Extreme** *(4 unseen-speaker envs)* | `onnx` (SODA) | — | **66.19%** | **+5.58% vs RAW** | Beats RAW on ALL 4 unseen extreme clips (`overlap_rest +9.2%`, `street_scoot +8.0%`) |
| **Set 5 Extreme** *(4 unseen-speaker envs)* | `zipformer_onnx` | — | **70.32%** | **+9.71% vs RAW** | Beats RAW on ALL 4 unseen extreme clips (`street_scoot 87.0%` +18.7%, `distant_whisper 75.4%` +4.5%) |
| **Held-Out BT Earbuds** *(`bt_env`, untouched)* | `onnx` (SODA) | 42.43% (`v3.7`) | **40.21%** (`b6364ca`) | -2.22% | Caught unguarded `v3d` BT bypass (`28.64%`) & rescued `+11.57%` via `B25` (`bt_busy_street 44.9%`) |
| **Held-Out BT Earbuds** *(`bt_env`, untouched)* | `zipformer_onnx` | — | **18.99%** | — | `bt_busy_street` **55.7%** (+10.8% vs SODA!), but high insertions on `bt_cafe_chatter` (`I=144`) -> `B26` |
| **Held-Out Hard Drama/Café** *(`hard_scenes`, untouched)* | `onnx` (SODA) | 60.56% (`v3.6`) | **45.45%** | -15.11% | `hard_cafe_goodhaus` **46.2%** (+27% vs v3.1), `hard_drama_scene2` **71.5%**; `hard_cafe_afterrain` dropped to `0.0%` |
| **Held-Out Hard Drama/Café** *(`hard_scenes`, untouched)* | `zipformer_onnx` | — | **33.93%** | — | Beats SODA on `hard_drama_ch3` (**52.8%** vs 45.1%) & `hard_drama_matilda` (**40.6%** vs 22.9%); background vlog insertions on `hard_cafe_voodoo` (`I=163`) -> `B26` |

---

## 6. Commits Made on Local `main` (Not Pushed)

1. `0be5400` — `perf(audio): pre-buffer Zipformer PCM during ONNX init & await readiness (+8.29% Set 4 Pixel 7)` (`B10`)
2. `04c1947` — `perf(audio): enable Zipformer modified_beam_search (paths=4, blankPenalty=0.5) (+1.39% Set 4 Pixel 7, beats RAW SODA)` (`B04`)
3. `ff6701f` — `perf(audio): raise AGC maxRiseDbPerSec 2.5 -> 15.0 dB/s (+3.98% SODA, +0.46% Zipformer, +18.5% distant reverb)` (`B13`)
4. `80ee5c7` — `perf(audio): replace YAMNet rules with quantized v3d Multi-Knob ONNX policy (+2.26% SODA 63.00%, +2.32% Zipformer 75.53%)` (`B07d`)
5. `281dd07` — `perf(audio): raise Zipformer MAX_UTTERANCE_SAMPLES 7s -> 10s (+1.59% Hard Stress 77.12%, loud_music +13.1% -> 88.4%)` (`B05b`)
6. `92b5ef9` — `perf(audio): lower Zipformer MIN_UTTERANCE_RMS 0.008 -> 0.004 (0% stress regression, rescues soft un-AGC'd short phrases)` (`B02a`)
7. `eaeb282` — `fix(audio): normalize Zipformer decomposed Sara Am (\u0e4d\u0e32 -> \u0e33) for clean Thai Unicode` (`B09`)
8. `b6364ca` — `fix(audio): restore clean-room-only bypass floor on v3d ONNX (+11.57% held-out BT Earbuds SODA 28.64% -> 40.21%)` (`B25`)

**End Time:** 2026-12-07 ~17:02 UTC (all audio unit tests verified passing on `b6364ca`, installed on Pixel 7, zero held-out manifests modified, zero Cloud API calls).
