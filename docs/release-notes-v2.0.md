## G1 Companion 2.0

Live Thai ⇄ English on the Even Realities G1 glasses, with the phone doing the heavy lifting.

### Highlights

**Live translation**
- New **DeepSeek** engine (`deepseek-chat` / `deepseek-reasoner`) alongside OpenAI, Local ONNX (NLLB) and Google Offline (ML Kit). DeepSeek is fast and very cheap for the short fragments live interpretation sends.
- **Speaker change marker**: a translated line starts with `>>` when a new person starts talking, on the phone and on the glasses HUD. Toggle it in Translate Settings → HeadUp → *Different speakers (>>)*; it now works with the offline engine too.
- Cloud failures are no longer silent: invalid keys, exhausted credits and outages show an actionable red banner (with the right billing link for each provider).

**Companion AI**
- One clean chat screen: settings behind the gear, `Engage`/`Stop` plus a single trash button that archives the conversation and starts the next one.
- Model choice: realtime voice (`gpt-realtime-2.1-mini`) or **`deepseek-chat`** (speech → on-device transcription → DeepSeek → answer).
- **Spoken language** setting (default English) so the assistant listens for the right language.
- Two API keys, each with its own save button on Settings → API Keys.

**Reliability**
- Fixed a request/response queue deadlock in the BLE layer that could make transcribe, translate and the HUD appear dead while the glasses still showed as connected.
- Model downloads now finalise in a foreground worker: no more “isn’t responding” during the ~150 MB Zipformer extraction, stray partial archives are cleaned up, and the Parakeet/English bundle installs properly.
- Offline models that are missing now say so (`"<Model> is not downloaded yet. Open Settings → Speech Models…"`) instead of pretending to listen.
- Our native libraries are 16 KB page aligned for Android 15+ devices.

**Small things**
- Home brightness tile shows whether auto brightness is on (different icon + `76% · Auto`).
- Teleprompt, Quick Note, Walkie Talkie and Transcribe share the same red error banner for missing models.

### Install
1. Download `app-arm64-v8a-release.apk` (arm64 phones; Pixel and modern Galaxy devices).
2. Allow install from unknown sources and open the APK.
3. Grant notification access, microphone and the accessibility service (needed for Maps navigation), then connect the glasses from the app.

Existing installs of an earlier build can update in place.

**SHA-256**: `97aaf3d3b004feae120bea77cfba86bf3fc2bec47afd0823278a0872fe16222e`

Built from `hardening/v2.3` — versionCode 14, versionName 2.0, minSdk 28, targetSdk 35.
