# G1 Companion — Development Context

This document captures the current application architecture, AI/translation pipelines, navigation mirroring, and hardware conventions for **G1 Companion (v1.4 / FW `1.6.6`)**.

## 1. Live Translation Pipeline (`LiveTranslationViewModel` & `TranslationEngine`)

- **Single Source of Truth:** Phrases are tracked in `StateFlow<List<TranslatedPhrase>>` with atomic in-place updates by phrase `id`. Missing/invalid OpenAI API keys (`401`/`403`/`429` or blank) surface an explicit error card with an **Open Settings** shortcut and remove stuck `"Translating..."` rows.
- **Speech Engines:** Supports **OpenAI Realtime**, **Android Native** (routed through DSP on Android 13+), and two **offline ONNX** engines: NVIDIA **Parakeet TDT 0.6B** (`nemo_transducer`, English) and **Zipformer** (Thai).
- **Context-Aware Cloud Translation (`TranslationEngine` & `TranslationPromptBuilder`):**
  - Up to **3 parallel OpenAI calls** with strict **FIFO commit ordering** so low latency never scrambles sentence order.
  - Injects rolling context plus timing/diarization tags: `[start]`, `[cont]`, `[pause]` (3.5s gap), and `[new speaker]`.
  - Anti-hallucination guardrails prevent the model from inventing unspoken sentence endings on trailing connectors.
- **Offline Translation:** Supports on-device **NLLB ONNX** (downloadable in-app).
- **On-Device Speaker Change Detection:** Bundled **3D-Speaker CAM++ INT8** (`speaker_campplus_int8.onnx`) + `LogMelFbankExtractor` + `SpeakerChangeTracker` (4-slot LRU ring, RMS/voiced-ratio gated, 2.5s cooldown) flags new speakers for both the translator (`[new speaker]`) and the HUD (`>> ` on a fresh page).

## 2. G1 HUD Layout (`G1DisplayManager` & `TranslateHudBuffer`)

- **Top-Aligned 3-Line Translate HUD:** `TranslateHudBuffer` appends phrases line-by-line across 3 rows (language-agnostic wrapping) and `G1.padForThreeLinePane()` pads unused rows with **trailing `"\r "` ghost lines** so Row 1 stays locked in place without jumping upward.
- **Unified HUD Text Width:** Single Settings slider (`18–50 chars/line`, default `33`) drives wrapping across Live Translation, Live Transcribe, AI Assistant, and BMP rendering.
- **Non-Latin Script Support:** Scripts unsupported by the G1 font ROM (such as Thai) automatically render to 1-bit monochrome BMPs (`0x15`) streamed in parallel to both lenses.

## 3. Realtime AI Assistant & Voice Tool Calling

- **Client (`RealtimeAIClient`):** Streams mic audio to OpenAI Realtime (`gpt-realtime-2.1-mini` / `gpt-realtime-1.5`) with text-only output streamed over native Even AI (`0x56`/`0x54`/`0x55`). Automatically injects live phone GPS street address and today's date (`YYYY-MM-DD`) on session startup.
- **Voice Tools (`AIToolRegistry`, `WebFactSearchService`, `LocationToolService`):**
  - `search_web`: Live web fact search via OpenAI `/v1/responses` (`gpt-4o-mini` + `web_search_preview`, `search_context_size: "low"`) with automatic **DuckDuckGo Instant Answer** fallback; strips markdown/URLs to ≤550 chars for crisp G1 HUD replies.
  - `find_place`: Nearby business/place lookup with walking/driving/bicycling ETA via OpenAI Live Web Search + OSM Nominatim fallback.
  - `start_navigation`: Cleanly stops the AI session so G1 Navigate (`0x0A`) gets uncontested HUD control, then launches Google Maps turn-by-turn navigation.
  - `open_live_translation` / `open_transcribe`: Hands-free mode switching (with optional source/target languages).

## 4. Google Maps Navigation Mirror (`NavigateViewModel`)

- **Notification Bridge:** Reads official Google Maps Android notifications (zero API keys) for turn icons, distance (metric/imperial/UK yards), street name, and ETA.
- **Street Mini-Map & Head-Up Cockpit Card:** Fetches local OSM road geometry, renders a heading-up **136×136 street mini-map** (`0x0A sub=0x02`, 11 packets) with cached compass rotation, and sends a **488×136 2-plane Head-Up Cockpit Card** (`sub=0x03`, 90 packets). On route start, the thick-route mini-map is awaited and sent **before** the 90-packet overview card so it appears immediately.

## 5. Hardware Shortcuts & Audio Settings

- **Shortcuts (`ShortcutsConfig` / `ShortcutsScreen`):** Map **Left Stem Press & Hold** (`0xF5 0x18`, default **AI Assistant**), **Head-Up Tilt** (default **Live Translate**), and **Right Stem Double-Tap** (**Cancel All** / **Disabled**), plus auto-applying **Default Microphone** selection (G1 Glasses / Phone / Bluetooth).
- **Auto-Adaptive Audio & Dev Telemetry:** YAMNet auto-tunes DeepFilterNet, RNNoise, HPF, and AGC; Developer Mode displays OBS-style `RAW`/`OUT` dBFS meters and one-tap raw WAV capture.

---
*Updated: 2026-12-06 (FW 1.6.6 / v1.4)*
