# Task 06: Shared OBS-Style Developer Mode Audio Visualizer

## Goal
Create one reusable Compose component `AutoAudioTelemetryCard.kt` inspired by OBS Studio's audio mixer & filter strip, mounted across **Live Translation**, **Transcription**, and **AI Assistant** screens — **visible ONLY when `developerMode == true`**.

## Visual Layout (Compact, Studio-Grade)
1. **Header Row:**
   - Environment pill (`AUTO • Clear Speech`, `AUTO • Music/Café`, `AUTO • Outdoor Noise`, or `MANUAL`)
   - Active mic badge (`G1`, `Phone`, `BT`) + `LIMIT` / `BACKOFF` warning chip if triggered.
2. **OBS-Style Dual dBFS Level Bars (`-60 dB` to `0 dB`):**
   - `RAW` (pre-filter input level)
   - `OUT` (post-filter output level with `-18 dB` target tick, green `-24..-10`, amber `-10..-3`, red `>-3`).
3. **YAMNet Environment Confidence Strip:**
   - Compact inline percentages: `Speech 84%  •  Music 8%  •  Noise 12%`
4. **Live Filter Chain Pills:**
   - `[HPF OFF]` `[DF 22%]` `[RNNoise OFF]` `[Gain 1.6×]` — highlights active filters in primary color so you can watch Auto mode react in real time!

## Mounting Points
- `LiveTranslationScreen.kt` (when `developerMode && isListening`)
- `LiveTranscriptionScreen.kt` (when `developerMode && isListening`)
- `AIAssistantScreen.kt` (when `developerMode && isListening`)
