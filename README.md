# G1 Companion (Experimental)

An open-source Android companion for the **Even Realities G1** smart glasses (FW `1.6.6`), rebuilt around a
single Compose **UI2** design. I built this project for a bit of fun and to add proper **Thai language support**
to the glasses — which actually works quite well! In practice, the best setup I've found is the **local Offline
Thai (Zipformer ONNX)** speech model paired with **OpenAI `gpt-4.1-mini`** for translation.

> Current app version: **2.0.2** (`versionCode 16`, `com.jstar.g1companion`) · Tested on **Google Pixel 7 (Android 16)** with G1 FW `1.6.6`.
> Other Android 9+ (`arm64-v8a`) devices should work, YMMV.
>
> **Note:** Many features are still evolving — bug reports are welcome (use **Settings → Developer Mode → Export Diagnostics**).

---

## Screenshots

| Home dashboard | Live Translate | Walkie Talkie | Navigate |
| :---: | :---: | :---: | :---: |
| <img src="./docs/screenshots/home.png" width="200" alt="Home dashboard" /> | <img src="./docs/screenshots/translate.png" width="200" alt="Live Translate" /> | <img src="./docs/screenshots/walkie-talkie.png" width="200" alt="Walkie Talkie" /> | <img src="./docs/screenshots/navigate.png" width="200" alt="Navigate" /> |

| Walkie Talkie settings | Navigation settings | Quick Note | Transcribe |
| :---: | :---: | :---: | :---: |
| <img src="./docs/screenshots/walkie-talkie-settings.png" width="200" alt="Walkie Talkie settings" /> | <img src="./docs/screenshots/navigation-settings.png" width="200" alt="Navigation settings" /> | <img src="./docs/screenshots/quick-note.png" width="200" alt="Quick Note" /> | <img src="./docs/screenshots/transcribe.png" width="200" alt="Transcribe" /> |

---

## What is new in UI2

- **One design system** across Home, Translate, Transcribe, Navigate, Teleprompt, Notes, Assistant and Settings.
- **Dashboard** with glasses battery, brightness / silent-mode tiles, HUD preview, and a grid of features.
  Walkie Talkie and Dashboard settings live directly on the Home grid; the duplicate header notification action was removed.
- **Consistent action rows**: every talk screen (Translate, Transcribe, Walkie Talkie, and Assistant) uses `Engage/Stop` plus a compact **clear** button.
- **Settings in the corner**: Navigate and Walkie Talkie keep their advanced options (Maps Mirror, access,
  travel mode, per-side models) on a dedicated page behind the top-right settings glyph; **Developer Mode** lives at the bottom of **Settings**.
- **On-page mic switcher**: Translate and Transcribe show a tappable **Mic · `<source>`** pill to switch between Phone, Bluetooth, G1 Glasses, and experimental Mixed mics.
- **YouTube and Text Translate** live on the Home grid alongside the talk screens.
- **Fresh screens**: Navigate opens with no destination and no coloured route; the destination field has
  autocomplete and a one-tap clear.

---

## Features

### 1. Live Translate (40+ languages)

- **Speech engines:** Android Native, downloadable **Offline Thai (Zipformer ONNX)** /
  **Offline English (Parakeet/Zipformer ONNX)** / **Offline Spanish (Parakeet TDT 0.6B ONNX)**,
  or OpenAI Realtime.
- **Translation engines:** OpenAI `gpt-4.1-mini` (recommended, context-aware), `gpt-5-mini`,
  `gpt-4o-mini`, `gpt-4o`, plus **Local ONNX (NLLB)** and **Google Offline (ML Kit)**.
- **Dual-text transcript**: original phrase above the translation, speaker/confidence markers, live partial
  transcript, per-row **speak** action, and a **clear** button.
- Model/language compatibility is enforced: an offline Thai bundle only offers Thai; English only English;
  Spanish only Spanish.
- Glasses render native text for Latin targets and parallel dual-eye **1-bit BMP** for Thai/CJK/Arabic.

### 2. Walkie Talkie (two-person conversation translator)

A dedicated page for two people speaking different languages, with a left/right chat and glasses output.

- **Per-side language, speech model and translation model** — Person A and Person B are configured
  independently (e.g. A = Offline English + `gpt-4.1-mini`, B = Offline Thai + `gpt-4.1-mini`).
- **One shared microphone** (selectable directly from the top `Mic · …` pill, matching Translate) feeds both strict-language models, avoiding the crash/silence caused by two concurrent `AudioRecord` sessions.
- **Linguistic + acoustic language arbitration (`WalkieLanguageArbiter`):** scores English/Thai word coverage, natural bigrams, and transliteration artifacts offline (avoiding ML Kit's script bias), with a 1.0 s arbitration window, 1.8 s cross-side echo suppression, and optional Whisper acoustic tie-breaking only on close calls.
- **Tap any bubble to flip:** each turn captures both recognizers' transcripts; tapping a chat bubble immediately flips it left ↔ right and re-translates in place (even after stopping), updating the glasses when flipped to Person B.
- **Cloud context:** Walkie translation keeps **16 turns** of conversation context, so longer exchanges stay
  coherent. It works with `gpt-4.1-mini` once an OpenAI key is set in **Settings**.
- **Glasses policy:** only **Person B → Person A’s language** is shown on the lens. Person A’s translation stays
  in the phone chat, so the lens never flips direction.
- **Readable lens output:** long translations are paged like a teleprompter, and each page holds for at least
  **15 seconds** (or 3× the reading estimate) while walking.
- **Clear chat** next to Start/Stop; the whole conversation history is kept only in the app.

### 3. Navigate

- **Own online OSRM navigation**: enter a destination, get the exact road geometry and OSRM turn cues, and
  drive the glasses from that same route — no Google route inference. Runs a foreground service
  (`NavigationForegroundService`) with fused GPS (`FUSED_PROVIDER` + `GPS_PROVIDER`) so updates keep running
  while walking or with the screen locked, and preserves the active route when returning from the dashboard.
- **Live walking tracking & automatic off-route recalculation**: road-snapped motion filtering updates
  smoothly every few meters as you walk, detects when you go the wrong way (`OffRouteDetector`), and
  automatically recalculates the OSRM route, turn cues, and overview map from your new position.
- **Address autocomplete** (Photon local-first, Nominatim fallback), selecting a suggestion fills the full
  address; **Google Maps destination** can be read through Accessibility and pre-filled automatically.
- **Phone mini-map** at a tight zoom, with the exact route coloured; the lens receives a native **136 px**
  render with bold road-ahead line.
- **Google Maps Mirror** is optional and lives in **Navigation settings**, together with Notification and
  Accessibility access, travel mode (walking / driving), and Open Google Maps.
- Uses online OSRM only — no map packs to download, works worldwide.

### 4. Quick Note, Transcribe, Teleprompt & Assistant

- **Quick Note** records natural-gain playback audio (works offline on the phone mic even without glasses), transcribes live while recording, auto-titles notes, and uses clean icon controls for play/pause, edit, delete, and record.
- **Text Translate** (Home → **Text Translate**): type or paste text, translate it fully offline with the on-phone NLLB model, and speak the result aloud.
- **Offline language packs** (Settings → **Offline language packs**, also reachable from Speech Models): manage Google ML Kit translation packs used by the **Google Offline (ML Kit)** translation engine; packs come from Google Play services and stay on the phone.
- **Transcribe** streams live captions sentence-by-sentence on the glasses (starting each new sentence cleanly on Row 1 and wiping the finished sentence once the next sentence begins, rather than shuffling history lines), while keeping the full transcript on your phone with session saving, month grouping, detail screens, per-item tap-to-arm delete, and bulk clear.
- **Teleprompter** uses the native FW `1.6.6` G1 teleprompter protocol (`0x09 / 0x24 / 0x25`) with official-app UI parity: Files list + `...` menu (Auto-Resume, Multiple Selection, Sort), Reader with 5-line lens highlight band, live optical width-centering slider, Edit mode (Undo/Redo/Done), Settings bottom sheet (`AI` voice-following / `Manual` swipe + temple TouchBar / `Auto` with turtle-to-rabbit speed + `H:MM:SS` estimate, Countdown, Loop), native Pause/Resume (`0x24`), and conflated rate-limited BLE streaming.
- **YouTube Caption Reader** (Home → **YouTube**) searches YouTube with no API key (quick topic chips, paginated results, recent/resume list), fetches the video's timestamped captions (manual captions preferred over auto-generated), and streams them live to the glasses in time with the video using the native FW `1.6.6` teleprompter protocol. The reader page has a 5-line lens preview, a full tappable transcript, scrubber, `−15s / Play-Pause / +15s`, speed (`0.5×–2.5×`), width centering, a caption-track switcher, and a **Pocket-Lock** option that keeps playback running with the phone locked. Left/right temple taps skip between cues.
- **Companion AI Assistant** defaults to **Local LFM2-1.2B Tool (Offline)** via `llama.cpp` (~697 MB, downloadable in **Settings → Speech Models** and included in first-boot "Download all") with fast key-free live web search (ESPN standings + Brave/Jina page reader), plus optional **Free Cloud AI (No Key)**, `deepseek-chat`, and `gpt-realtime-2.1-mini`. Uses close-talk natural gain by default (with an optional **Audio → Adaptive DSP** toggle), live `−`/`+` and persistent **teleprompter speed (`0.5×–2.0×`)**, **Voice Input** / **Transcribe Model** settings matching Translate, and per-conversation delete on AI history.

### 5. Gestures & Shortcuts (TouchBar Control)

Accessible directly from the **Gestures & Shortcuts** Home tile (and **Settings → Gestures & Shortcuts**), with a visual guide, per-gesture customization, and one-tap **Reset to defaults**:

| Hardware Gesture | Default | Configurable Actions |
|---|---|---|
| **Head-Up Tilt** | Disabled | `Live Translate`, `AI Assistant`, `Transcribe`, `Disabled` |
| **Left Stem Press & Hold** | AI Assistant | `AI Assistant`, `Live Translate`, `Transcribe`, `Disabled` |
| **Right Stem Double-Tap** | Cancel All *(stop active mode & clear HUD)* | `Cancel All`, `Disabled` |

- **In-session safety:** Running sessions ignore stray Head-Up or Left-Hold triggers so normal head movement never kills Live Translate or Transcribe mid-sentence; stop any active HUD mode cleanly with **Right Stem Double-Tap** (`Cancel All`) or the in-app Stop button.
- **Built-in Teleprompt taps:** Left / Right temple single-taps step backward and forward through your script while Teleprompt is active.

### 6. Glasses Hardware, Connection, Dashboard & Settings

- **Auto-Connect & Manual Connect:** Automatically discovers and connects both Left and Right G1 stems on launch (and auto-reconnects when back in range). When glasses are disconnected, a one-tap **Connect Glasses** button appears directly on Home alongside the **My G1** device screen (stem discovery/pairing, device & firmware info, live BLE event log, mic test, and reset options).
- **Case, Charging & Wear Detection (`0xF5` telemetry):** Properly recognizes when the glasses are placed into or removed from the charging case, case lid open/closed state, active charging, on-head vs off-head wear status, and live Left/Right stem battery percentages.
- **Brightness & Silent Mode:** Dedicated Home tiles for **Brightness** (`0x01 / 0x29`, manual level `0–42` + Auto-Brightness toggle) and **Silent Mode** (`0x03 / 0x2B`), kept in sync with the glasses' hardware state.
- **Display Position & Head-Up Calibration:** Adjust lens **Display Height & Depth** (`0x26 / 0x3B`) with live on-lens preview, and configure or calibrate the **Head-Up Activation Angle** (`0x0B / 0x10 / 0x32`).
- **Dashboard & Widgets (`0x06 0x16` + `0x1E`):** Automatic clock and local Open-Meteo weather sync on connect, every 15 minutes, and on time/timezone changes (with persisted 12h/24h and °C/°F settings). Choose **Full** or **Minimal** display mode and pick **Weather**, **News** (BBC World/Tech/Sport, Hacker News, Bangkok Post, or Mix), or **Stocks** (Yahoo Finance watchlists) on native `0x1E` slot 1 with head-up rotation and optional **Auto-change** (`10s / 30s / 1m / 5m`).
- **Notification Mirroring (`0x4B`):** Mirror Android notifications to the G1 lenses with per-app allowlist controls under **Settings → Notification**.
- **Audio & Full Settings Suite:** Neural adaptive audio DSP (ONNX policy + Silero VAD + YAMNet) across **Phone**, **Bluetooth**, **G1 Glasses**, and experimental **Mixed** mics, plus **Audio & Reading** (HUD pace, line width, VAD), **Speech Models** (one-tap offline download manager for ASR, translation packs, and local LFM2 LLM), encrypted **API Keys**, **Theme** (Dark / Light / System), **Battery Optimization**, **Reset Options**, **Replay Intro**, and **Developer Mode** (live BLE Event Log, Mic Test, Audio Lab Benchmark, and **Export Diagnostics**).
- **Full FW `1.6.6` BLE Protocol Coverage:** Display text pages, parallel dual-eye 1-bit BMP HUD, native Translate/Transcribe/Even AI/Teleprompt/Navigate modes, Dashboard clock/weather/widgets, notifications, touch-bar events, and case/wear telemetry (documented in [`docs/G1_BLE_PROTOCOL_MAP.md`](./docs/G1_BLE_PROTOCOL_MAP.md)).

### 7. Developer Audio Lab (UI2)

- **Settings → Developer Mode → Audio Lab Benchmark** (and the **Audio Lab** dashboard tile when Developer Mode is enabled) opens the rebuilt Compose lab (no legacy Material screens).
- Pick **any WAV** already pushed to `Android/data/com.jstar.g1companion/files/audio_lab` (Set 1–5, hard scenes,
  quiet ladder, stress clips, recorded mics), choose a mode and language, then run.
- Live telemetry: gate/sent %, inference ms/frame, Silero/DF, target dB/gain, partial and committed Thai text.
- Writes the same `result_<mode>.json` consumed by `audio-lab/run_phone_benchmark.py`, so the PC training loop and
  device benchmark stay interchangeable.
- Regression check (2026-12-13, `quiet_set1_m00.wav`, `onnx`): **2.65 ms/frame** vs stored baseline **3.37 ms**,
  100% audio sent; `quiet_short_phrases_m18.wav` (`zipformer_onnx`): **4.38% CER**, 0 deletions, **2.38 ms/frame**.
- Thai-drama long-form check: 3 × 90 s YouTube drama scenes, Whisper-1 gold refs; music-scene DF 0.14 moved mean
  CER **23.45% → 22.15%** while short reverb drama improved **16.42% → 16.04%** and cafe/short phrases stayed flat.

---

## Model & language compatibility

| Speech model | Allowed languages | Notes |
|---|---|---|
| Native (Android) | All supported languages | Uses the device recognizer |
| Offline Thai (Zipformer ONNX) | **Thai only** | 1:1 bundle; language is locked |
| Offline English (Parakeet/Zipformer ONNX) | **English only** | 1:1 bundle; language is locked |
| Offline Spanish (Parakeet TDT 0.6B ONNX) | **Spanish only** | 1:1 bundle; language is locked |
| `gpt-realtime-2.1-mini` | All supported languages | Requires OpenAI key |

Translation models: **Google Offline (ML Kit)** is the default for Walkie; **Local ONNX** and the OpenAI models
remain selectable per side. Translate applies the same model/language locking.

---

## Build & install

```powershell
$env:ANDROID_HOME = "C:\Users\<you>\AppData\Local\Android\Sdk"
.\gradlew.bat :app:installDebug --console=plain
```

For public/shareable builds (`arm64-v8a` minified APK with no `OPENAI_API_KEY` embedded):

```powershell
.\gradlew.bat :app:assembleRelease -PPUBLIC_BUILD --console=plain
```

Targeted tests:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "com.jstar.g1companion.ui2.*" --console=plain
```

An OpenAI or DeepSeek key is only needed for cloud ASR/translation or cloud AI models (stored locally in Android Keystore-encrypted storage, never backed up); the default offline **Local LFM2-1.2B Tool** assistant, offline Thai/English ASR, ONNX/ML Kit translation, and OSRM navigation all work without one.

---

## Documentation

- [`docs/AUDIO_TRANSLATION_PIPELINE.md`](./docs/AUDIO_TRANSLATION_PIPELINE.md) — neural DSP, offline ASR, translation & mini-map pipeline
- [`docs/G1_BLE_PROTOCOL_MAP.md`](./docs/G1_BLE_PROTOCOL_MAP.md) — reverse-engineered G1 FW `1.6.6` BLE protocol map
- [`docs/PRODUCTION_READINESS.md`](./docs/PRODUCTION_READINESS.md) & [`docs/BUG_LOG.md`](./docs/BUG_LOG.md) — verification loop, test evidence & tracked issues
- [`docs/MIXED_MIC_PLAN.md`](./docs/MIXED_MIC_PLAN.md) — experimental Mixed microphone design & acceptance gates
- [`docs/G1_CORE_ARCHITECTURE.md`](./docs/G1_CORE_ARCHITECTURE.md) — core architecture overview
- [`docs/FEATURE_MATRIX.md`](./docs/FEATURE_MATRIX.md) — feature coverage
- [`docs/UI_SPEC.md`](./docs/UI_SPEC.md) — UI2 reference specification
- [`docs/REVIEW_GUIDE.md`](./docs/REVIEW_GUIDE.md) — review/verification guide
- [`docs/ui-reference/`](./docs/ui-reference/) — original app screenshots and probes

---

## Known limitations & testing status

- **Testing status:** Not all features have been thoroughly tested in daily use — expect bugs. **Navigate / Maps** in particular hasn't really been tested on the road yet.
- **Offline models:** Fresh installs do not include downloaded offline ASR/translation models. Selecting an uninstalled offline model shows a clear red banner directing you to **Settings → Speech Models**.
- **Walkie Talkie** uses **one shared microphone** (not speaker diarization): when two people talk over each other, acoustic language detection picks one side rather than separating both voices.
- **Experimental Mixed mic** combines Phone/Bluetooth + G1 BLE mic into one mono stream (Phone + Bluetooth simultaneously is not supported by Android SCO).
- The glasses only show Person B → Person A’s language by design in Walkie Talkie.
- **APK signing:** Until a dedicated release keystore is configured, preview APKs are signed with the Android debug certificate (and target `arm64-v8a` devices).
- **Hardware scope:** Firmware is reverse-engineered from Even Realities G1 FW `1.6.6`; other firmware versions may change packet behaviour. Independent open-source project, not affiliated with Even Realities.
